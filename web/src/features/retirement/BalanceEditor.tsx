"use client";

import type { FormEvent } from "react";
import type { RetirementAccountSection, RetirementBalanceSheet, RetirementPausedView } from "@/display/retirementBalance";
import { Button, Card, CheckboxRow, ConnectionStatusText, InfoNote, ListCard, Sheet } from "@/ui";
import { AtRow } from "./PersonCard";
import { BalanceField } from "./RetirementFields";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./Retirement.module.css";

/**
 * A person's Balance editor (design/retirement-balances/plan.md §3.2; Android `RetirementBalanceSheetContent`), drawn
 * from the shared model: a centered dialog from 640px, a bottom sheet below.
 * - Typed: the field first (focused), the accounts to tick below it, Save.
 * - Released: the one-time note, then the accounts, then "Or type it in" (not focused).
 * - Linked: the read-only total, the accounts (ticks save; no Save).
 * - Paused: why (re-auth: the warning line, body and Fix), the prefilled field, "A newer sync replaces this.", the accounts.
 * - Member: no ticks (plain rows) and no Fix; the field and Save stay.
 * Real amounts always (Hide balances doesn't mask an editor). The sections keep their place in the tree as the state
 * changes, so a tick keeps focus on its checkbox.
 */
export function BalanceEditor({
  model,
  text,
  error,
  onText,
  onSubmit,
  onToggle,
  onFix,
  fixing,
  onClose,
}: {
  model: RetirementBalanceSheet;
  text: string;
  error: string | null;
  onText: (t: string) => void;
  onSubmit: () => void;
  onToggle: (accountId: string, checked: boolean) => void;
  onFix: (itemId: string) => void;
  /** Plaid's update mode is opening for this Fix. */
  fixing: boolean;
  onClose: () => void;
}) {
  const submit = (e?: FormEvent) => {
    e?.preventDefault();
    onSubmit();
  };
  const field =
    model.fieldLabel !== null ? (
      <div className={styles.balanceField}>
        <p className={styles.fieldLabel} id="retirement-balance-label">
          {model.fieldLabel}
        </p>
        <BalanceField value={text} onChange={onText} error={error} autoFocus={model.focusField} />
        {model.fieldHelper ? <p className={styles.caption}>{model.fieldHelper}</p> : null}
      </div>
    ) : null;
  const fieldFirst = model.total === null && model.order === "fieldFirst";
  return (
    <Sheet
      open
      onOpenChange={(v) => {
        if (!v) onClose();
      }}
      title={model.title}
      subtitle={model.subtitle}
      footer={
        model.showSave ? (
          <Button type="submit" form="retirement-balance" variant="primary" fullWidth>
            {W.save}
          </Button>
        ) : undefined
      }
    >
      <form id="retirement-balance" onSubmit={submit} noValidate className={styles.form}>
        {/* What changed after a tick (the total, or why it isn't syncing), read once. */}
        <p className="visually-hidden" aria-live="polite">
          {model.total?.spoken ?? model.paused?.title ?? ""}
        </p>
        {model.note ? <InfoNote icon="Info">{model.note}</InfoNote> : null}
        {model.paused ? <PausedBlock paused={model.paused} fixing={fixing} onFix={() => onFix(model.paused!.itemId)} /> : null}
        {model.total ? (
          <Card>
            <AtRow label={model.total.label} sub={model.total.detail} amount={model.total.amount} spoken={model.total.spoken} />
          </Card>
        ) : fieldFirst ? (
          field
        ) : null}
        <AccountSections sections={model.sections} onToggle={onToggle} />
        {!model.total && !fieldFirst ? field : null}
        {model.helper ? <p className={styles.caption}>{model.helper}</p> : null}
      </form>
    </Sheet>
  );
}

/**
 * Why a linked balance isn't syncing. Re-auth: the warning status line (icon + words; the only warning color here), the
 * muted body and, for the owner, "Fix Vanguard" (Plaid's update mode). Other reasons: one muted note.
 */
function PausedBlock({ paused, fixing, onFix }: { paused: RetirementPausedView; fixing: boolean; onFix: () => void }) {
  if (!paused.isReauth) return <InfoNote icon={paused.hiddenIcon ? "EyeOff" : "Info"}>{paused.title}</InfoNote>;
  return (
    <Card className={styles.paused}>
      <ConnectionStatusText state="needs_reauth" label={paused.title} />
      {paused.body ? <p className={styles.caption}>{paused.body}</p> : null}
      {paused.fixLabel ? (
        <Button className={styles.fixButton} emphasis onClick={onFix} loading={fixing} loadingText={W.openingPlaid}>
          {paused.fixLabel}
        </Button>
      ) : null}
    </Card>
  );
}

/**
 * Each group's header and its accounts as checkbox rows with amounts. A row that isn't checkable (a member's) is plain;
 * another person's account says "counted for Kelly" in its label, and ticking it moves it.
 */
export function AccountSections({ sections, onToggle }: { sections: readonly RetirementAccountSection[]; onToggle: (accountId: string, checked: boolean) => void }) {
  return (
    <>
      {sections.map((s) => (
        <div key={s.header} className={styles.accountSection}>
          <h3 className={styles.sectionHeader}>{s.header}</h3>
          <ListCard>
            {s.rows.map((r) => (
              <CheckboxRow
                key={r.accountId}
                label={r.title}
                description={r.subtitle}
                amount={r.amount}
                checked={r.checked}
                onCheckedChange={r.checkable ? (checked) => onToggle(r.accountId, checked) : undefined}
                accessibilityLabel={r.spoken}
                inCard
              />
            ))}
          </ListCard>
        </div>
      ))}
    </>
  );
}
