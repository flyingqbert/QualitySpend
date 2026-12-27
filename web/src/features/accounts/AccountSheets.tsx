"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { PLAN529_WORDS } from "@/display";
import { useUpdateAccount, type Account, type AccountUpdate, type Connection } from "@/data/connections";
import { useCapabilities } from "@/data/family";
import { useRetirement } from "@/data/overview";
import { retirementKeys, useRetirementWriter, type RetirementPlan } from "@/data/retirement";
import { countsToward, linkOutcome, pickTarget, type RetirementCountsToward } from "@/display/retirementBalance";
import {
  balanceAlertIsNoChange,
  balanceAlertList,
  balanceAlertListKind,
  balanceAlertSaveFailed,
  balanceAlertSheetItem,
  type BalanceAlertKind,
  type BalanceAlertList,
  type BalanceAlertSheetItem,
} from "@/display/balanceAlerts";
import {
  ACCOUNTS_LIMIT_INVALID,
  accountDisplayName,
  accountsActiveSummary,
  accountsCreditLimitHelp,
  accountsShowLabel,
  canSetCreditLimit,
  formatMoney,
  moneyPlain,
  parseMoney,
  setAsideBreakdown,
  typeLabel,
  type SetAsideBreakdown,
} from "@/display";
import type { AmountPeek } from "@/shell/hideBalances";
import { Button, Card, LabeledSwitch, ListCard, MoneyField, NavigationRow, OptionGroup, OptionRow, OverByText, PeekButton, Sheet, useToast } from "@/ui";
import { DrawStartEditor, isPlan529, Plan529Projection } from "./Plan529Section";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

/** A switch change, optimistic; a failure rolls the switch back and says why (`.message`). */
function useAccountSwitch() {
  const update = useUpdateAccount();
  const toast = useToast();
  return (id: string, change: AccountUpdate) => update.mutate({ id, update: change }, { onError: (e) => toast.show({ message: e.message }) });
}

/**
 * One account's settings, from its row (Android `AccountSettingsSheet`, a right-side panel from 640px): a 529's
 * Projection, what's set aside and Free to spend, Show in QualitySpend, Count in Overview & budgets, Pending charges come in reversed (cards) and (cards and
 * credit lines) a typed-in credit limit. Switches apply at once (no Done: the header's Close shuts it); the limit saves
 * with Save limit or Enter. A 529's draw start opens its month grid in place (Close goes back). The owner's balance
 * alert row (design/balance-alerts §3: Near-limit under a card's limit, Low balance after checking/savings' switches)
 * swaps in its level list the same way: a click saves and goes back (Close or Esc goes back without a change).
 * [editable] false: a family member's read-only 529 (projection and breakdown only, no switches at all).
 */
