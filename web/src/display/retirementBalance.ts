/**
 * Port of `:shared` RetirementBalanceDisplay.kt and RetirementLinks.kt (design/retirement-balances/plan.md §3, §5, §6):
 * every word the Balance editor, the person card's caption, person settings, the wizard's balance step, the link toasts
 * and Accounts' "Counts toward retirement" show, plus the optimistic copy of a tick or untick (`withLink` /
 * `withoutLink`). The server decides eligibility, labels, the overlay and the sum; this only words them. Tested against
 * test/golden/retirement-linked.json (`RetirementLinkedGolden.kt`).
 */
import type { components } from "@/api/schema";
import { ago, shortDate } from "./dates";
import { maskSpoken, type AmountVisibility } from "./hiddenAmounts";
import { formatMoney } from "./money";
import { balanceDescription, balanceUpdatedText, RETIREMENT } from "./retirement";

type Plan = Pick<components["schemas"]["RetirementDto"], "people" | "eligibleAccounts">;
type Person = components["schemas"]["RetirementPersonDto"];
type Account = components["schemas"]["RetirementAccountDto"];
type Paused = components["schemas"]["RetirementPausedDto"];
export type RetirementBalanceSource = "typed" | "linked" | "paused";
export type RetirementPauseReason = "reauth" | "hidden" | "missing" | "no_balance";

export const BALANCE_WORDS = {
  TYPED_FIELD_LABEL: "All retirement accounts, today",
  PAUSED_FIELD_LABEL: "Balance until it syncs again",
  /** The field under the accounts (a released person: accounts first). */
  OR_TYPE_LABEL: "Or type it in",
  SYNC_HEADER: "Sync from your accounts",
  SYNCED_HEADER: "Synced accounts",
  UNMARKED_HEADER: "Not marked as retirement",
  TICK_HELPER: "Ticked accounts sync this balance. Contributions stay as you typed them.",
  LINKED_HELPER: "Banks can report investment balances up to a day late. Contributions stay as you typed them.",
  PAUSED_HELPER: "A newer sync replaces this.",
  NO_ACCOUNTS_HELPER: "Link the bank that holds your 401(k) or IRA in Accounts, and this fills in by itself.",
  TOTAL_LABEL: "Balance today",
  WIZARD_BODY: "Tick the accounts to sync, or type the total.",
  COUNTS_TITLE: "Counts toward retirement",
  COUNTS_SUBTITLE: "Its balance syncs into that person's retirement balance.",
  NOT_COUNTED: "Not counted",
} as const;
const W = BALANCE_WORDS;
const BANK = "The bank";

export type RetirementBalanceOrder = "fieldFirst" | "accountsFirst";

/** Linked: "Balance today" / "From 2 accounts", and the amount. */
export interface RetirementBalanceTotal {
  label: string;
  detail: string;
  amount: string;
  spoken: string;
}

/** Why the person isn't syncing (re-auth: the warning status line, a body and Fix; else one note). */
export interface RetirementPausedView {
  reason: RetirementPauseReason;
  isReauth: boolean;
  hiddenIcon: boolean;
  title: string;
  body: string | null;
  fixLabel: string | null;
  itemId: string;
}

/** One account row: a checkbox row with an amount ([checkable] false: a plain row, for members). */
export interface RetirementAccountRow {
  accountId: string;
  title: string;
  subtitle: string;
  amount: string | null;
  checked: boolean;
  checkable: boolean;
  /** The screen-reader label, without the checkbox state. */
  spoken: string;
  /** Another person's account: ticking it moves it ("Move to Matt"). */
  moveAction: string | null;
}

export interface RetirementAccountSection {
  header: string;
  rows: RetirementAccountRow[];
}

/** The Balance editor, per state (plan §3.2). It always shows real amounts (Hide balances doesn't mask it). */
export interface RetirementBalanceSheet {
  title: string;
  subtitle: string;
  source: RetirementBalanceSource;
  order: RetirementBalanceOrder;
  /** Open with the field focused (Typed people who've typed before). */
  focusField: boolean;
  /** The one-time release note, first. */
  note: string | null;
  paused: RetirementPausedView | null;
  /** The typed field's label; null when the balance syncs (no field). */
  fieldLabel: string | null;
  fieldHelper: string | null;
  /** Linked: the read-only total instead of the field. */
  total: RetirementBalanceTotal | null;
  sections: RetirementAccountSection[];
  /** The last line: what ticking does, or who can change links. */
  helper: string | null;
  showSave: boolean;
}

