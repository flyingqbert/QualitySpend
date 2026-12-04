"use client";

import { useId, useMemo, useState, type ReactNode } from "react";
import type { Connection } from "@/data/connections";
import { previewBody, useGoalEntries, useGoalPreview, usePaycheckCandidates, type Goal, type GoalWriter } from "@/data/goals";
import {
  EMPTY_GOAL_FORM,
  editorAccountOptions,
  goalFormCheck,
  goalFormFrom,
  goalInput,
  paycheckSchedule,
  paycheckSubtitle,
  type GoalFormField,
  type GoalFormInput,
  type GoalFormProblem,
} from "@/display";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import {
  Button,
  CheckboxRow,
  ConfirmDialog,
  EmptyState,
  FilterChip,
  Icon,
  InfoNote,
  InlineErrorBanner,
  LabeledSwitch,
  MoneyField,
  OptionGroup,
  OptionRow,
  SelectField,
  Sheet,
  SkeletonList,
  TextField,
  useToast,
} from "@/ui";
import { GOAL_FORM_ERRORS, GOALS } from "./strings";
import styles from "./Goals.module.css";

type Errors = Partial<Record<GoalFormField, string>>;

const errorsOf = (problems: Partial<Record<GoalFormField, GoalFormProblem>>): Errors =>
  Object.fromEntries(Object.entries(problems).map(([f, p]) => [f, GOAL_FORM_ERRORS[p]])) as Errors;

/** Which fields an edit touches, so their errors clear as they're fixed. */
const FIELD_OF: Partial<Record<keyof GoalFormInput, GoalFormField[]>> = {
  name: ["name"],
  goalText: ["goal"],
  accountId: ["account", "paycheck"],
  amountText: ["amount"],
  autoSave: ["amount", "paycheck", "every"],
  schedule: ["paycheck", "day"],
  dayText: ["day"],
  lastDay: ["day"],
  paycheck: ["paycheck"],
  everyText: ["every"],
  increaseOn: ["increase", "increaseMonths"],
  increaseKind: ["increase"],
  increaseText: ["increase"],
  increaseMonthsText: ["increaseMonths"],
};

/**
 * New / Edit goal (Android `GoalEditorSheet` + `GoalEditorFields`): name, goal amount, account, Auto save; with it on,
 * the amount, When (Day of the month / Paycheck chips; Paycheck with no payer opens the picker, which replaces the
 * editor until a payer is picked), and Increase automatically. The notes under the form are the server's preview of
 * what's typed (`POST /v1/goals/preview`). Save checks the form first (shared `GoalFormInput.check`); a duplicate name
 * is said under Name. Editing offers Delete goal (with a confirmation that counts purchases paid from it).
 */