export function AccountSettingsSheet({
  account,
  onClose,
  shownCount,
  peek,
  editable = true,
  ownerName = null,
}: {
  account: Account | null;
  onClose: () => void;
  shownCount: number;
  /** Hide balances: the Accounts screen's peek (one group at a time across rows and this panel). */
  peek: AmountPeek<string>;
  editable?: boolean;
  /** A member's family owner ("Only Matt can change this plan."). */
  ownerName?: string | null;
}) {
  // The month grid is open for this account (and, back from it, focus returns to what opened it).
  const [drawStart, setDrawStart] = useState<{ id: string; open: boolean } | null>(null);
  const editing = account !== null && editable && isPlan529(account) && drawStart?.id === account.id && drawStart.open;
  const back = account !== null && drawStart?.id === account.id && !drawStart.open;
  // "Counts toward retirement": its pick-one list replaces the settings until a pick (or Close) goes back.
  const counts = useCountsToward(editable ? account : null);
  const [countsFor, setCountsFor] = useState<string | null>(null);
  const picking = account !== null && counts !== null && counts.model.canChange && countsFor === account.id;
  // A balance alert's level list: open for this account (and, back from it, focus returns to its row).
  const [alertFor, setAlertFor] = useState<{ id: string; open: boolean } | null>(null);
  const alertKind = balanceAlertListKind(account, editable);
  const alerts = account !== null && alertKind !== null && alertFor?.id === account.id && alertFor.open ? balanceAlertList(account, alertKind) : null;
  const alertBack = account !== null && alertFor?.id === account.id && !alertFor.open;
  const saveAlert = useBalanceAlertSave();
  return (
    <Sheet
      open={account !== null}
      onOpenChange={(open) => {
        if (open) return;
        if (editing) setDrawStart({ id: account.id, open: false });
        else if (picking) setCountsFor(null);
        else if (alerts && account) setAlertFor({ id: account.id, open: false });
        else {
          setDrawStart(null);
          setCountsFor(null);
          setAlertFor(null);
          onClose();
        }
      }}
      title={editing ? PLAN529_WORDS.EDITOR_TITLE : picking ? counts.model.sheetTitle : alerts ? alerts.title : account ? accountDisplayName(account) : ""}
      subtitle={editing ? accountDisplayName(account) : picking ? counts.model.sheetSubtitle : alerts ? alerts.subtitle : account ? typeLabel(account) : undefined}
      closeLabel={alerts?.backLabel}
      variant="panel"
    >
      {account === null ? null : editing ? (
        <DrawStartEditor account={account} onDone={() => setDrawStart({ id: account.id, open: false })} />
      ) : picking ? (
        <ListCard>
          <OptionGroup label={counts.model.sheetTitle}>
            {/* Plain names: person colors are Retirement's own. A tap saves and goes back. */}
            {counts.model.options.map((o) => (
              <OptionRow
                key={o.personId ?? "none"}
                title={o.label}
                selected={o.selected}
                onSelect={() => {
                  setCountsFor(null);
                  counts.pick(o.personId);
                }}
              />
            ))}
          </OptionGroup>
        </ListCard>
      ) : alerts ? (
        <BalanceAlertLevels
          list={alerts}
          onPick={(value) => {
            setAlertFor({ id: account.id, open: false });
            saveAlert(account, alerts.kind, value);
          }}
        />
      ) : (
        <AccountSettings
          account={account}
          shownCount={shownCount}
          peek={peek}
          editable={editable}
          ownerName={ownerName}
          onOpenDrawStart={() => setDrawStart({ id: account.id, open: true })}
          focusDrawStart={back}
          countsToward={counts?.model ?? null}
          onOpenCountsToward={() => setCountsFor(account.id)}
          onOpenBalanceAlert={() => setAlertFor({ id: account.id, open: true })}
          focusBalanceAlert={alertBack}
        />
      )}
    </Sheet>
  );
}

/**
 * A balance alert level pick (shared `ConnectionsRepository.setCreditAlert` / `setLowBalance`): one field, or its clear
 * for Off; nothing is sent when it's the saved level. Optimistic in [useUpdateAccount]; a failure rolls the row's value
 * back and says "Couldn't save the alert. {AppError.message}".
 */
function useBalanceAlertSave() {
  const update = useUpdateAccount();
  const toast = useToast();
  return (a: Account, kind: BalanceAlertKind, value: number | null) => {
    if (balanceAlertListKind(a, true) !== kind || balanceAlertIsNoChange(a, kind, value)) return;
    const change: AccountUpdate =
      kind === "nearLimit"
        ? value === null
          ? { clearCreditAlert: true }
          : { creditAlertPercent: value }
        : value === null
          ? { clearLowBalance: true }
          : { lowBalanceCents: value };
    update.mutate({ id: a.id, update: change }, { onError: (e) => toast.show({ message: balanceAlertSaveFailed(e.message) }) });
  };
}

/**
 * A balance alert's level list, in place of the account's settings (§3.2): a radio group of levels (arrows move, a
 * click or Space/Enter saves and goes back; no Done), then the help lines. Opens with focus on the saved level, so it's
 * read first and scrolled into view. The web has no notification settings, so there's no "off for you" note.
 */
function BalanceAlertLevels({ list, onPick }: { list: BalanceAlertList; onPick: (value: number | null) => void }) {
  const root = useRef<HTMLDivElement>(null);
  useEffect(() => {
    root.current?.querySelector<HTMLElement>('[aria-checked="true"]')?.focus();
  }, []);
  return (
    <div ref={root} className={styles.settings}>
      <ListCard>
        <OptionGroup label={list.title}>
          {list.options.map((o) => (
            <OptionRow key={o.value ?? "off"} title={o.label} selected={o.selected} onSelect={() => onPick(o.value)} />
          ))}
        </OptionGroup>
      </ListCard>
      <div className={styles.alertHelp}>
        {list.help.map((h) => (
          <p key={h} className={styles.caption}>
            {h}
          </p>
        ))}
      </div>
    </div>
  );
}

