"use client";

import type { FormEvent } from "react";
import { useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import type { RetirementPerson, RetirementPlan, RetirementProjection, RetirementWriter, PersonChange } from "@/data/retirement";
import { retirementKeys, useRetirementPreview, zeroedPerson } from "@/data/retirement";
import { balanceSheet as balanceModel, linkOutcome, withSettingsSuffix, type RetirementUndo } from "@/display/retirementBalance";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import { monthShort } from "@/display";
import {
  ageTodayText,
  birthRange,
  canWorkLonger,
  clampYears,
  inRange,
  latestStopMonth,
  nameProblem,
  parseAmount,
  parsePercent,
  payFormFrom,
  paySummary,
  payText,
  paySpoken,
  balanceText,
  balanceSpoken,
  percentProblem,
  percentText,
  RETIREMENT,
  retirementMoney,
  steppedAge,
  stopRange,
  stopShownYear,
  taxChoices,
  payChanges,
  validatePay,
  withdrawalAgeStepper,
  withdrawalFix,
  withdrawalFixAge,
  withdrawalStartsAtAge,
  workLonger,
  yearsStepper,
  amountText,
  type RetirementPayForm,
} from "@/display/retirement";
import { HIDDEN_AMOUNTS, type AmountVisibility } from "@/display/hiddenAmounts";
import { Button, ConfirmDialog, FilterChip, ListCard, MonthGridPicker, NavigationRow, Sheet, TextField, useToast } from "@/ui";
import { BalanceEditor } from "./BalanceEditor";
import { NameField, PayFields, WithdrawalAgeField, WithdrawalFixBox, YearsField } from "./RetirementFields";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./Retirement.module.css";

/** Which dialog is open (one at a time; an editor opened from person settings goes back to it when closed). */
export type RetirementSheet =
  | { kind: "settings"; id: string }
  | { kind: "balance"; id: string; text: string; error: string | null; fromSettings: boolean }
  | { kind: "name"; id: string; text: string; error: string | null }
  | { kind: "birth"; id: string }
  | { kind: "pay"; id: string; form: RetirementPayForm }
  | { kind: "stop"; id: string; year: number | null }
  | { kind: "age"; id: string }
  | { kind: "years"; id: string }
  | { kind: "tax" }
  | { kind: "taxOther"; text: string; error: string | null }
  | { kind: "delete"; id: string };

export type PersonField = "balance" | "name" | "birth" | "pay" | "stop" | "age" | "years";

/** The person an editor belongs to when it was opened from their settings (closing goes back there). */
export function editorOf(s: RetirementSheet | null): string | null {
  if (!s) return null;
  switch (s.kind) {
    case "balance":
      return s.fromSettings ? s.id : null;
    case "name":
    case "birth":
    case "pay":
    case "stop":
    case "age":
    case "years":
    case "delete":
      return s.id;
    default:
      return null;
  }
}

/** Tap-save editors: each tap saves, and closing person settings offers one Undo for the whole visit. */
export const tapSaves = (s: RetirementSheet) => s.kind === "birth" || s.kind === "stop" || s.kind === "age" || s.kind === "years";

export function balanceSheet(p: RetirementPerson, fromSettings: boolean): RetirementSheet {
  return { kind: "balance", id: p.id, text: amountText(p.balanceCents), error: null, fromSettings };
}

export function fieldSheet(p: RetirementPerson, field: PersonField): RetirementSheet {
  switch (field) {
    case "balance":
      return balanceSheet(p, true);
    case "name":
      return { kind: "name", id: p.id, text: p.name, error: null };
    case "pay":
      return { kind: "pay", id: p.id, form: payFormFrom(p) };
    case "stop":
      return { kind: "stop", id: p.id, year: null };
    default:
      return { kind: field, id: p.id };
  }
}

/**
 * Retirement's dialogs (Android `RetirementSheetContent` + the delete dialog). Tap-save editors (birth, stop month,
 * withdrawal age, years) save on each tap; typed ones (balance, name, pay, a typed tax rate) have Save. Every save
 * shows at once (the preview's figures) and goes back with the save's error if the server says no.
 */
export function RetirementSheets({
  sheet,
  plan,
  projection,
  today,
  zone,
  writer,
  onSheet,
  onClose,
  onCloseAll,
  onError,
  visibility,
  deleteVisibility,
  access,
  now,
}: {
  sheet: RetirementSheet | null;
  /** The answers as shown (saved, plus saves on their way). */
  plan: RetirementPlan;
  projection: RetirementProjection | null;
  today: string;
  zone: string;
  writer: RetirementWriter;
  onSheet: (s: RetirementSheet) => void;
  /** Close (or back to person settings, for an editor opened there). */
  onClose: () => void;
  /** Close everything (a deleted person's settings can't stay open). */
  onCloseAll: () => void;
  onError: (message: string) => void;
  /** Hide balances: a person's settings rows (Balance today, Pay) follow that person's peek. Editors show real values. */
  visibility: (personId: string) => AmountVisibility;
  /** The delete dialog's income: masked whenever Hide balances is on (reaching Delete isn't a peek). */
  deleteVisibility: AmountVisibility;
  /** Who may link accounts and fix banks (the family's owner), and the owner's name for a member's lines. */
  access: RetirementAccess;
  /** ISO instant the relative dates are worded against ("synced 3 hours ago"). */
  now: string;
}) {
  const [deleting, setDeleting] = useState(false);
  const person = sheet && "id" in sheet ? (plan.people.find((p) => p.id === sheet.id) ?? null) : null;
  const proj = person ? (projection?.people.find((r) => r.personId === person.id) ?? null) : null;
  const deleteBody = useDeleteBody(sheet?.kind === "delete" ? sheet.id : null, plan, deleteVisibility);

  const save = (id: string, change: PersonChange) => {
    void writer.updatePerson(id, change).then((r) => {
      if (!r.ok) onError(r.error.message);
    });
  };
  const saveSettings = (change: { taxRateBp: number }) => {
    void writer.updateSettings(change).then((r) => {
      if (!r.ok) onError(r.error.message);
    });
  };
  const open = (v: boolean) => {
    if (!v) onClose();
  };

  if (!sheet) return null;

  if (sheet.kind === "tax" || sheet.kind === "taxOther") {
    const tax = taxChoices(plan.settings);
    if (sheet.kind === "tax") {
      return (
        <Sheet open onOpenChange={open} title={W.taxTitle} subtitle={W.taxSubtitle}>
          <div className={styles.chips} role="group" aria-label={W.taxChoices}>
            {tax.presets.map((o) => (
              <FilterChip
                key={o.bp}
                label={o.text}
                selected={o.selected}
                onClick={() => {
                  saveSettings({ taxRateBp: o.bp });
                  onClose();
                }}
              />
            ))}
            <FilterChip
              label={tax.otherSelected ? tax.otherText : W.taxOther}
              selected={tax.otherSelected}
              onClick={() => onSheet({ kind: "taxOther", text: percentText(plan.settings.taxRateBp), error: null })}
            />
          </div>
        </Sheet>
      );
    }
    const submit = (e?: FormEvent) => {
      e?.preventDefault();
      const bp = parsePercent(sheet.text, RETIREMENT.TAX_MAX_BP, false);
      if (bp === null) return onSheet({ ...sheet, error: percentProblem(RETIREMENT.TAX_MAX_BP) });
      saveSettings({ taxRateBp: bp });
      onClose();
    };
    return (
      <Sheet open onOpenChange={open} title={W.taxTitle} subtitle={W.taxSubtitle} footer={<SaveButton form="retirement-tax" />}>
        <form id="retirement-tax" onSubmit={submit} noValidate>
          <TextField
            label={W.taxField}
            hideLabel
            value={sheet.text}
            onValueChange={(t) => onSheet({ ...sheet, text: t, error: null })}
            numeric
            inputMode="decimal"
            autoComplete="off"
            autoFocus
            error={sheet.error ?? undefined}
          />
        </form>
      </Sheet>
    );
  }

  if (!person) return null;
  const close = onClose;

  switch (sheet.kind) {
    case "settings": {
      const v = visibility(person.id);
      // A synced balance adds "· synced 3 hours ago" (no amount, so never masked).
      const bal = withSettingsSuffix(balanceText(person, v), balanceSpoken(person, v), person, now, zone);
      const rows: { field: PersonField; title: string; value: string; spoken?: string }[] = [
        { field: "balance", title: W.balanceToday, value: bal.value, spoken: `${W.balanceToday}, ${bal.spoken}` },
        { field: "name", title: W.name, value: person.name },
        { field: "birth", title: W.birthDate, value: W.birthValue(monthShort(person.birthMonth), ageTodayText(person, today)) },
        { field: "pay", title: W.pay, value: payText(person, v), spoken: `${W.pay}, ${paySpoken(person, v)}` },
        { field: "stop", title: W.stopsWorking, value: monthShort(person.stopWorkMonth) },
        ...(proj
          ? [
              { field: "age" as const, title: W.withdrawalsStartAt, value: W.withdrawalValue(person.withdrawalAge, monthShort(proj.withdrawalMonth)) },
              { field: "years" as const, title: W.moneyLasts, value: W.yearsValue(person.retirementYears, monthShort(proj.endMonth)) },
            ]
          : []),
      ];
      return (
        <Sheet open onOpenChange={open} title={W.personSettings(person.name)}>
          <div className={styles.settings}>
            <ListCard>
              {rows.map((r) => (
                <NavigationRow
                  key={r.field}
                  title={r.title}
                  subtitle={r.value}
                  accessibilityLabel={v === "hidden" ? r.spoken : undefined}
                  onClick={() => onSheet(fieldSheet(person, r.field))}
                />
              ))}
            </ListCard>
            <ListCard>
              <NavigationRow title={W.deletePerson} destructive showChevron={false} onClick={() => onSheet({ kind: "delete", id: person.id })} />
            </ListCard>
          </div>
        </Sheet>
      );
    }

    case "balance":
      return (
        <BalanceSheet
          sheet={sheet}
          plan={plan}
          person={person}
          access={access}
          now={now}
          zone={zone}
          writer={writer}
          onSheet={onSheet}
          onClose={close}
          onError={onError}
          onSave={(cents) => save(person.id, { balanceCents: cents })}
        />
      );

    case "name": {
      const submit = (e?: FormEvent) => {
        e?.preventDefault();
        const problem = nameProblem(sheet.text);
        if (problem) return onSheet({ ...sheet, error: problem });
        close();
        if (sheet.text.trim() !== person.name) save(person.id, { name: sheet.text.trim() });
      };
      return (
        <Sheet open onOpenChange={open} title={W.name} footer={<SaveButton form="retirement-name" />}>
          <form id="retirement-name" onSubmit={submit} noValidate>
            <NameField value={sheet.text} onChange={(t) => onSheet({ ...sheet, text: t, error: null })} error={sheet.error} autoFocus />
          </form>
        </Sheet>
      );
    }

    case "pay": {
      const submit = (e?: FormEvent) => {
        e?.preventDefault();
        const { form, values } = validatePay(sheet.form);
        if (!values) return onSheet({ ...sheet, form });
        close();
        const change: PersonChange = {};
        const next = payChanges(values, person);
        for (const k of ["salaryCents", "contributionKind", "contributionBp", "contributionMonthlyCents", "matchKind", "matchMonthlyCents", "matchBp", "matchUpToBp", "pensionBp"] as const) {
          if (next[k] !== person[k]) (change as Record<string, unknown>)[k] = next[k];
        }
        if (Object.keys(change).length) save(person.id, change);
      };
      return (
        <Sheet open onOpenChange={open} title={W.pay} footer={<SaveButton form="retirement-pay" />}>
          <form id="retirement-pay" onSubmit={submit} noValidate>
            <PayFields form={sheet.form} summary={paySummary(sheet.form)} onChange={(form) => onSheet({ ...sheet, form })} />
          </form>
        </Sheet>
      );
    }

    case "birth": {
      const range = birthRange(person, today);
      const fix = withdrawalFix(person, today);
      return (
        <Sheet open onOpenChange={open} title={W.birthTitle(person.name)} subtitle={W.birthSubtitle(ageTodayText(person, today))}>
          <div className={styles.form}>
            <MonthGridPicker
              selected={person.birthMonth}
              isEnabled={(m) => inRange(m, range)}
              onPick={(m) => {
                save(person.id, { birthMonth: m });
                // Withdrawals now land before the stop month: stay for the one-tap fix; otherwise back to settings.
                if (withdrawalFixAge({ ...person, birthMonth: m }, today) === null) close();
              }}
            />
            {fix ? (
              <WithdrawalFixBox
                fix={fix}
                onFix={() => {
                  save(person.id, { withdrawalAge: fix.age });
                  close();
                }}
              />
            ) : null}
          </div>
        </Sheet>
      );
    }

    case "stop": {
      const range = stopRange(person, today);
      const shown = stopShownYear(person, sheet.year, range);
      const longer = canWorkLonger(person) ? workLonger(person) : null;
      return (
        <Sheet open onOpenChange={open} title={W.stopTitle(person.name)} subtitle={W.stopSubtitle(monthShort(person.stopWorkMonth))}>
          <div className={styles.form}>
            <MonthGridPicker
              key={shown}
              selected={person.stopWorkMonth}
              initialYear={shown}
              isEnabled={(m) => inRange(m, range)}
              onPick={(m) => {
                save(person.id, { stopWorkMonth: m });
                close();
              }}
            />
            <p className={styles.caption}>{W.stopLatest(monthShort(latestStopMonth(person, today)), person.withdrawalAge)}</p>
            {longer ? (
              <Button
                variant="text"
                className={styles.pullLeft}
                onClick={() => {
                  save(person.id, { withdrawalAge: longer.withdrawalAge });
                  onSheet({ ...sheet, year: longer.year });
                }}
              >
                {W.workLonger(longer.withdrawalAge)}
              </Button>
            ) : null}
          </div>
        </Sheet>
      );
    }

    case "age": {
      const stepper = proj ? withdrawalAgeStepper(person, proj, today) : { canDecrease: false, canIncrease: false };
      const start = proj
        ? withdrawalStartsAtAge(person.birthMonth, person.withdrawalAge, proj)
          ? W.startLabel(monthShort(proj.withdrawalMonth), person.withdrawalAge)
          : W.startLabelStop(monthShort(proj.withdrawalMonth))
        : "";
      return (
        <Sheet open onOpenChange={open} title={W.withdrawalsStartAt} subtitle={W.tappingSaves}>
          <div className={styles.form}>
            <WithdrawalAgeField
              age={person.withdrawalAge}
              startText={start}
              canDecrease={stepper.canDecrease}
              canIncrease={stepper.canIncrease}
              onStep={(d) => save(person.id, { withdrawalAge: steppedAge(person.withdrawalAge, d) })}
            />
            {proj ? <p className={styles.caption}>{W.notBeforeStop(monthShort(proj.stopMonth), proj.stopAge)}</p> : null}
          </div>
        </Sheet>
      );
    }

    case "years": {
      const stepper = yearsStepper(person);
      return (
        <Sheet open onOpenChange={open} title={W.moneyLasts} subtitle={W.tappingSaves}>
          <YearsField
            years={person.retirementYears}
            untilText={proj ? W.yearsUntil(monthShort(proj.endMonth), proj.endAge) : ""}
            canDecrease={stepper.canDecrease}
            canIncrease={stepper.canIncrease}
            onSet={(n) => save(person.id, { retirementYears: clampYears(n) })}
          />
        </Sheet>
      );
    }

    case "delete":
      return (
        <ConfirmDialog
          open
          onOpenChange={(v) => {
            if (!v && !deleting) close();
          }}
          title={W.deleteTitle(person.name)}
          body={plan.people.length < 2 ? W.deleteBodyLast : deleteBody ? W.deleteBody(deleteBody) : W.deleteBodyWaiting}
          bodySpoken={plan.people.length >= 2 && deleteVisibility === "hidden" ? W.deleteBody(HIDDEN_AMOUNTS.SPOKEN) : undefined}
          confirmLabel={W.delete}
          dismissLabel={W.cancel}
          destructive
          loading={deleting}
          loadingText={W.deleting}
          onConfirm={() => {
            setDeleting(true);
            void writer.deletePerson(person.id).then((r) => {
              setDeleting(false);
              if (r.ok) onCloseAll();
              else {
                onError(r.error.message);
                onClose();
              }
            });
          }}
        />
      );
  }
}

/** Who's looking: the owner links accounts and fixes banks; a member reads them (and can still type a balance). */
export interface RetirementAccess {
  canEdit: boolean;
  ownerName: string;
}

type BalanceState = Extract<RetirementSheet, { kind: "balance" }>;

/**
 * The Balance editor with its ticks, Fix and Save. A tick or untick is optimistic (the writer's `link` / `unlink`); a
 * move, or a balance typed in again, says so in a toast with Undo; a failure rolls back and says why. Whenever the
 * person's links change, the field (if it comes back) shows the balance as it is now.
 */
function BalanceSheet({
  sheet,
  plan,
  person,
  access,
  now,
  zone,
  writer,
  onSheet,
  onClose,
  onError,
  onSave,
}: {
  sheet: BalanceState;
  plan: RetirementPlan;
  person: RetirementPerson;
  access: RetirementAccess;
  now: string;
  zone: string;
  writer: RetirementWriter;
  onSheet: (s: RetirementSheet) => void;
  onClose: () => void;
  onError: (message: string) => void;
  onSave: (cents: number) => void;
}) {
  const qc = useQueryClient();
  const toast = useToast();
  const plaid = usePlaidLink();
  const model = balanceModel(plan, person.id, access.canEdit, access.ownerName, now, zone);
  // The links changed (a tick, an untick, someone else's move): prefill the field with the balance shown now.
  const links = `${person.balanceSource}|${person.accountIds.join(",")}`;
  const [seen, setSeen] = useState(links);
  useEffect(() => {
    if (links === seen) return;
    setSeen(links);
    onSheet({ ...sheet, text: amountText(person.balanceCents), error: null });
    // Only when the links change; the text is the person's own while they type.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [links]);
  if (!model) return null;

  const say = (personId: string, accountId: string, linked: boolean, r: Awaited<ReturnType<RetirementWriter["link"]>>) => {
    if (!r.ok) return onError(r.error.message);
    const after = qc.getQueryData<RetirementPlan>(retirementKeys.plan);
    const o = after ? linkOutcome(after, personId, accountId, linked, r.value) : null;
    if (!o) return;
    const undo = o.undo;
    toast.show({ message: o.text, ...(undo ? { actionLabel: W.undo, onAction: () => relink(undo) } : {}) });
  };
  const relink = (u: RetirementUndo) => {
    // The person was deleted since: nothing to link back to.
    if (!qc.getQueryData<RetirementPlan>(retirementKeys.plan)?.people.some((p) => p.id === u.personId)) return;
    void writer.link(u.personId, u.accountId).then((r) => {
      if (!r.ok) onError(r.error.message);
    });
  };
  const toggle = (accountId: string, checked: boolean) => {
    if (!access.canEdit) return;
    void (checked ? writer.link(person.id, accountId) : writer.unlink(person.id, accountId)).then((r) => say(person.id, accountId, checked, r));
  };
  const submit = () => {
    const cents = parseAmount(sheet.text);
    if (cents === null) return onSheet({ ...sheet, error: RETIREMENT.AMOUNT_PROBLEM });
    onClose();
    onSave(cents);
  };
  return (
    <BalanceEditor
      model={model}
      text={sheet.text}
      error={sheet.error}
      onText={(t) => onSheet({ ...sheet, text: t, error: null })}
      onSubmit={submit}
      onToggle={toggle}
      onFix={(itemId) => (access.canEdit ? plaid.fix(itemId) : undefined)}
      fixing={model.paused ? isPreparing(plaid.preparing, { kind: "fix", itemId: model.paused.itemId }) : false}
      onClose={onClose}
    />
  );
}

function SaveButton({ form }: { form: string }) {
  return (
    <Button type="submit" form={form} variant="primary" fullWidth>
      {W.save}
    </Button>
  );
}

/**
 * The delete dialog's "Household income drops to $4,429 a month": the server's preview of the plan with this person's
 * money at $0 (their share of the household's income is then nothing). Null while it loads, or with one person.
 */
function useDeleteBody(id: string | null, plan: RetirementPlan, visibility: AmountVisibility): string | null {
  // Masked: no preview is asked for, and the dialog says "$••••" at once.
  const masked = visibility === "hidden";
  const body = id && plan.people.length > 1 && !masked ? { people: [zeroedPerson(id)] } : null;
  const preview = useRetirementPreview(body, { immediate: true });
  if (masked) return id && plan.people.length > 1 ? HIDDEN_AMOUNTS.TEXT : null;
  const cents = preview.data?.projection?.spendDownMonthly.afterTaxCents;
  return body && cents !== undefined ? retirementMoney(cents) : null;
}