export function GoalEditor({
  goal,
  connections,
  writer,
  onClose,
  onDone,
  onDeleted,
}: {
  /** Null for a new goal. */
  goal: Goal | null;
  connections: readonly Connection[];
  writer: GoalWriter;
  onClose: () => void;
  /** Saved: close and say [message]. */
  onDone: (message: string) => void;
  onDeleted: () => void;
}) {
  const isNew = goal === null;
  const options = useMemo(() => editorAccountOptions(connections, goal?.accountId ?? null), [connections, goal?.accountId]);
  const [form, setForm] = useState<GoalFormInput>(() => {
    if (goal) return goalFormFrom(goal);
    const only = options.length === 1 ? options[0]!.id : null;
    return { ...EMPTY_GOAL_FORM, accountId: only };
  });
  // A new goal with nowhere to save yet picks the account once one appears (Android: the only one, saving a tap).
  const only = options.length === 1 ? options[0]!.id : null;
  if (isNew && form.accountId === null && only !== null) setForm((f) => ({ ...f, accountId: only }));
  const accountRequired = goal === null || goal.accountId !== null;
  const [errors, setErrors] = useState<Errors>({});
  const [saving, setSaving] = useState(false);
  const [picking, setPicking] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const toast = useToast();
  const plaid = usePlaidLink();
  const id = useId();

  const change = (patch: Partial<GoalFormInput>) => {
    setForm((f) => ({ ...f, ...patch }));
    const cleared = Object.keys(patch).flatMap((k) => FIELD_OF[k as keyof GoalFormInput] ?? []);
    if (cleared.length) setErrors((e) => Object.fromEntries(Object.entries(e).filter(([f]) => !cleared.includes(f as GoalFormField))));
  };

  const check = goalFormCheck(form, accountRequired);
  const derived = useGoalPreview(check.draft && form.autoSave ? previewBody(check.draft, goal?.id ?? null) : null);

  const save = async () => {
    if (saving) return;
    setErrors(errorsOf(check.problems));
    const draft = check.draft;
    if (!draft) return;
    setSaving(true);
    const r = goal === null ? await writer.create(draft) : await writer.update(goal.id, draft);
    setSaving(false);
    if (r.ok) onDone(isNew ? GOALS.created(r.value.name) : GOALS.saved(r.value.name));
    else if (r.error.kind === "duplicate_name") setErrors((e) => ({ ...e, name: r.error.message }));
    else toast.show({ message: r.error.message });
  };

  const setSchedule = (schedule: GoalFormInput["schedule"]) => {
    change({ schedule });
    // Fewest clicks: Paycheck with none picked goes straight to the list (an account comes first).
    if (schedule === "paycheck" && form.paycheck === null) openPicker();
  };
  const openPicker = () => {
    if (form.accountId === null) {
      setErrors((e) => ({ ...e, account: GOALS.accountFirst }));
      return;
    }
    setPicking(true);
  };
  /** Closed without a payer: back to a day of the month, so the form isn't left on a schedule it can't save. */
  const closePicker = () => {
    setPicking(false);
    setForm((f) => (f.schedule === "paycheck" && f.paycheck === null ? { ...f, schedule: "day_of_month" } : f));
  };

  const formId = `${id}-goal`;
  const preparing = isPreparing(plaid.preparing, { kind: "new" });

  if (isNew && options.length === 0) {
    // Nowhere to put the money yet: no form that can't be saved, just the way forward.
    return (
      <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} title={GOALS.editorNew}>
        <EmptyState
          icon="Bank"
          title={GOALS.noAccountsTitle}
          body={GOALS.noAccounts}
          actionLabel={preparing ? GOALS.openingPlaid : GOALS.linkAccount}
          onAction={() => (preparing ? undefined : plaid.link())}
          headingLevel="h3"
        />
      </Sheet>
    );
  }

  return (
    <>
      <Sheet
        open={!picking}
        onOpenChange={(o) => (o ? undefined : onClose())}
        title={isNew ? GOALS.editorNew : GOALS.editorEdit}
        subtitle={goal?.name}
        footer={
          <Button type="submit" form={formId} variant="primary" fullWidth loading={saving} loadingText={GOALS.saving}>
            {isNew ? GOALS.create : GOALS.save}
          </Button>
        }
      >
        <form
          id={formId}
          noValidate
          className={styles.form}
          onSubmit={(e) => {
            e.preventDefault();
            void save();
          }}
        >
          <TextField
            label={GOALS.name}
            value={form.name}
            onValueChange={(name) => change({ name })}
            placeholder={GOALS.namePlaceholder}
            error={errors.name}
            autoCapitalize="words"
            autoComplete="off"
            autoFocus={isNew}
          />
          <MoneyField label={GOALS.amount} value={form.goalText} onValueChange={(goalText) => change({ goalText })} error={errors.goal} />
          <AccountField form={form} options={options} error={errors.account} onPick={(accountId) => change(accountId === form.accountId ? { accountId } : { accountId, paycheck: null })} />
          <LabeledSwitch
            label={GOALS.autoSave}
            description={form.autoSave ? GOALS.autoSaveOn : GOALS.autoSaveOff}
            checked={form.autoSave}
            onCheckedChange={(autoSave) => change({ autoSave })}
          />
          {form.autoSave ? (
            <>
              <MoneyField
                label={form.schedule === "paycheck" ? GOALS.contributionPaycheck : GOALS.contribution}
                value={form.amountText}
                onValueChange={(amountText) => change({ amountText })}
                error={errors.amount}
              />
              <ScheduleField form={form} errors={errors} change={change} onSchedule={setSchedule} onPickPaycheck={openPicker} />
              <IncreaseField form={form} errors={errors} change={change} />
              {derived && (derived.nextContribution || derived.increaseText || derived.projectionText) ? (
                <div className={styles.previews} aria-live="polite" aria-label={GOALS.preview} role="group">
                  {derived.nextContribution ? <InfoNote icon="Calendar">{derived.nextContribution.text}</InfoNote> : null}
                  {derived.increaseText ? <InfoNote icon="Sync">{derived.increaseText}</InfoNote> : null}
                  {derived.projectionText ? <InfoNote icon="CheckCircle">{derived.projectionText}</InfoNote> : null}
                </div>
              ) : null}
            </>
          ) : null}
          {isNew ? null : (
            <>
              <hr className={styles.divider} />
              <Button variant="text" icon="Trash" muted className={styles.startButton} onClick={() => setConfirmDelete(true)}>
                {GOALS.delete}
              </Button>
            </>
          )}
        </form>
      </Sheet>
      {picking && form.accountId ? (
        <PaycheckPicker
          accountId={form.accountId}
          selected={form.paycheck?.payer ?? null}
          onPick={(c) => {
            const every = goalInput.paycheckEvery(form.everyText) ?? 1;
            change({ schedule: "paycheck", paycheck: paycheckSchedule(c, every) });
            setPicking(false);
          }}
          onClose={closePicker}
        />
      ) : null}
      {goal ? <DeleteGoal goal={goal} open={confirmDelete} writer={writer} onCancel={() => setConfirmDelete(false)} onDeleted={onDeleted} /> : null}
    </>
  );
}