/** The sheet's Near-limit / Low balance row (one stop, its value stacked under the subtitle at large text), or a card's no-limit line. */
function BalanceAlertItem({ item, onOpen, focus }: { item: BalanceAlertSheetItem; onOpen: () => void; focus: boolean }) {
  const root = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (focus) root.current?.querySelector<HTMLElement>("button")?.focus();
  }, [focus]);
  if (item.type === "helper") return <p className={styles.caption}>{item.text}</p>;
  return (
    <div ref={root}>
      <ListCard>
        <NavigationRow title={item.title} subtitle={item.subtitle} trailing={item.trailing} stackTrailing accessibilityLabel={item.accessibilityLabel} onClick={onOpen} />
      </ListCard>
    </div>
  );
}

/**
 * Accounts › account settings' "Counts toward retirement" (design/retirement-balances §3.5): the row's words for
 * [account] (null when it can't count, or Retirement has nobody), and a pick: a person links it to them (moving it from
 * the other person); "Not counted" unlinks it. Optimistic in the retirement writer; a move, or a balance typed in
 * again, says so in a toast with Undo; a failure says why.
 */
function useCountsToward(account: Account | null): { model: RetirementCountsToward; pick: (personId: string | null) => void } | null {
  const plan = useRetirement().data;
  const writer = useRetirementWriter();
  const qc = useQueryClient();
  const toast = useToast();
  const { capabilities } = useCapabilities();
  const model = account && plan ? countsToward(plan, account.id, capabilities.canManageBanks) : null;
  if (!account || !model) return null;
  const accountId = account.id;
  const pick = (personId: string | null) => {
    if (!capabilities.canManageBanks) return;
    const now = qc.getQueryData<RetirementPlan>(retirementKeys.plan);
    const t = now ? pickTarget(now, accountId, personId) : null;
    if (!t) return;
    void (t.linked ? writer.link(t.personId, accountId) : writer.unlink(t.personId, accountId)).then((r) => {
      if (!r.ok) return toast.show({ message: r.error.message });
      const after = qc.getQueryData<RetirementPlan>(retirementKeys.plan);
      const o = after ? linkOutcome(after, t.personId, accountId, t.linked, r.value) : null;
      if (!o) return;
      const undo = o.undo;
      toast.show({
        message: o.text,
        ...(undo
          ? {
              actionLabel: ACCOUNTS.undo,
              onAction: () =>
                void writer.link(undo.personId, undo.accountId).then((u) => {
                  if (!u.ok) toast.show({ message: u.error.message });
                }),
            }
          : {}),
      });
    });
  };
  return { model, pick };
}

