"use client";

import { useEffect, useState, type FormEvent } from "react";
import { useUpdateAccount, type Account, type AccountUpdate, type Connection } from "@/data/connections";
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
import { Button, Card, LabeledSwitch, ListCard, MoneyField, OverByText, Sheet, useToast } from "@/ui";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

/** A switch change, optimistic; a failure rolls the switch back and says why (`.message`). */
function useAccountSwitch() {
  const update = useUpdateAccount();
  const toast = useToast();
  return (id: string, change: AccountUpdate) => update.mutate({ id, update: change }, { onError: (e) => toast.show({ message: e.message }) });
}

/**
 * One account's settings, from its row (Android `AccountSettingsSheet`, a right-side panel from 640px): what's set
 * aside and Free to spend, Show in QualitySpend, Count in Overview & budgets, and (cards and credit lines) a typed-in
 * credit limit. Switches apply at once; the limit saves with Save limit or Enter.
 */
export function AccountSettingsSheet({ account, onClose, shownCount }: { account: Account | null; onClose: () => void; shownCount: number }) {
  return (
    <Sheet
      open={account !== null}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
      title={account ? accountDisplayName(account) : ""}
      subtitle={account ? typeLabel(account) : undefined}
      variant="panel"
      footer={
        <Button variant="primary" fullWidth onClick={onClose}>
          {ACCOUNTS.done}
        </Button>
      }
    >
      {account ? <AccountSettings account={account} shownCount={shownCount} /> : null}
    </Sheet>
  );
}

/** The panel's inside (also drawn inline by tests). */
export function AccountSettings({ account: a, shownCount }: { account: Account; shownCount: number }) {
  const setSwitch = useAccountSwitch();
  const breakdown = setAsideBreakdown(a);
  const locked = a.shown && shownCount <= 1;
  return (
    <div className={styles.settings}>
      {breakdown ? <BreakdownCard breakdown={breakdown} /> : null}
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
      </ListCard>
      {canSetCreditLimit(a) ? <CreditLimit key={a.id} account={a} /> : null}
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

/**
 * The balance, then what's taken off it (pending, each savings goal: muted, in parentheses), a hairline, then Free to
 * spend: the lines add up. Below $0 it uses the warning style with icon and words. Read as one sentence.
 */
export function BreakdownCard({ breakdown: b }: { breakdown: SetAsideBreakdown }) {
  return (
    <Card>
      <p className="visually-hidden">{b.accessibilityText}</p>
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
    </Card>
  );
}

/**
 * Manage Plaid accounts (Android `ManageAccountsSheet`): every account, grouped by bank, with a switch each. Changes
 * apply at once; the last shown account can't be turned off.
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
      footer={
        <div className={styles.manageFooter}>
          <p className={styles.caption}>{ACCOUNTS.manageNote}</p>
          <Button variant="primary" fullWidth onClick={() => onOpenChange(false)}>
            {ACCOUNTS.done}
          </Button>
        </div>
      }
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