/** "Delete Couch?": its history goes too; purchases paid from it (in the loaded history) count again. */
function DeleteGoal({ goal, open, writer, onCancel, onDeleted }: { goal: Goal; open: boolean; writer: GoalWriter; onCancel: () => void; onDeleted: () => void }) {
  const entries = useGoalEntries(goal.id);
  const toast = useToast();
  const paid = entries.data?.pages.flatMap((p) => p.items).filter((e) => e.kind === "paid").length ?? 0;
  return (
    <ConfirmDialog
      open={open}
      onOpenChange={(o) => (o ? undefined : onCancel())}
      title={GOALS.deleteTitle(goal.name)}
      body={paid > 0 ? GOALS.deleteBodyPaid(paid) : GOALS.deleteBody}
      confirmLabel={GOALS.deleteConfirm}
      dismissLabel={GOALS.cancel}
      destructive
      onConfirm={() => {
        onDeleted();
        void writer.delete(goal.id).then((r) => toast.show({ message: r.ok ? GOALS.deletedMsg(goal.name) : r.error.message }));
      }}
    />
  );
}

/** "From account": the account's name when it's the only choice, a pick-one list otherwise. */
function AccountField({
  form,
  options,
  error,
  onPick,
}: {
  form: GoalFormInput;
  options: ReturnType<typeof editorAccountOptions>;
  error?: string;
  onPick: (id: string) => void;
}) {
  const plaid = usePlaidLink();
  const single = options.length === 1 && options[0]!.id === form.accountId && !options[0]!.unavailable ? options[0]! : null;
  return (
    <div className={styles.block}>
      {options.length === 0 ? (
        // Editing a goal whose bank was removed, with nothing else to pick: it can still be renamed.
        <>
          <span className={styles.fieldLabel}>{GOALS.account}</span>
          <InfoNote icon="Bank">{GOALS.noAccounts}</InfoNote>
          <Button variant="text" icon="Plus" className={styles.startButton} onClick={() => plaid.link()}>
            {GOALS.linkAccount}
          </Button>
        </>
      ) : single ? (
        <>
          <span className={styles.fieldLabel}>{GOALS.account}</span>
          <span className={styles.single}>
            <span className={styles.singleTitle}>{single.title}</span>
            {single.subtitle ? <span className={styles.singleSub}>{single.subtitle}</span> : null}
          </span>
        </>
      ) : (
        <>
          <span className={styles.fieldLabel} aria-hidden="true">
            {GOALS.account}
          </span>
          <OptionGroup label={GOALS.account}>
            {options.map((a) => (
              <OptionRow
                key={a.id}
                title={a.title}
                subtitle={a.unavailable ? GOALS.accountUnavailable : (a.subtitle ?? undefined)}
                selected={a.id === form.accountId}
                onSelect={() => onPick(a.id)}
              />
            ))}
          </OptionGroup>
        </>
      )}
      {error ? <ErrorLine text={error} /> : options.length ? <p className={styles.hint}>{GOALS.onPaper}</p> : null}
    </div>
  );
}

