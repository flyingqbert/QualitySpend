import type { BalanceAlertKind } from "@/display/balanceAlerts";

/**
 * Twin of `:shared` `repo/AccountSettingsQueue` (design/balance-alerts/custom-amounts.md §3.4): one serialized save
 * queue per account for the account settings sheet's alert switch, alert amount and credit limit. Tested step for step
 * against test/golden/balance-alerts.json (`queue`, from BalanceAlertsGolden.kt): change both.
 *
 * - One PATCH in flight per account; the rest wait in order.
 * - A save that changes nothing (over the confirmed values with everything queued applied) is dropped, so Enter then
 *   blur with the same text sends once, and an amount after an off never turns the alert back on.
 * - Queued (not yet sent) saves of one field collapse to the newest, in the older one's place; a typed amount behind a
 *   queued switch-on becomes that switch-on's amount. A save that collapses to no change is dropped.
 * - An amount is also dropped at send time when the server-confirmed alert is off (its switch-on failed).
 * - The last **server-confirmed** values are kept; what's shown is always them plus the saves still queued, so a
 *   failure rolls back to that and never undoes a newer save.
 *
 * The queue lives at module level (it outlives the sheet: a close-time save joins it).
 */

/** The three values the queue owns (`AccountSettingValues`), named as on `AccountDto`. */
export interface AccountSettingValues {
  creditAlertLeftCents: number | null;
  lowBalanceCents: number | null;
  manualCreditLimitCents: number | null;
}

/** One save, with its intent at enqueue time (`AccountSettingSave`). */
export type AccountSettingSave =
  /** The switch turned on, with its pre-fill. */
  | { type: "alertOn"; kind: BalanceAlertKind; cents: number }
  /** A typed amount: never turns the alert on. */
  | { type: "alertAmount"; kind: BalanceAlertKind; cents: number }
  /** The switch turned off. */
  | { type: "alertOff"; kind: BalanceAlertKind }
  /** A typed-in credit limit; null removes it. */
  | { type: "limit"; cents: number | null };

/** The PATCH body: one field (or its clear). */
export interface AccountSettingBody {
  creditLimitCents?: number;
  clearCreditLimit?: true;
  creditAlertLeftCents?: number;
  clearCreditAlert?: true;
  lowBalanceCents?: number;
  clearLowBalance?: true;
}

/** How a save settled: an error only when this save was sent, failed and was rolled back. */
export type AccountSettingResult<E> = { ok: true } | { ok: false; error: E };

/** What the queue calls: [send] makes the PATCH (throws its error) and returns the server's values; [show] draws values. */
export interface AccountSettingsIo<E> {
  send: (accountId: string, body: AccountSettingBody) => Promise<AccountSettingValues>;
  show: (accountId: string, values: AccountSettingValues) => void;
  /** Turns whatever [send] threw into the error a failed save reports. */
  error: (thrown: unknown) => E;
}

export const settingValuesOf = (a: AccountSettingValues): AccountSettingValues => ({
  creditAlertLeftCents: a.creditAlertLeftCents,
  lowBalanceCents: a.lowBalanceCents,
  manualCreditLimitCents: a.manualCreditLimitCents,
});

const alertKey = (kind: BalanceAlertKind) => (kind === "nearLimit" ? "creditAlertLeftCents" : "lowBalanceCents");
const fieldOf = (s: AccountSettingSave) => (s.type === "limit" ? "limit" : s.kind);
const sameValues = (a: AccountSettingValues, b: AccountSettingValues) =>
  a.creditAlertLeftCents === b.creditAlertLeftCents && a.lowBalanceCents === b.lowBalanceCents && a.manualCreditLimitCents === b.manualCreditLimitCents;

/** This save's field in [v]. */
function read(s: AccountSettingSave, v: AccountSettingValues): number | null {
  return s.type === "limit" ? v.manualCreditLimitCents : v[alertKey(s.kind)];
}

/** [v] with [s] applied. An amount on an alert that's off changes nothing. */
export function applySetting(s: AccountSettingSave, v: AccountSettingValues): AccountSettingValues {
  switch (s.type) {
    case "alertOn":
      return { ...v, [alertKey(s.kind)]: s.cents };
    case "alertAmount":
      return v[alertKey(s.kind)] === null ? v : { ...v, [alertKey(s.kind)]: s.cents };
    case "alertOff":
      return { ...v, [alertKey(s.kind)]: null };
    case "limit":
      return { ...v, manualCreditLimitCents: s.cents };
  }
}

/** The PATCH body for [s]. */
export function settingBody(s: AccountSettingSave): AccountSettingBody {
  switch (s.type) {
    case "alertOn":
    case "alertAmount":
      return s.kind === "nearLimit" ? { creditAlertLeftCents: s.cents } : { lowBalanceCents: s.cents };
    case "alertOff":
      return s.kind === "nearLimit" ? { clearCreditAlert: true } : { clearLowBalance: true };
    case "limit":
      return s.cents === null ? { clearCreditLimit: true } : { creditLimitCents: s.cents };
  }
}

interface Pending<E> {
  save: AccountSettingSave;
  waiters: ((r: AccountSettingResult<E>) => void)[];
}

interface Entry<E> {
  confirmed: AccountSettingValues;
  queue: Pending<E>[];
  inFlight: Pending<E> | null;
  /** [AccountSettingsQueue.version] when this account last showed values. */
  touched: number;
  io: AccountSettingsIo<E>;
  /** The tail of this account's turns (one sender at a time). */
  turn: Promise<unknown>;
}

