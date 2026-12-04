"use client";

import type { AppError } from "@/api/errors";
import type { CategoryInput } from "@/data/categories";
import type { Category } from "@/data/transactions";
import { moneyPlain, nameClash, parseBudgetInput } from "@/display";
import { Button, LabeledSwitch, MoneyField, OptionGroup, OptionRow, TextField } from "@/ui";
import { CATEGORIES } from "./strings";
import styles from "./ManageCategoriesScreen.module.css";

/** The New / Edit category form (Android `CategoryForm`): name, a monthly budget or "No budget (track only)", rollover. */
export interface CategoryFormState {
  name: string;
  budgetText: string;
  noBudget: boolean;
  rollover: boolean;
  nameError: string | null;
  budgetError: string | null;
  /** The active category a duplicate name matches, offered as "Use Groceries" (New category only). */
  existing: { id: string; name: string } | null;
}

export const EMPTY_FORM: CategoryFormState = { name: "", budgetText: "", noBudget: false, rollover: false, nameError: null, budgetError: null, existing: null };

/** `CategoryForm.from(category)`. */
export function formFrom(c: Category): CategoryFormState {
  return { ...EMPTY_FORM, name: c.name, budgetText: c.monthlyBudgetCents === null ? "" : moneyPlain(c.monthlyBudgetCents), noBudget: c.monthlyBudgetCents === null, rollover: c.rollover };
}

/** "No budget" is chosen whenever it's picked or the amount is blank (a blank amount means track only). */
export const trackOnly = (f: CategoryFormState): boolean => f.noBudget || f.budgetText.trim() === "";

/** `CategoryForm.validate()`: the form with its field errors, and the input when it can be saved. */
export function validateForm(f: CategoryFormState): { form: CategoryFormState; input: CategoryInput | null } {
  const nameError = f.name.trim() === "" ? CATEGORIES.errorName : null;
  const parsed = f.noBudget ? ({ kind: "none" } as const) : parseBudgetInput(f.budgetText);
  const budgetError = parsed.kind === "invalid" ? CATEGORIES.errorAmount : null;
  const form = { ...f, nameError, budgetError };
  if (nameError || budgetError) return { form, input: null };
  const monthlyBudgetCents = parsed.kind === "amount" ? parsed.cents : null;
  return { form, input: { name: f.name.trim(), monthlyBudgetCents, rollover: f.rollover && monthlyBudgetCents !== null } };
}

/**
 * `afterSaveError`: a name problem (a name already used, or one the server refuses) goes under Name, and a duplicate
 * also points at the active category it matches; a budget the server refuses goes under the amount. Anything else
 * returns null (the caller says `.message` in a toast).
 */
export function afterSaveError(f: CategoryFormState, error: AppError, all: readonly Category[]): CategoryFormState | null {
  if (error.kind === "duplicate_name") {
    const clash = nameClash(all.filter((c) => !c.archived), f.name);
    return { ...f, nameError: error.message, existing: clash ? { id: clash.id, name: clash.name } : null };
  }
  if (error.kind === "validation" && error.field === "name") return { ...f, nameError: error.message, existing: null };
  if (error.kind === "validation" && error.field === "monthlyBudgetCents") return { ...f, budgetError: error.message };
  return null;
}

/**
 * The form's fields. The budget choice is a radio group (amount vs track only) with the amount under it; typing an
 * amount picks "Monthly budget", picking "No budget" clears it. Rollover only applies with a budget, so it's hidden
 * for track-only categories. Enter in a field submits the surrounding form.
 */
export function CategoryFormFields({
  form,
  onChange,
  onUseExisting,
  autoFocusName = false,
}: {
  form: CategoryFormState;
  onChange: (f: CategoryFormState) => void;
  onUseExisting?: (existing: { id: string; name: string }) => void;
  autoFocusName?: boolean;
}) {
  const track = trackOnly(form);
  return (
    <div className={styles.form}>
      <div className={styles.nameBlock}>
        <TextField
          label={CATEGORIES.name}
          placeholder={CATEGORIES.namePlaceholder}
          value={form.name}
          onValueChange={(name) => onChange({ ...form, name, nameError: null, existing: null })}
          error={form.nameError ?? undefined}
          maxLength={60}
          autoComplete="off"
          autoFocus={autoFocusName}
        />
        {form.existing && form.nameError && onUseExisting ? (
          <div>
            <Button variant="text" className={styles.pullLeft} onClick={() => onUseExisting(form.existing!)}>
              {CATEGORIES.pickExisting(form.existing.name)}
            </Button>
          </div>
        ) : null}
      </div>
      <div className={styles.budgetBlock}>
        <span className={styles.fieldLabel} aria-hidden="true">
          {CATEGORIES.budgetHeading}
        </span>
        <OptionGroup label={CATEGORIES.budgetHeading}>
          <OptionRow title={CATEGORIES.budgetAmount} subtitle={CATEGORIES.budgetAmountHint} selected={!track} onSelect={() => onChange({ ...form, noBudget: false })} />
          <OptionRow
            title={CATEGORIES.noBudget}
            subtitle={CATEGORIES.noBudgetHint}
            selected={track}
            onSelect={() => onChange({ ...form, noBudget: true, budgetText: "", budgetError: null })}
          />
        </OptionGroup>
        <MoneyField
          label={CATEGORIES.budgetAmountField}
          hideLabel
          value={form.budgetText}
          placeholder={CATEGORIES.budgetPlaceholder}
          onValueChange={(budgetText) => onChange({ ...form, budgetText, noBudget: false, budgetError: null })}
          error={form.budgetError ?? undefined}
        />
      </div>
      {!track ? (
        <LabeledSwitch label={CATEGORIES.rollover} description={CATEGORIES.rolloverHint} checked={form.rollover} onCheckedChange={(rollover) => onChange({ ...form, rollover })} />
      ) : null}
    </div>
  );
}