function ScheduleField({
  form,
  errors,
  change,
  onSchedule,
  onPickPaycheck,
}: {
  form: GoalFormInput;
  errors: Errors;
  change: (p: Partial<GoalFormInput>) => void;
  onSchedule: (s: GoalFormInput["schedule"]) => void;
  onPickPaycheck: () => void;
}) {
  const every = goalInput.paycheckEvery(form.everyText) ?? 1;
  return (
    <div className={styles.block}>
      <ChipGroup label={GOALS.when}>
        <FilterChip label={GOALS.scheduleDay} selected={form.schedule === "day_of_month"} onClick={() => onSchedule("day_of_month")} />
        <FilterChip label={GOALS.schedulePaycheck} selected={form.schedule === "paycheck"} onClick={() => onSchedule("paycheck")} />
      </ChipGroup>
      {form.schedule === "day_of_month" ? (
        <>
          {form.lastDay ? null : (
            <>
              <div className={styles.inline}>
                <span aria-hidden="true">{GOALS.onDay}</span>
                <TextField
                  label={GOALS.dayA11y}
                  hideLabel
                  value={form.dayText}
                  onValueChange={(t) => change({ dayText: t.replace(/\D/g, "").slice(0, 2) })}
                  inputMode="numeric"
                  autoComplete="off"
                  numeric
                  className={styles.small}
                  aria-invalid={errors.day ? true : undefined}
                />
                <span aria-hidden="true">{GOALS.ofMonth}</span>
              </div>
              {errors.day ? <ErrorLine text={errors.day} /> : null}
            </>
          )}
          <CheckboxRow
            label={GOALS.lastDay}
            checked={form.lastDay}
            onCheckedChange={(on) => change({ lastDay: on, dayText: !on && form.dayText.trim() === "" ? "28" : form.dayText })}
          />
        </>
      ) : (
        <>
          <SelectField
            label={GOALS.paycheck}
            value={form.paycheck?.payerName ?? GOALS.paycheckPick}
            placeholder={form.paycheck === null}
            onClick={onPickPaycheck}
            error={errors.paycheck}
          />
          <div className={styles.inline}>
            <span aria-hidden="true">{GOALS.every}</span>
            <TextField
              label={GOALS.everyA11y}
              hideLabel
              value={form.everyText}
              onValueChange={(t) => change({ everyText: t.replace(/\D/g, "").slice(0, 2) })}
              inputMode="numeric"
              autoComplete="off"
              numeric
              className={styles.small}
              aria-invalid={errors.every ? true : undefined}
            />
            <span aria-hidden="true">{GOALS.paychecksWord(every)}</span>
          </div>
          {errors.every ? <ErrorLine text={errors.every} /> : null}
        </>
      )}
    </div>
  );
}

