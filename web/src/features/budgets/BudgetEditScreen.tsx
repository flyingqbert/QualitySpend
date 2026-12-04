"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { useSaveBudgets, type BudgetEdit } from "@/data/budgets";
import { useCategories, type Category } from "@/data/transactions";
import { moneyPlain, monthTitle, parseBudgetInput, typedBudgetTotals } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { Button, ButtonLink, ErrorState, MoneyField, SkeletonList, Switch, useToast } from "@/ui";
import { localToday } from "../transactions/TransactionsScreen";
import { BUDGET_EDIT } from "./strings";
import styles from "./BudgetEditScreen.module.css";

const MONTH = /^\d{4}-\d{2}$/;

/** One row as typed (Android's `BudgetEditRow`). */
export interface BudgetEditRow {
  id: string;
  name: string;
  amountText: string;
  rollover: boolean;
  error: boolean;
}

/** Android's `budgetEditRows`: active categories in display order, amounts as typed text ("900.00", "" = no budget). */
export function budgetEditRows(categories: readonly Category[]): BudgetEditRow[] {
  return categories
    .filter((c) => !c.archived)
    .sort((a, b) => a.position - b.position)
    .map((c) => ({ id: c.id, name: c.name, amountText: c.monthlyBudgetCents === null ? "" : moneyPlain(c.monthlyBudgetCents), rollover: c.rollover, error: false }));
}

/**
 * Checks every row like Android's Save: blank = No budget, anything else must be an amount of $0 or more. Returns the
 * rows with `error` marked, and the parsed edits when all are fine.
 */
export function checkBudgetRows(rows: readonly BudgetEditRow[]): { rows: BudgetEditRow[]; edits: BudgetEdit[] | null } {
  const parsed = rows.map((r) => ({ r, input: parseBudgetInput(r.amountText) }));
  const checked = parsed.map(({ r, input }) => ({ ...r, error: input.kind === "invalid" }));
  if (checked.some((r) => r.error)) return { rows: checked, edits: null };
  const edits = parsed.map(({ r, input }) => ({
    id: r.id,
    monthlyBudgetCents: input.kind === "amount" ? input.cents : null,
    // No budget: nothing to roll over (the switch is off and disabled), but what was set is kept.
    rollover: r.rollover,
  }));
  return { rows: checked, edits };
}

/**
 * Edit budgets (`/budgets/edit/?month=`, wireframe 5's own page as on Android `m-budget-edit`): every category's
 * monthly amount and rollover on one page, the typed total underneath, saved together. Amounts edit inline (Enter
 * saves the page); the first one is focused and selected, ready to type over.
 */
export function BudgetEditScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const today = localToday();
  const monthParam = params.get("month");
  const month = monthParam && MONTH.test(monthParam) ? monthParam : today.slice(0, 7);
  const back = month === today.slice(0, 7) ? "/budgets/" : `/budgets/?month=${month}`;

  const categories = useCategories();
  const { save, isPending } = useSaveBudgets();
  const toast = useToast();
  const [rows, setRows] = useState<BudgetEditRow[] | null>(null);
  // Fresh values once, unless the person already started typing (Android keeps what's typed).
  useEffect(() => {
    if (rows === null && categories.data) setRows(budgetEditRows(categories.data));
  }, [rows, categories.data]);

  const form = useRef<HTMLFormElement>(null);
  const totals = useMemo(() => typedBudgetTotals(rows ?? []), [rows]);

  const edit = (id: string, change: Partial<BudgetEditRow>) => setRows((rs) => rs?.map((r) => (r.id === id ? { ...r, ...change } : r)) ?? rs);

  const submit = async () => {
    if (!rows || isPending) return;
    const checked = checkBudgetRows(rows);
    if (!checked.edits) {
      setRows(checked.rows);
      toast.show({ message: BUDGET_EDIT.invalid });
      const first = checked.rows.find((r) => r.error);
      if (first) form.current?.querySelector<HTMLInputElement>(`[data-row="${first.id}"]`)?.focus();
      return;
    }
    try {
      await save(checked.edits);
      toast.show({ message: BUDGET_EDIT.saved });
      router.push(back);
    } catch (e) {
      toast.show({ message: (e as { message: string }).message });
    }
  };

  const body = (() => {
    if (!rows) {
      return categories.error ? (
        <ErrorState message={categories.error.readMessage} onRetry={() => void categories.refetch()} retrying={categories.isFetching} />
      ) : (
        <SkeletonList rows={7} label={BUDGET_EDIT.loading} />
      );
    }
    return (
      <div className={styles.card}>
        <table className={styles.table}>
          <caption className="visually-hidden">{BUDGET_EDIT.title}</caption>
          <thead>
            <tr>
              <th scope="col">{BUDGET_EDIT.colCategory}</th>
              <th scope="col" className={styles.end}>
                {BUDGET_EDIT.colBudget}
              </th>
              <th scope="col" className={styles.end}>
                {BUDGET_EDIT.colRollover}
              </th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r, i) => {
              const hasBudget = r.amountText.trim() !== "";
              return (
                <tr key={r.id}>
                  <th scope="row" className={styles.name}>
                    {r.name}
                  </th>
                  <td className={styles.amountCell}>
                    <MoneyField
                      label={BUDGET_EDIT.amountFor(r.name)}
                      hideLabel
                      value={r.amountText}
                      onValueChange={(v) => edit(r.id, { amountText: v, error: false })}
                      placeholder={BUDGET_EDIT.noBudget}
                      error={r.error ? BUDGET_EDIT.amountError : undefined}
                      data-row={r.id}
                      autoFocus={i === 0}
                      onFocus={i === 0 ? (e) => e.currentTarget.select() : undefined}
                      className={styles.field}
                    />
                  </td>
                  <td className={styles.switchCell}>
                    <span className={styles.switchWrap}>
                      <Switch
                        checked={r.rollover && hasBudget}
                        disabled={!hasBudget}
                        onCheckedChange={(on) => edit(r.id, { rollover: on })}
                        aria-label={hasBudget ? BUDGET_EDIT.rolloverFor(r.name) : `${BUDGET_EDIT.rolloverFor(r.name)}. ${BUDGET_EDIT.rolloverUnavailable}`}
                      />
                    </span>
                  </td>
                </tr>
              );
            })}
          </tbody>
          <tfoot>
            <tr>
              <th scope="row" className={styles.name}>
                {BUDGET_EDIT.total}
              </th>
              <td className={`${styles.end} ${styles.total} num`}>
                {totals.totalText}
              </td>
              <td className={`${styles.end} ${styles.caption} num`}>
                <span aria-hidden="true">{BUDGET_EDIT.rolloverCount(totals.rolloverCount, totals.budgetedCount)}</span>
                <span className="visually-hidden">{BUDGET_EDIT.rolloverCountA11y(totals.rolloverCount, totals.budgetedCount)}</span>
              </td>
            </tr>
          </tfoot>
        </table>
      </div>
    );
  })();

  return (
    <>
      <PageHeader title={BUDGET_EDIT.title} />
      <form
        ref={form}
        className={styles.page}
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void submit();
        }}
      >
        <p className={styles.intro}>{BUDGET_EDIT.intro(monthTitle(month))}</p>
        {body}
        <div className={styles.actions}>
          <ButtonLink href={back}>{BUDGET_EDIT.cancel}</ButtonLink>
          <Button type="submit" variant="primary" disabled={!rows} loading={isPending} loadingText={BUDGET_EDIT.saving} className={styles.save}>
            {BUDGET_EDIT.save}
          </Button>
        </div>
      </form>
    </>
  );
}
