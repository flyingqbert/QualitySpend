"use client";

import { useId } from "react";
import { payMatchApplies, RETIREMENT, yearsShort, type ContributionKind, type RetirementPayForm, type RetirementWithdrawalFix } from "@/display/retirement";
import { Button, FilterChip, Icon, InfoNote, MoneyField, Stepper, TextField } from "@/ui";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./Retirement.module.css";

/*
 * One control per answer about a person (Android RetirementFields.kt), shared by person settings' editors and the Add
 * person wizard. Copy rule: the person's name appears only in the dialog or step title, never in these.
 */

/** An error sentence: ink with a warning icon (orange is reserved). */
export function FieldError({ children, id }: { children: string; id?: string }) {
  return (
    <p className={styles.fieldError} id={id}>
      <Icon name="Warning" size={16} />
      <span>{children}</span>
    </p>
  );
}

export function NameField({ value, onChange, error, autoFocus }: { value: string; onChange: (v: string) => void; error: string | null; autoFocus?: boolean }) {
  return <TextField label={W.name} value={value} onValueChange={onChange} error={error ?? undefined} autoComplete="off" autoCapitalize="words" spellCheck={false} maxLength={80} autoFocus={autoFocus} />;
}

/** The balance today: "$" + amount (cents allowed). The label is the dialog's caption. */
export function BalanceField({ value, onChange, error, autoFocus }: { value: string; onChange: (v: string) => void; error: string | null; autoFocus?: boolean }) {
  return <MoneyField label={W.balanceField} hideLabel value={value} onValueChange={onChange} error={error ?? undefined} autoFocus={autoFocus} />;
}

/** Withdrawals would start before the stop month: the reason and the one-tap "Start at 62". */
export function WithdrawalFixBox({ fix, onFix }: { fix: RetirementWithdrawalFix; onFix: () => void }) {
  return (
    <div className={styles.fix}>
      <FieldError>{fix.text}</FieldError>
      <Button size="small" emphasis onClick={onFix}>
        {fix.button}
      </Button>
    </div>
  );
}

/** Salary, what the person puts in, the employer match (and its cap) and a pension, with the live yearly sum. */
export function PayFields({ form, summary, onChange }: { form: RetirementPayForm; summary: string | null; onChange: (f: RetirementPayForm) => void }) {
  // At 0% "Puts in" a percent match adds nothing: its two fields are off, with the reason under the first.
  const match = payMatchApplies(form);
  return (
    <div className={styles.payFields}>
      <MoneyField label={W.salary} value={form.salaryText} onValueChange={(t) => onChange({ ...form, salaryText: t, salaryError: null })} error={form.salaryError ?? undefined} />
      <div className={styles.percentRows}>
        <KindRow
          title={W.putsIn}
          percentSub={W.ofPay}
          percentChip={W.putsInPercent}
          groupLabel={W.putsInAs}
          kind={form.contributionKind}
          percentText={form.contributionText}
          amountText={form.contributionAmountText}
          error={form.contributionError}
          onKind={(k) => onChange({ ...form, contributionKind: k, contributionError: null })}
          onPercent={(t) => onChange({ ...form, contributionText: t, contributionError: null })}
          onAmount={(t) => onChange({ ...form, contributionAmountText: t, contributionError: null })}
        />
        <KindRow
          title={W.employerAdds}
          percentSub={W.ofContribution}
          percentChip={W.matchPercent}
          groupLabel={W.employerAddsAs}
          kind={form.matchKind}
          percentText={form.matchText}
          amountText={form.matchAmountText}
          error={form.matchError}
          disabledNote={match ? null : W.matchNeedsContribution}
          onKind={(k) => onChange({ ...form, matchKind: k, matchError: null, matchUpToError: null })}
          onPercent={(t) => onChange({ ...form, matchText: t, matchError: null })}
          onAmount={(t) => onChange({ ...form, matchAmountText: t, matchError: null })}
        />
        {/* A monthly amount from the employer has no cap: "Match stops at" only shows for a percent match. */}
        {form.matchKind === "percent" ? (
          <PercentRow
            title={W.matchStopsAt}
            sub={W.ofPay}
            value={form.matchUpToText}
            error={form.matchUpToError}
            disabledNote={match ? null : W.matchNeedsContribution}
            showNote={false}
            onChange={(t) => onChange({ ...form, matchUpToText: t, matchUpToError: null })}
          />
        ) : null}
        <PercentRow title={W.pension} sub={W.ofPayOptional} value={form.pensionText} error={form.pensionError} onChange={(t) => onChange({ ...form, pensionText: t, pensionError: null })} />
      </div>
      {summary ? (
        <div aria-live="polite">
          <InfoNote icon="Calendar">{summary}</InfoNote>
        </div>
      ) : null}
    </div>
  );
}