/** The panel's inside (also drawn inline by tests). */
export function AccountSettings({
  account: a,
  shownCount,
  peek,
  editable = true,
  ownerName = null,
  onOpenDrawStart = () => undefined,
  focusDrawStart = false,
  countsToward = null,
  onOpenCountsToward = () => undefined,
  onOpenBalanceAlert = () => undefined,
  focusBalanceAlert = false,
}: {
  account: Account;
  shownCount: number;
  peek: AmountPeek<string>;
  editable?: boolean;
  ownerName?: string | null;
  onOpenDrawStart?: () => void;
  focusDrawStart?: boolean;
  /** "Counts toward retirement" (eligible accounts while Retirement has someone); null hides the row. */
  countsToward?: RetirementCountsToward | null;
  onOpenCountsToward?: () => void;
  /** The owner's balance alert row opens its level list; back from it, [focusBalanceAlert] puts focus on the row. */
  onOpenBalanceAlert?: () => void;
  focusBalanceAlert?: boolean;
}) {
  const setSwitch = useAccountSwitch();
  // Owner only, as the credit limit: levels are the household's, set by the owner.
  const alertItem = editable ? balanceAlertSheetItem(a) : null;
  const alert = alertItem ? <BalanceAlertItem item={alertItem} onOpen={onOpenBalanceAlert} focus={focusBalanceAlert} /> : null;
  const limitBlock = editable && canSetCreditLimit(a);
  const group = breakdownGroup(a.id);
  // Masked unless the pref is off or this breakdown peeks: the real lines are never worded while hidden.
  const breakdown = setAsideBreakdown(a, peek.visibility(group));
  const locked = a.shown && shownCount <= 1;
  return (
    <div className={styles.settings}>
      {isPlan529(a) ? (
        <Plan529Projection key={a.id} account={a} editable={editable} ownerName={ownerName} peek={peek} onOpenDrawStart={onOpenDrawStart} focusDrawStart={focusDrawStart} />
      ) : null}
      {breakdown ? (
        <BreakdownCard breakdown={breakdown} peek={peek.masked ? { peeking: peek.peeking === group, onToggle: () => peek.toggle(group) } : undefined} />
      ) : null}
      {/* A family member never changes these: no switches, not even disabled ones. */}
      {editable ? (
        <ListCard>
          <div className={styles.switchRow}>
            <LabeledSwitch
              label={ACCOUNTS.showInApp}
              description={ACCOUNTS.manageNote}
              checked={a.shown}
              onCheckedChange={(shown) => setSwitch(a.id, { shown })}
              disabled={locked}
              note={locked ? ACCOUNTS.keepOneShown : undefined}
            />
          </div>
          <div className={styles.switchRow}>
            <LabeledSwitch
              label={ACCOUNTS.countInOverview}
              description={ACCOUNTS.countInOverviewDesc}
              checked={a.shown && a.inOverview}
              onCheckedChange={(inOverview) => setSwitch(a.id, { inOverview })}
              disabled={!a.shown}
            />
          </div>
          {a.type === "credit" ? (
            <div className={styles.switchRow}>
              <LabeledSwitch
                label={ACCOUNTS.pendingReversed}
                description={ACCOUNTS.pendingReversedDesc}
                checked={a.pendingReversed}
                onCheckedChange={(pendingReversed) => setSwitch(a.id, { pendingReversed })}
              />
            </div>
          ) : null}
        </ListCard>
      ) : null}
      {/* Checking and savings: right after the switches. Cards: under the credit limit, since its meaning depends on it. */}
      {limitBlock ? null : alert}
      {/* Owner only: a member never edits account settings (only a 529's read-only projection opens for them). */}
      {editable && countsToward?.canChange ? (
        <ListCard>
          <NavigationRow title={countsToward.title} subtitle={countsToward.subtitle} onClick={onOpenCountsToward} />
        </ListCard>
      ) : null}
      {limitBlock ? <CreditLimit key={a.id} account={a} /> : null}
      {limitBlock ? alert : null}
    </div>
  );
}

/** A typed-in limit (more than $0) replaces what the bank reports; Remove limit goes back to the bank's. */
function CreditLimit({ account: a }: { account: Account }) {
  const update = useUpdateAccount();
  const toast = useToast();
  const saved = a.manualCreditLimitCents === null ? "" : moneyPlain(a.manualCreditLimitCents);
  const [text, setText] = useState(saved);
  const [error, setError] = useState<string | undefined>();
  // A save (or another device's change, on refetch) moves the saved limit: the field follows it.
  useEffect(() => setText(saved), [saved]);
  const bankLimit = a.creditLimitCents === null ? null : formatMoney(a.creditLimitCents);
  const changed = text.trim() !== saved;
  const save = (change: AccountUpdate) =>
    update.mutate({ id: a.id, update: change }, { onError: (e) => toast.show({ message: e.message }) });
  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (!changed || update.isPending) return;
    const cents = parseMoney(text.trim());
    if (cents === null || cents <= 0) {
      setError(ACCOUNTS_LIMIT_INVALID);
      return;
    }
    save({ creditLimitCents: cents });
  };
  return (
    <form className={styles.limit} onSubmit={onSubmit} noValidate>
      <MoneyField
        label={ACCOUNTS.creditLimit}
        value={text}
        onValueChange={(t) => {
          setText(t);
          setError(undefined);
        }}
        placeholder={bankLimit?.replace(/^\$/, "") ?? ACCOUNTS.creditLimitPlaceholder}
        description={accountsCreditLimitHelp(bankLimit)}
        error={error}
      />
      <div className={styles.limitActions}>
        <Button type="submit" size="small" disabled={!changed || text.trim() === ""} loading={update.isPending} loadingText={ACCOUNTS.saving}>
          {ACCOUNTS.saveLimit}
        </Button>
        {saved !== "" ? (
          <Button variant="text" muted onClick={() => save({ clearCreditLimit: true })} disabled={update.isPending}>
            {ACCOUNTS.removeLimit}
          </Button>
        ) : null}
      </div>
    </form>
  );
}