const OK = { ok: true } as const;
const idle = <E,>(e: Entry<E>) => e.inFlight === null && e.queue.length === 0;
const shownOf = <E>(e: Entry<E>) => [...(e.inFlight ? [e.inFlight] : []), ...e.queue].reduce((v, p) => applySetting(p.save, v), e.confirmed);

export class AccountSettingsQueue<E> {
  private entries = new Map<string, Entry<E>>();
  private version = 0;

  /** Take before fetching; pass to [kept] once the fetched data is in. */
  stamp(): number {
    return this.version;
  }

  /**
   * The accounts a refresh fetched after [since] must not overwrite (a save is queued or in flight, or one showed values
   * after the fetch started), with what they show.
   */
  kept(since: number): Map<string, AccountSettingValues> {
    const keep = new Map<string, AccountSettingValues>();
    for (const [id, e] of this.entries) if (!idle(e) || e.touched > since) keep.set(id, shownOf(e));
    return keep;
  }

  /** What [accountId] shows while a save is queued or in flight; null when idle. */
  pending(accountId: string): AccountSettingValues | null {
    const e = this.entries.get(accountId);
    return e && !idle(e) ? shownOf(e) : null;
  }

  /**
   * Queues [save] for [accountId], whose values on screen are [onScreen] (they become the confirmed ones when nothing is
   * queued). The values on screen change at once and the save is queued before this returns (synchronously), so two
   * calls in a row reach the server in that order. Resolves when it settled: an error only when this save was sent and
   * failed (rolled back); a dropped or replaced save resolves ok (the newer one reports).
   */
  save(accountId: string, onScreen: AccountSettingValues, save: AccountSettingSave, io: AccountSettingsIo<E>): Promise<AccountSettingResult<E>> {
    let e = this.entries.get(accountId);
    if (!e) {
      e = { confirmed: onScreen, queue: [], inFlight: null, touched: 0, io, turn: Promise.resolve() };
      this.entries.set(accountId, e);
    }
    const entry = e;
    entry.io = io;
    if (idle(entry)) entry.confirmed = onScreen;
    const before = shownOf(entry);
    if (sameValues(applySetting(save, before), before)) return Promise.resolve(OK);
    let settled: AccountSettingResult<E> | null = null;
    const mine = (r: AccountSettingResult<E>) => void (settled ??= r);
    const i = entry.queue.findIndex((p) => fieldOf(p.save) === fieldOf(save));
    if (i < 0) {
      entry.queue.push({ save, waiters: [mine] });
    } else {
      const old = entry.queue[i]!;
      const merged: AccountSettingSave = old.save.type === "alertOn" && save.type === "alertAmount" ? { ...old.save, cents: save.cents } : save;
      const prior = [...(entry.inFlight ? [entry.inFlight] : []), ...entry.queue.slice(0, i)].reduce((v, p) => applySetting(p.save, v), entry.confirmed);
      // Replaced: the newer save reports for both.
      old.waiters.forEach((w) => w(OK));
      if (sameValues(applySetting(merged, prior), prior)) {
        entry.queue.splice(i, 1);
        mine(OK);
      } else {
        entry.queue[i] = { save: merged, waiters: [mine] };
      }
    }
    this.showing(accountId, entry);
    // Each save takes one turn (in order); a turn sends the head of the queue, whoever queued it, so by the end of this
    // caller's turn its own save has been sent. Looping covers a turn that found the queue empty.
    return (async () => {
      while (settled === null) await this.turn(entry, () => this.sendHead(accountId, entry));
      return settled;
    })();
  }

  /** Runs [fn] after every earlier turn on [e] (a FIFO lock). */
  private turn(e: Entry<E>, fn: () => Promise<void>): Promise<void> {
    const run = e.turn.then(fn);
    e.turn = run.catch(() => undefined);
    return run;
  }

  private async sendHead(accountId: string, e: Entry<E>): Promise<void> {
    const head = e.queue.shift();
    if (!head) return;
    e.inFlight = head;
    // An amount whose alert is off on the server by now (its switch-on failed): nothing to send.
    const skip = head.save.type === "alertAmount" && read(head.save, e.confirmed) === null;
    let outcome: { ok: true; values: AccountSettingValues } | { ok: false; error: E } | null = null;
    if (!skip) {
      try {
        outcome = { ok: true, values: settingValuesOf(await e.io.send(accountId, settingBody(head.save))) };
      } catch (thrown) {
        outcome = { ok: false, error: e.io.error(thrown) };
      }
    }
    e.inFlight = null;
    let result: AccountSettingResult<E> = OK;
    if (outcome?.ok) e.confirmed = outcome.values;
    // A newer save of the same field is still queued and will change it: it reports for both. One that changes
    // nothing on the confirmed values (an amount after a failed on) doesn't.
    else if (outcome && read(head.save, shownOf(e)) === read(head.save, e.confirmed)) result = { ok: false, error: outcome.error };
    // Confirmed values plus whatever is still queued: a rollback never undoes a newer save.
    this.showing(accountId, e);
    head.waiters.forEach((w) => w(result));
  }

  private showing(accountId: string, e: Entry<E>) {
    e.touched = ++this.version;
    e.io.show(accountId, shownOf(e));
  }
}