function IncreaseField({ form, errors, change }: { form: GoalFormInput; errors: Errors; change: (p: Partial<GoalFormInput>) => void }) {
  const percent = form.increaseKind === "percent";
  const months = goalInput.increaseMonths(form.increaseMonthsText) ?? 1;
  return (
    <div className={styles.block}>
      <LabeledSwitch label={GOALS.increase} description={GOALS.increaseDescription} checked={form.increaseOn} onCheckedChange={(increaseOn) => change({ increaseOn })} />
      {form.increaseOn ? (
        <>
          <ChipGroup label={GOALS.increaseKind}>
            <FilterChip label={GOALS.increasePercent} selected={percent} onClick={() => change({ increaseKind: "percent" })} />
            <FilterChip label={GOALS.increaseAmount} selected={!percent} onClick={() => change({ increaseKind: "amount" })} />
          </ChipGroup>
          {/* Two groups that wrap as units ("By [5] %" / "every [12] months"), so a unit never leaves its field. */}
          <div className={styles.inline}>
            <span className={styles.group}>
              <span aria-hidden="true">{GOALS.increaseBy}</span>
              <TextField
                label={percent ? GOALS.increaseByPercentA11y : GOALS.increaseByAmountA11y}
                hideLabel
                value={form.increaseText}
                onValueChange={(increaseText) => change({ increaseText })}
                prefix={percent ? undefined : "$"}
                inputMode="decimal"
                autoComplete="off"
                numeric
                className={percent ? styles.small : styles.medium}
                aria-invalid={errors.increase ? true : undefined}
              />
              {percent ? <span aria-hidden="true">%</span> : null}
            </span>
            <span className={styles.group}>
              <span aria-hidden="true">{GOALS.increaseEvery}</span>
              <TextField
                label={GOALS.increaseMonthsA11y}
                hideLabel
                value={form.increaseMonthsText}
                onValueChange={(t) => change({ increaseMonthsText: t.replace(/\D/g, "").slice(0, 3) })}
                inputMode="numeric"
                autoComplete="off"
                numeric
                className={styles.small}
                aria-invalid={errors.increaseMonths ? true : undefined}
              />
              <span aria-hidden="true">{GOALS.monthsWord(months)}</span>
            </span>
          </div>
          {errors.increase ? <ErrorLine text={errors.increase} /> : null}
          {errors.increaseMonths ? <ErrorLine text={errors.increaseMonths} /> : null}
        </>
      ) : null}
    </div>
  );
}

/** "Pick a paycheck" (Android `PaycheckPickerSheet`): the account's repeating deposits; selecting one picks it. */
function PaycheckPicker({
  accountId,
  selected,
  onPick,
  onClose,
}: {
  accountId: string;
  selected: string | null;
  onPick: (c: NonNullable<ReturnType<typeof usePaycheckCandidates>["data"]>[number]) => void;
  onClose: () => void;
}) {
  const candidates = usePaycheckCandidates(accountId);
  const list = candidates.data;
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} title={GOALS.pickerTitle}>
      {!list ? (
        candidates.error ? (
          <InlineErrorBanner message={candidates.error.readMessage} onRetry={() => void candidates.refetch()} />
        ) : (
          <SkeletonList rows={3} label={GOALS.pickerLoading} />
        )
      ) : list.length === 0 ? (
        <EmptyState icon="Bank" title={GOALS.pickerNoneTitle} body={GOALS.pickerNone} actionLabel={GOALS.pickerNoneAction} onAction={onClose} headingLevel="h3" />
      ) : (
        <div className={styles.block}>
          <p className={styles.hint}>{GOALS.pickerHint}</p>
          <OptionGroup label={GOALS.pickerTitle}>
            {list.map((c) => (
              <OptionRow key={c.payer} title={c.name} subtitle={paycheckSubtitle(c)} selected={c.payer === selected} onSelect={() => onPick(c)} />
            ))}
          </OptionGroup>
        </div>
      )}
    </Sheet>
  );
}

/** A labelled row of chips (Android's FieldLabel + FlowRow). */
function ChipGroup({ label, children }: { label: string; children: ReactNode }) {
  const id = useId();
  return (
    <div className={styles.block}>
      <span className={styles.fieldLabel} id={id}>
        {label}
      </span>
      <div role="group" aria-labelledby={id} className={styles.chips}>
        {children}
      </div>
    </div>
  );
}

function ErrorLine({ text }: { text: string }) {
  return (
    <p className={styles.error} role="alert">
      <Icon name="Warning" size={14} />
      {text}
    </p>
  );
}