/** "Puts in" / "Employer adds": a percent or a set amount each month, picked with two chips; switching keeps the other field's text. */
function KindRow(p: {
  title: string;
  percentSub: string;
  percentChip: string;
  groupLabel: string;
  kind: ContributionKind;
  percentText: string;
  amountText: string;
  error: string | null;
  disabledNote?: string | null;
  onKind: (k: ContributionKind) => void;
  onPercent: (t: string) => void;
  onAmount: (t: string) => void;
}) {
  const amount = p.kind === "amount";
  return (
    <div className={styles.putsIn}>
      {amount ? (
        <PercentRow title={p.title} sub={W.aMonth} unit="dollars" value={p.amountText} error={p.error} onChange={p.onAmount} />
      ) : (
        <PercentRow title={p.title} sub={p.percentSub} value={p.percentText} error={p.error} disabledNote={p.disabledNote ?? null} onChange={p.onPercent} />
      )}
      <div className={styles.chips} role="group" aria-label={p.groupLabel}>
        {(["percent", "amount"] as const).map((k) => (
          <FilterChip key={k} label={k === "percent" ? p.percentChip : W.putsInAmount} selected={p.kind === k} onClick={() => p.kind !== k && p.onKind(k)} />
        ))}
      </div>
    </div>
  );
}

function PercentRow({
  title,
  sub,
  value,
  error,
  disabledNote = null,
  showNote = true,
  unit = "percent",
  onChange,
}: {
  title: string;
  sub: string;
  /** "%" after the field, or "$" inside a wider one. */
  unit?: "percent" | "dollars";
  value: string;
  error: string | null;
  /** Why the field is off (it is while this is set); shown under it unless [showNote] is false (said once for a pair). */
  disabledNote?: string | null;
  showNote?: boolean;
  onChange: (t: string) => void;
}) {
  const id = useId();
  const disabled = disabledNote !== null;
  const describedBy = [error && `${id}-err`, disabled && `${id}-off`].filter(Boolean).join(" ") || undefined;
  return (
    <div className={disabled ? `${styles.percentRow} ${styles.percentOff}` : styles.percentRow}>
      <div className={styles.percentLine}>
        <span className={styles.percentText} aria-hidden="true">
          <span className={styles.percentTitle}>{title}</span>
          <span className={styles.percentSub}>{sub}</span>
        </span>
        <TextField
          label={unit === "dollars" ? `${title}, dollars ${sub}` : `${title}, ${sub}, percent`}
          hideLabel
          prefix={unit === "dollars" ? "$" : undefined}
          value={value}
          onValueChange={onChange}
          numeric
          inputMode="decimal"
          autoComplete="off"
          className={unit === "dollars" ? styles.amountField : styles.percentField}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
        />
        {unit === "percent" ? (
          <span className={styles.percentSign} aria-hidden="true">
            %
          </span>
        ) : null}
      </div>
      {error ? <FieldError id={`${id}-err`}>{error}</FieldError> : null}
      {disabled ? (
        <span id={`${id}-off`} className={showNote ? styles.percentNote : "visually-hidden"}>
          {disabledNote}
        </span>
      ) : null}
    </div>
  );
}

/** A stepper with its title and what it means ("Age … Jul 2041, at 60"); stacked at large text. */
export function StepperRow({
  title,
  subtitle,
  value,
  valueDescription,
  canDecrease,
  canIncrease,
  onStep,
}: {
  title: string;
  subtitle: string;
  value: string;
  valueDescription: string;
  canDecrease: boolean;
  canIncrease: boolean;
  onStep: (delta: -1 | 1) => void;
}) {
  return (
    <div className={styles.stepperRow}>
      <div className={styles.stepperText}>
        <span className={styles.percentTitle}>{title}</span>
        <span className={styles.percentSub} aria-live="polite">
          {subtitle}
        </span>
      </div>
      <Stepper label={title} value={value} valueDescription={valueDescription} canDecrease={canDecrease} canIncrease={canIncrease} onStep={onStep} />
    </div>
  );
}

/** "Age [−] 60 [+]" with when withdrawals start under it. */
export function WithdrawalAgeField(p: { age: number; startText: string; canDecrease: boolean; canIncrease: boolean; onStep: (d: -1 | 1) => void }) {
  return <StepperRow title={W.age} subtitle={p.startText} value={String(p.age)} valueDescription={W.ageValue(p.age)} canDecrease={p.canDecrease} canIncrease={p.canIncrease} onStep={p.onStep} />;
}

/** How long the money lasts: 25 / 30 / 35 / 40 years, and a stepper for any number. */
export function YearsField({ years, untilText, canDecrease, canIncrease, onSet }: { years: number; untilText: string; canDecrease: boolean; canIncrease: boolean; onSet: (n: number) => void }) {
  return (
    <div className={styles.yearsField}>
      <div className={styles.chips} role="group" aria-label={W.yearsChoices}>
        {RETIREMENT.YEARS_PRESETS.map((n) => (
          <FilterChip key={n} label={yearsShort(n)} selected={n === years} onClick={() => onSet(n)} />
        ))}
      </div>
      <StepperRow title={W.yearsAny} subtitle={untilText} value={yearsShort(years)} valueDescription={W.yearsCount(years)} canDecrease={canDecrease} canIncrease={canIncrease} onStep={(d) => onSet(years + d)} />
    </div>
  );
}