/** The person card's caption under "Balance today". [isReauth]: draw with `ConnectionStatusText`. */
export interface RetirementBalanceCaption {
  text: string;
  isReauth: boolean;
}

export interface RetirementCountsOption {
  personId: string | null;
  label: string;
  selected: boolean;
}

/** Accounts › account settings: the "Counts toward retirement" row and its picker. */
export interface RetirementCountsToward {
  title: string;
  subtitle: string;
  sheetTitle: string;
  sheetSubtitle: string;
  /** The people by position, then "Not counted". Plain names, no person squares. */
  options: RetirementCountsOption[];
  canChange: boolean;
}

/** What a link or unlink changed besides the tick. */
export interface RetirementLinkChange {
  movedFrom: string | null;
  releasedPersonId: string | null;
}

/** Undo: count [accountId] for [personId] again (a link; never an older typed balance). */
export interface RetirementUndo {
  personId: string;
  accountId: string;
}

/** A tick's toast and its Undo. */
export interface RetirementLinkOutcome {
  text: string;
  undo: RetirementUndo | null;
}

// ---------- Dates (plan §2.4): "Balance as of" only when the date is Plaid's ----------

/** The calendar date of [instant] in [zone], as "2026-11-27". */
function localDay(instant: string, zone: string): string {
  const parts = new Intl.DateTimeFormat("en-US", { timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(new Date(instant));
  const get = (t: string) => parts.find((p) => p.type === t)!.value;
  return `${get("year")}-${get("month")}-${get("day")}`;
}

const instantMs = (s: string) => new Date(s).getTime();

/** "just now", "3 hours ago", "yesterday", then "Dec 2". */
export const relative = (at: string, now: string, zone: string): string => ago(at, now, localDay(at, zone));

/** "synced 3 hours ago" or "balance as of Dec 16" (lower case, for joining after "·"). */
export function syncedPhrase(at: string, asOf: boolean, now: string, zone: string): string {
  return asOf ? `balance as of ${shortDate(localDay(at, zone))}` : `synced ${relative(at, now, zone)}`;
}

const capitalize = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);
const uncapitalize = (s: string) => s.charAt(0).toLowerCase() + s.slice(1);

/** "Synced 3 hours ago" / "Balance as of Dec 16". */
export const syncedText = (at: string, asOf: boolean, now: string, zone: string): string => capitalize(syncedPhrase(at, asOf, now, zone));

/** When the person's accounts last synced: the oldest listed snapshot, else the person's own date. */
export function lastSynced(plan: Plan, p: Person): string {
  const dates = plan.eligibleAccounts.filter((a) => p.accountIds.includes(a.accountId) && a.balanceDate).map((a) => a.balanceDate!);
  if (dates.length === 0) return p.balanceUpdatedAt;
  return dates.reduce((m, d) => (instantMs(d) < instantMs(m) ? d : m));
}

/** "Last synced Dec 9". */
export const lastSyncedText = (plan: Plan, p: Person, zone: string): string => `Last synced ${shortDate(localDay(lastSynced(plan, p), zone))}`;

// ---------- Accounts ----------

/** "401(k) ••3318", or just the label without a mask. */
export const accountTitle = (a: { label: string; mask?: string | null }): string => (a.mask ? `${a.label} ••${a.mask}` : a.label);

/** An account's amount as reported; a negative one with a real minus: "−$120.00". */
export function balanceAmount(cents: number): string {
  return cents < 0 ? `−${formatMoney(cents).replace(/^-/, "")}` : formatMoney(cents);
}

/** The ticked accounts' total as the server computes it: never below $0 (the wizard's create sends this). */
export function tickedTotal(accounts: readonly Account[], ids: readonly string[]): number {
  const sum = accounts.filter((a) => ids.includes(a.accountId)).reduce((s, a) => s + (a.balanceCents ?? 0), 0);
  return Math.min(Math.max(sum, 0), RETIREMENT.MAX_CENTS);
}

const bank = (name: string | null | undefined) => (name && name.trim() ? name : BANK);
const personOf = (plan: Plan, id: string | null | undefined) => (id ? (plan.people.find((p) => p.id === id) ?? null) : null);
const otherName = (plan: Plan, id: string | null | undefined) => personOf(plan, id)?.name ?? null;
const titleOf = (plan: Plan, id: string) => {
  const a = plan.eligibleAccounts.find((x) => x.accountId === id);
  return a ? accountTitle(a) : null;
};

/** "From 2 accounts" / "From 401(k) ••3318". */
export function fromText(plan: Plan, p: Person): string {
  if (p.accountIds.length === 1) return `From ${titleOf(plan, p.accountIds[0]!) ?? p.paused?.accountLabel ?? "1 account"}`;
  return `From ${p.accountIds.length} accounts`;
}

function row(plan: Plan, p: Pick<Person, "accountIds" | "paused" | "balanceSource" | "name">, a: Account, checkable: boolean, now: string, zone: string): RetirementAccountRow {
  const mine = p.accountIds.includes(a.accountId);
  const other = mine ? null : otherName(plan, a.personId);
  const name = bank(a.institutionName);
  let detail: string | null = null;
  if (other !== null) detail = `counted for ${other}`;
  else if (!mine) detail = null;
  else if (a.itemStatus === "needs_reauth") detail = "needs re-auth";
  else if (p.paused?.accountId === a.accountId && p.paused.reason !== "reauth") detail = "not syncing";
  else if (a.balanceCents == null) detail = "not syncing";
  else if (p.balanceSource === "typed") detail = null;
  else if (a.balanceDate) detail = syncedPhrase(a.balanceDate, a.balanceAsOf, now, zone);
  const amount = a.balanceCents == null ? null : balanceAmount(a.balanceCents);
  const title = accountTitle(a);
  return {
    accountId: a.accountId,
    title,
    subtitle: [name, detail].filter((x) => x !== null).join(" · "),
    amount,
    checked: mine,
    checkable,
    spoken: [title, name, amount, other !== null ? `counted for ${other}` : null].filter((x) => x !== null).join(", "),
    moveAction: checkable && other !== null ? `Move to ${p.name}` : null,
  };
}

/** A linked account hidden in Accounts isn't offered; its person's row still shows, checked, with no amount. */
function hiddenRow(paused: Paused, checkable: boolean): RetirementAccountRow {
  return {
    accountId: paused.accountId,
    title: paused.accountLabel,
    subtitle: `${bank(paused.institutionName)} · hidden in Accounts`,
    amount: null,
    checked: true,
    checkable,
    spoken: `${paused.accountLabel}, ${bank(paused.institutionName)}, hidden in Accounts`,
    moveAction: null,
  };
}

function sections(
  plan: Plan,
  p: Pick<Person, "accountIds" | "paused" | "balanceSource" | "name">,
  firstHeader: string,
  checkable: boolean,
  onlyMine: boolean,
  now: string,
  zone: string,
): RetirementAccountSection[] {
  const shown = plan.eligibleAccounts.filter((a) => !onlyMine || p.accountIds.includes(a.accountId));
  const hidden = p.paused && p.paused.reason === "hidden" && !plan.eligibleAccounts.some((a) => a.accountId === p.paused!.accountId) ? p.paused : null;
  const marked = [...shown.filter((a) => !a.unmarked).map((a) => row(plan, p, a, checkable, now, zone)), ...(hidden ? [hiddenRow(hidden, checkable)] : [])];
  const unmarked = shown.filter((a) => a.unmarked).map((a) => row(plan, p, a, checkable, now, zone));
  const out: RetirementAccountSection[] = [];
  if (marked.length) out.push({ header: firstHeader, rows: marked });
  if (unmarked.length) out.push({ header: W.UNMARKED_HEADER, rows: unmarked });
  return out;
}

// ---------- Notes and the paused block ----------

/** The release note from kind, name and date ("Fidelity was unlinked, so …"); null when there's none. */
export function releasedNote(plan: Plan, p: Person, zone: string): string | null {
  const released = p.released;
  if (!released) return null;
  const from = shortDate(localDay(p.balanceUpdatedAt, zone));
  const what =
    released.kind === "moved"
      ? `${released.name ?? "Its account"} moved to ${plan.people.find((x) => x.id !== p.id)?.name ?? "the other person"}`
      : `${bank(released.name)} was unlinked`;
  return `${what}, so this balance is typed in again. It's the last synced balance, from ${from}.`;
}

/** Paused: re-auth gets the status line, a body and Fix (owner; members are told to ask [ownerName]); the rest one note. */
export function pausedView(p: Person, canEdit: boolean, ownerName: string, zone: string): RetirementPausedView | null {
  const paused = p.balanceSource === "paused" ? p.paused : null;
  if (!paused) return null;
  const b = bank(paused.institutionName);
  const label = paused.accountLabel;
  const reason = paused.reason as RetirementPauseReason;
  const view = (title: string, extra: Partial<RetirementPausedView> = {}): RetirementPausedView => ({
    reason,
    isReauth: false,
    hiddenIcon: false,
    title,
    body: null,
    fixLabel: null,
    itemId: paused.itemId,
    ...extra,
  });
  switch (reason) {
    case "reauth": {
      const from = shortDate(localDay(p.balanceUpdatedAt, zone));
      const body = `Showing the balance from ${from}. It syncs again once ${b} is fixed.` + (canEdit ? "" : ` Ask ${ownerName} to fix it in Accounts.`);
      return view(`${b} needs re-auth`, { isReauth: true, body, fixLabel: canEdit ? `Fix ${b}` : null });
    }
    case "hidden":
      return view(`${label} is hidden in Accounts. Show it there to sync again.`, { hiddenIcon: true });
    case "missing":
      return view(`${b} stopped sending ${label}. It syncs again if it comes back.`);
    default:
      return view(`${b} didn't send a balance for ${label}. It syncs again when it does.`, { reason: "no_balance" });
  }
}

// ---------- The Balance editor ----------

function totalOf(plan: Plan, p: Person): RetirementBalanceTotal {
  const detail = fromText(plan, p);
  const amount = formatMoney(p.balanceCents);
  return { label: W.TOTAL_LABEL, detail, amount, spoken: `${W.TOTAL_LABEL}, ${amount}, ${uncapitalize(detail)}` };
}

/**
 * The Balance editor for [personId] (null when unknown). [canEdit]: the family's owner (members can still type a
 * balance, but not change links); [ownerName] for the members' lines.
 */
export function balanceSheet(plan: Plan, personId: string, canEdit: boolean, ownerName: string, now: string, zone: string): RetirementBalanceSheet | null {
  const p = personOf(plan, personId);
  if (!p) return null;
  const title = `${p.name}'s balance`;
  const offers = plan.eligibleAccounts.length > 0;
  const source = (p.balanceSource as RetirementBalanceSource) ?? "typed";
  if (source === "linked") {
    return {
      title,
      subtitle: syncedText(p.balanceUpdatedAt, p.balanceAsOf, now, zone),
      source,
      order: "accountsFirst",
      focusField: false,
      note: null,
      paused: null,
      fieldLabel: null,
      fieldHelper: null,
      total: totalOf(plan, p),
      sections: sections(plan, p, W.SYNCED_HEADER, canEdit, !canEdit, now, zone),
      helper: canEdit ? W.LINKED_HELPER : `Only ${ownerName} can change synced accounts.`,
      showSave: false,
    };
  }
  if (source === "paused") {
    return {
      title,
      subtitle: lastSyncedText(plan, p, zone),
      source,
      order: "fieldFirst",
      focusField: false,
      note: null,
      paused: pausedView(p, canEdit, ownerName, zone),
      fieldLabel: W.PAUSED_FIELD_LABEL,
      fieldHelper: W.PAUSED_HELPER,
      total: null,
      sections: sections(plan, p, W.SYNCED_HEADER, canEdit, !canEdit, now, zone),
      helper: canEdit ? null : `Only ${ownerName} can change synced accounts.`,
      showSave: true,
    };
  }
  const released = p.released != null;
  const showAccounts = canEdit && offers;
  const accountsFirst = released && showAccounts;
  return {
    title,
    subtitle: `Updated ${balanceUpdatedText(p, zone)}`,
    source: "typed",
    order: accountsFirst ? "accountsFirst" : "fieldFirst",
    focusField: !accountsFirst,
    note: releasedNote(plan, p, zone),
    paused: null,
    fieldLabel: accountsFirst ? W.OR_TYPE_LABEL : W.TYPED_FIELD_LABEL,
    fieldHelper: canEdit && !offers ? W.NO_ACCOUNTS_HELPER : null,
    total: null,
    sections: showAccounts ? sections(plan, p, W.SYNC_HEADER, true, false, now, zone) : [],
    helper: showAccounts ? W.TICK_HELPER : null,
    showSave: true,
  };
}

// ---------- Person card, settings row ----------

/** "Synced 3 hours ago · 2 accounts" / "Fidelity needs re-auth" / "Not syncing · last synced Dec 9"; null when typed. */
export function balanceCaption(plan: Plan, p: Person, now: string, zone: string): RetirementBalanceCaption | null {
  if (p.balanceSource === "linked") {
    const what = p.accountIds.length === 1 ? fromText(plan, p).replace(/^From /, "") : `${p.accountIds.length} accounts`;
    return { text: `${syncedText(p.balanceUpdatedAt, p.balanceAsOf, now, zone)} · ${what}`, isReauth: false };
  }
  if (p.balanceSource === "paused") {
    if (p.paused?.reason === "reauth") return { text: `${bank(p.paused.institutionName)} needs re-auth`, isReauth: true };
    return { text: `Not syncing · ${uncapitalize(lastSyncedText(plan, p, zone))}`, isReauth: false };
  }
  return null;
}

/** Person settings' "Balance today" suffix: "synced 3 hours ago" / "Fidelity needs re-auth" / "not syncing"; null when typed. */
export function settingsSuffix(p: Person, now: string, zone: string): string | null {
  if (p.balanceSource === "linked") return syncedPhrase(p.balanceUpdatedAt, p.balanceAsOf, now, zone);
  if (p.balanceSource === "paused") return p.paused?.reason === "reauth" ? `${bank(p.paused.institutionName)} needs re-auth` : "not syncing";
  return null;
}

/** Person settings' Balance today value with the suffix ("$1,007,700.58 · synced 3 hours ago"); the amount keeps its mask. */
export function withSettingsSuffix(value: string, spoken: string, p: Person, now: string, zone: string): { value: string; spoken: string } {
  const suffix = settingsSuffix(p, now, zone);
  return suffix === null ? { value, spoken } : { value: `${value} · ${suffix}`, spoken: `${spoken}, ${suffix}` };
}

/** The card's Balance today row for screen readers ("…, synced 3 hours ago from 2 accounts. Open"); never an amount while masked. */
export function cardDescription(plan: Plan, p: Person, now: string, zone: string, visibility: AmountVisibility): string {
  const start = `${p.name}'s balance today ${maskSpoken(visibility, () => formatMoney(p.balanceCents))}`;
  if (p.balanceSource === "linked") return `${start}, ${syncedPhrase(p.balanceUpdatedAt, p.balanceAsOf, now, zone)} ${uncapitalize(fromText(plan, p))}. Open`;
  if (p.balanceSource === "paused") {
    const why = p.paused?.reason === "reauth" ? `${bank(p.paused.institutionName)} needs re-auth` : "not syncing";
    return `${start}, ${why}, ${uncapitalize(lastSyncedText(plan, p, zone))}. Update`;
  }
  return balanceDescription(p, zone, visibility);
}

// ---------- Toasts (with Undo) ----------

/** "Roth IRA ••0912 moved to Matt." (+ " Kelly's balance is typed in again."), or "Matt's balance is typed in again."; null: nothing to say. */
export function linkSnackbar(after: Plan, personId: string, accountId: string, change: RetirementLinkChange): string | null {
  const person = personOf(after, personId);
  const releasedName = otherName(after, change.releasedPersonId);
  const released = releasedName !== null ? `${releasedName}'s balance is typed in again.` : null;
  if (change.movedFrom == null) return change.releasedPersonId === personId ? released : null;
  const moved = `${titleOf(after, accountId) ?? "The account"} moved to ${person?.name ?? "them"}.`;
  return [moved, released].filter((x) => x !== null).join(" ");
}

/**
 * The toast and Undo after [personId] ticked ([linked]) or unticked [accountId], on the plan [after] it. A move undoes
 * back to the person it came from; an untick that typed [personId]'s balance in again links it back. Null: nothing to say.
 */
export function linkOutcome(after: Plan, personId: string, accountId: string, linked: boolean, change: RetirementLinkChange): RetirementLinkOutcome | null {
  const text = linkSnackbar(after, personId, accountId, change);
  if (text === null) return null;
  const from = change.movedFrom;
  const undo = linked && from != null ? { personId: from, accountId } : !linked && change.releasedPersonId === personId ? { personId, accountId } : null;
  return { text, undo };
}

/** What a "Counts toward retirement" pick sends: link to, or ("Not counted") unlink from, [personId]. */
export interface RetirementPick {
  personId: string;
  linked: boolean;
}

/**
 * Accounts' pick of [personId] (null: "Not counted") for [accountId]: what to send, or null for nothing. The person it
 * already counts for, or "Not counted" for an account nobody has, is no change; an account that can't count, or a person
 * not in the plan, is nothing. "Not counted" unlinks it from the person it counted for; anyone else links it to them (the
 * server moves it). An account still pointing at a deleted person counts for nobody.
 */
export function pickTarget(plan: Pick<Plan, "eligibleAccounts"> & { people: readonly { id: string }[] }, accountId: string, personId: string | null): RetirementPick | null {
  const account = plan.eligibleAccounts.find((a) => a.accountId === accountId);
  if (!account) return null;
  const owner = account.personId ?? null;
  const current = owner !== null && plan.people.some((p) => p.id === owner) ? owner : null;
  if (personId === current) return null;
  if (personId === null) return current === null ? null : { personId: current, linked: false };
  if (!plan.people.some((p) => p.id === personId)) return null;
  return { personId, linked: true };
}

/** One link of the wizard's Save: its failure's message, or on success what it says (null: nothing). */
export interface RetirementLinkStep {
  error: string | null;
  outcome: RetirementLinkOutcome | null;
}

/** The notice on Retirement after the wizard's Save: the first failure's message (no Undo), else the last move's, else null. */
export function addedNotice(steps: readonly RetirementLinkStep[]): RetirementLinkOutcome | null {
  const failed = steps.find((s) => s.error !== null);
  if (failed) return { text: failed.error!, undo: null };
  for (let i = steps.length - 1; i >= 0; i--) if (steps[i]!.outcome) return steps[i]!.outcome;
  return null;
}

// ---------- Wizard step 3 ----------

function wizardFrom(plan: Plan, ids: readonly string[]): string {
  return ids.length === 1 ? (titleOf(plan, ids[0]!) ?? "1 account") : `${ids.length} accounts`;
}

/** The review line: "$1,007,700.58 · synced from 2 accounts". */
export function wizardReview(plan: Plan, ids: readonly string[]): string {
  return `${formatMoney(tickedTotal(plan.eligibleAccounts, ids))} · synced from ${wizardFrom(plan, ids)}`;
}

/** With accounts ticked: "Balance today" / "From 2 accounts" and their clamped sum (null: none ticked). */
export function wizardTotal(plan: Plan, ids: readonly string[]): RetirementBalanceTotal | null {
  if (ids.length === 0) return null;
  const detail = `From ${wizardFrom(plan, ids)}`;
  const amount = formatMoney(tickedTotal(plan.eligibleAccounts, ids));
  return { label: W.TOTAL_LABEL, detail, amount, spoken: `${W.TOTAL_LABEL}, ${amount}, ${uncapitalize(detail)}` };
}

/** The balance step's accounts for someone not added yet ([name]), ticked by [ids]. */
export function wizardSections(plan: Plan, name: string, ids: readonly string[], now: string, zone: string): RetirementAccountSection[] {
  return sections(plan, { name, accountIds: [...ids], paused: null, balanceSource: "typed" }, W.SYNC_HEADER, true, false, now, zone);
}

// ---------- Accounts › account settings ----------

/** The row and picker for [accountId]; null when it can't count toward retirement or Retirement has nobody. */
export function countsToward(plan: Plan, accountId: string, canEdit: boolean): RetirementCountsToward | null {
  const account = plan.eligibleAccounts.find((a) => a.accountId === accountId);
  if (!account || plan.people.length === 0) return null;
  const owner = personOf(plan, account.personId);
  return {
    title: W.COUNTS_TITLE,
    subtitle: owner?.name ?? "No",
    sheetTitle: W.COUNTS_TITLE,
    sheetSubtitle: W.COUNTS_SUBTITLE,
    options: [
      ...[...plan.people].sort((a, b) => a.position - b.position).map((p) => ({ personId: p.id, label: p.name, selected: p.id === owner?.id })),
      { personId: null, label: W.NOT_COUNTED, selected: owner === null },
    ],
    canChange: canEdit,
  };
}

// ---------- The optimistic copy (shared `Retirement.withLink` / `withoutLink`) ----------

/** No accounts: Typed at the balance it showed (still synced data, so `growsFrom` stays). */
function typedAgain(p: Person, note: Person["released"]): Person {
  return { ...p, balanceSource: "typed", balanceAsOf: false, paused: null, released: note, accountIds: [] };
}

const REASON_ORDER: RetirementPauseReason[] = ["reauth", "hidden", "missing", "no_balance"];

/**
 * Linked at the clamped sum (dated by the oldest balance) when every account is listed with a balance and its bank
 * connected; else Paused, keeping the balance shown. Hidden accounts aren't listed, so they read as hidden.
 */
function overlaid(p: Person, accounts: readonly Account[]): Person {
  const mine = p.accountIds.map((id) => [id, accounts.find((a) => a.accountId === id) ?? null] as const);
  let problem: { reason: RetirementPauseReason; id: string; a: Account | null } | null = null;
  for (const [id, a] of mine) {
    const reason: RetirementPauseReason | null = a === null ? "hidden" : a.itemStatus === "needs_reauth" ? "reauth" : a.balanceCents == null ? "no_balance" : null;
    if (reason !== null && (problem === null || REASON_ORDER.indexOf(reason) < REASON_ORDER.indexOf(problem.reason))) problem = { reason, id, a };
  }
  if (problem === null) {
    const listed = mine.map(([, a]) => a!);
    const sum = Math.min(Math.max(listed.reduce((s, a) => s + a.balanceCents!, 0), 0), RETIREMENT.MAX_CENTS);
    const dates = listed.filter((a) => a.balanceDate).map((a) => a.balanceDate!);
    const at = dates.length ? dates.reduce((m, d) => (instantMs(d) < instantMs(m) ? d : m)) : p.balanceUpdatedAt;
    return { ...p, balanceCents: sum, balanceUpdatedAt: at, growsFrom: at, balanceSource: "linked", balanceAsOf: listed.every((a) => a.balanceAsOf), paused: null };
  }
  const { reason, id, a } = problem;
  return {
    ...p,
    balanceSource: "paused",
    balanceAsOf: false,
    paused: { reason, accountId: id, itemId: p.paused?.itemId ?? "", institutionName: a?.institutionName ?? null, accountLabel: a ? accountTitle(a) : (p.paused?.accountLabel ?? "") },
  };
}

/**
 * The plan after [personId] ticks [accountId], as the server will work it out from what's cached. The account moves
 * from whoever it counted for; a person left with no accounts is Typed again at the total they showed (a move also
 * leaves a release note). Null when the person or the account isn't known, or nothing changes. [now]: ISO instant.
 */
export function withLink<P extends Plan>(plan: P, personId: string, accountId: string, now: string): { plan: P; change: RetirementLinkChange } | null {
  const person = personOf(plan, personId);
  const account = plan.eligibleAccounts.find((a) => a.accountId === accountId);
  if (!person || !account || person.accountIds.includes(accountId)) return null;
  const from = plan.people.find((p) => p.id !== personId && p.accountIds.includes(accountId)) ?? null;
  const accounts = plan.eligibleAccounts.map((a) => (a.accountId === accountId ? { ...a, personId } : a));
  let released: string | null = null;
  const people = plan.people.map((p) => {
    if (p.id === personId) return overlaid({ ...p, accountIds: [...p.accountIds, accountId], released: null }, accounts);
    if (from && p.id === from.id) {
      const left = p.accountIds.filter((id) => id !== accountId);
      if (left.length === 0) {
        released = p.id;
        return typedAgain(p, { at: now, kind: "moved", name: accountTitle(account) });
      }
      return overlaid({ ...p, accountIds: left }, accounts);
    }
    return p;
  });
  return { plan: { ...plan, people, eligibleAccounts: accounts }, change: { movedFrom: from?.id ?? null, releasedPersonId: released } };
}

/** The plan after [personId] unticks [accountId] (see [withLink]); null when it isn't theirs. */
export function withoutLink<P extends Plan>(plan: P, personId: string, accountId: string): { plan: P; change: RetirementLinkChange } | null {
  const person = personOf(plan, personId);
  if (!person || !person.accountIds.includes(accountId)) return null;
  const accounts = plan.eligibleAccounts.map((a) => (a.accountId === accountId ? { ...a, personId: null } : a));
  const left = person.accountIds.filter((id) => id !== accountId);
  const after = left.length === 0 ? typedAgain(person, null) : overlaid({ ...person, accountIds: left }, accounts);
  return {
    plan: { ...plan, people: plan.people.map((p) => (p.id === personId ? after : p)), eligibleAccounts: accounts },
    change: { movedFrom: null, releasedPersonId: left.length === 0 ? personId : null },
  };
}