/** The peek group of an account's settings breakdown (its row is `account:{id}`). */
export const breakdownGroup = (accountId: string) => `breakdown:${accountId}`;

/**
 * The balance, then what's taken off it (pending, each savings goal: muted, in parentheses), a hairline, then Free to
 * spend: the lines add up. Below $0 it uses the warning style with icon and words. Read as one sentence. With Hide
 * balances on, [peek] adds the Eye beside the Balance line; a peek announces the real sentence once (masking is silent).
 */
export function BreakdownCard({ breakdown: b, peek }: { breakdown: SetAsideBreakdown; peek?: { peeking: boolean; onToggle: () => void } }) {
  return (
    <Card>
      {/* One copy at a time: a peek moves the sentence into the live region (announced once); masking is silent. */}
      {peek?.peeking ? null : <p className="visually-hidden">{b.accessibilityText}</p>}
      {peek ? (
        <p className="visually-hidden" aria-live="polite">
          {peek.peeking ? b.accessibilityText : ""}
        </p>
      ) : null}
      <div className={peek ? styles.breakdownPeek : undefined}>
      <div aria-hidden="true" className={styles.breakdown}>
        {b.lines.map((l, i) => (
          <div key={i} className={`${styles.breakdownLine} ${l.kind === "balance" ? "" : styles.mutedText}`}>
            <span>{l.label}</span>
            <span className="num">{l.amountText}</span>
          </div>
        ))}
        <div className={styles.breakdownFree}>
          <span>{b.freeLabel}</span>
          <span className={`num ${b.over ? styles.warningText : ""}`}>{b.freeText}</span>
        </div>
        {b.overText ? <OverByText strong={false}>{b.overText}</OverByText> : null}
      </div>
      {peek ? <PeekButton peeking={peek.peeking} onClick={peek.onToggle} className={styles.breakdownEye} /> : null}
      </div>
    </Card>
  );
}

/**
 * Manage Plaid accounts (Android `ManageAccountsSheet`): every account, grouped by bank, with a switch each. Changes
 * apply at once (no Done; the header's Close shuts it); the last shown account can't be turned off.
 */
export function ManageAccountsSheet({ open, onOpenChange, connections }: { open: boolean; onOpenChange: (open: boolean) => void; connections: readonly Connection[] }) {
  const setSwitch = useAccountSwitch();
  const accounts = connections.flatMap((c) => c.accounts);
  const shown = accounts.filter((a) => a.shown).length;
  return (
    <Sheet
      open={open}
      onOpenChange={onOpenChange}
      title={ACCOUNTS.manage}
      subtitle={accountsActiveSummary(shown, accounts.length)}
      footer={<p className={styles.caption}>{ACCOUNTS.manageNote}</p>}
    >
      <div className={styles.manage}>
        {connections
          .filter((c) => c.accounts.length > 0)
          .map((c) => (
            <section key={c.id} aria-labelledby={`manage-${c.id}`}>
              <h3 id={`manage-${c.id}`} className={styles.groupTitle}>
                {c.institutionName ?? ACCOUNTS.bankFallback}
              </h3>
              <div className={styles.manageRows}>
                {c.accounts.map((a) => {
                  const title = accountDisplayName(a);
                  const locked = a.shown && shown <= 1;
                  return (
                    <LabeledSwitch
                      key={a.id}
                      label={title}
                      description={typeLabel(a)}
                      checked={a.shown}
                      onCheckedChange={(v) => setSwitch(a.id, { shown: v })}
                      disabled={locked}
                      accessibilityLabel={accountsShowLabel(title)}
                      note={locked ? ACCOUNTS.keepOneShown : undefined}
                    />
                  );
                })}
              </div>
            </section>
          ))}
      </div>
    </Sheet>
  );
}
