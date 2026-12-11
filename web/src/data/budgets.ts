"use client";

import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { call, unwrap } from "@/api/client";
import type { AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { setupKeys, type BudgetMonth, type Category } from "./transactions";

export type { BudgetMonth };
export type BudgetLine = BudgetMonth["lines"][number];
type CategoryUpdate = components["schemas"]["UpdateCategoryRequest"];

/** Query keys mirror the shared repositories (PLAN §7): `['budgets', month]`, shared with the transaction writer's freshness map. */
export const budgetKeys = {
  all: ["budgets"] as const,
  month: setupKeys.budget,
  /** Under `['budgets', month]`, so whatever refetches the budgets refetches the graph. */
  days: (month: string, categoryId: string) => ["budgets", month, categoryId, "days"] as const,
};

/**
 * `GET /v1/budgets/{month}` (shared `BudgetsRepository.month`): every category's budget, carry-in, spent and left,
 * with the server's status, percent and the month's figures. Switching months keeps the last month on screen until
 * the new one arrives.
 */
export function useBudgets(month: string) {
  const api = useApi();
  return useQuery({
    queryKey: budgetKeys.month(month),
    queryFn: ({ signal }) => unwrap(api.GET("/v1/budgets/{month}", { params: { path: { month } }, signal })),
    placeholderData: keepPreviousData,
  });
}

/**
 * `GET /v1/budgets/{month}/{categoryId}/days` (shared `BudgetsRepository.categoryDays`): one category's running totals by
 * day, the last one its line's `spentCents`, and the month before's.
 */
export function useCategoryDays(month: string, categoryId: string) {
  const api = useApi();
  return useQuery({
    queryKey: budgetKeys.days(month, categoryId),
    queryFn: ({ signal }) => unwrap(api.GET("/v1/budgets/{month}/{categoryId}/days", { params: { path: { month, categoryId } }, signal })),
  });
}

/** What a month override does: a new amount for one month (null = No budget that month), or back to the category's own. */
export type MonthOverride = { month: string; categoryId: string } & ({ kind: "set"; cents: number | null } | { kind: "restore" });

/**
 * One category's budget for one month (`PUT` / `DELETE /v1/budgets/{month}/{categoryId}`), as the shared
 * `BudgetsRepository.setMonthOverride` / `clearMonthOverride`: the server answers with the whole month (new status,
 * percent, left and totals), which replaces the cached month; the other cached months (carry-in moves later months
 * of a rollover category) and Overview refetch. The field on screen moves at once and goes back if the server says no
 * (the caller shows `.message` from `mutateAsync`'s rejection, which still arrives after the panel closes).
 */
export function useMonthOverride() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<BudgetMonth, AppError, MonthOverride>({
    mutationFn: async (o) => {
      const path = { month: o.month, categoryId: o.categoryId };
      const r =
        o.kind === "set"
          ? await call(api.PUT("/v1/budgets/{month}/{categoryId}", { params: { path }, body: { amountCents: o.cents } }))
          : await call(api.DELETE("/v1/budgets/{month}/{categoryId}", { params: { path } }));
      if (!r.ok) throw r.error;
      return r.value;
    },
    onSuccess: (month, o) => {
      qc.setQueryData(budgetKeys.month(o.month), month);
      // A rollover category's carry-in, left and status move in every later month: refetch the other cached months.
      void qc.invalidateQueries({ queryKey: budgetKeys.all, predicate: (q) => q.queryKey[1] !== o.month });
      void qc.invalidateQueries({ queryKey: ["overview"] });
    },
  });
}

/** One Edit budgets row, parsed: the every-month amount (null = No budget) and rollover. */
export interface BudgetEdit {
  id: string;
  monthlyBudgetCents: number | null;
  rollover: boolean;
}

/** What to send for each row that changed (one `PATCH /v1/categories/{id}` per category), in screen order. */
export function budgetChanges(categories: readonly Category[], edits: readonly BudgetEdit[]): { id: string; body: CategoryUpdate }[] {
  const byId = new Map(categories.map((c) => [c.id, c]));
  return edits.flatMap((e) => {
    const c = byId.get(e.id);
    if (!c) return [];
    const body: CategoryUpdate = {};
    if (e.monthlyBudgetCents !== c.monthlyBudgetCents) {
      if (e.monthlyBudgetCents === null) body.clearBudget = true;
      else body.monthlyBudgetCents = e.monthlyBudgetCents;
    }
    if (e.rollover !== c.rollover) body.rollover = e.rollover;
    return Object.keys(body).length ? [{ id: e.id, body }] : [];
  });
}

/** [categories] with [edits] applied (the optimistic cache). */
export function withEdits(categories: readonly Category[], edits: readonly BudgetEdit[]): Category[] {
  const byId = new Map(edits.map((e) => [e.id, e]));
  return categories.map((c) => {
    const e = byId.get(c.id);
    return e ? { ...c, monthlyBudgetCents: e.monthlyBudgetCents, rollover: e.rollover } : c;
  });
}

/**
 * After a failed save: the categories the server saved keep the server's answer, every other one goes back to how it
 * was before ([before]), so nothing shows a value the server doesn't have.
 */
export function rollBackUnsaved(current: readonly Category[], before: readonly Category[], saved: ReadonlyMap<string, Category>): Category[] {
  const old = new Map(before.map((c) => [c.id, c]));
  return current.map((c) => saved.get(c.id) ?? old.get(c.id) ?? c);
}

/** One Save: the rows as typed, what to send, and (filled while sending) what the server saved. */
interface SaveRun {
  edits: readonly BudgetEdit[];
  changes: readonly { id: string; body: CategoryUpdate }[];
  saved: Map<string, Category>;
}

/**
 * Edit budgets' Save (shared `CategoriesRepository.setBudget` / `setRollover`, optimistic): every changed category's
 * every-month amount and rollover show at once; they're sent one after the other and the first failure stops the rest
 * and puts back the ones not saved (the caller shows `.message`). Budgets and Overview refetch afterwards (freshness
 * map). Resolves to how many categories changed.
 */
export function useSaveBudgets() {
  const api = useApi();
  const qc = useQueryClient();
  const mutation = useMutation<number, AppError, SaveRun, { before: Category[] | undefined }>({
    onMutate: async (run) => {
      await qc.cancelQueries({ queryKey: setupKeys.categories });
      const before = qc.getQueryData<Category[]>(setupKeys.categories);
      if (before) qc.setQueryData<Category[]>(setupKeys.categories, withEdits(before, run.edits));
      return { before };
    },
    mutationFn: async (run) => {
      for (const { id, body } of run.changes) {
        const r = await call(api.PATCH("/v1/categories/{id}", { params: { path: { id } }, body }));
        if (!r.ok) throw r.error;
        run.saved.set(id, r.value);
      }
      return run.changes.length;
    },
    onSuccess: (_n, run) => {
      if (run.saved.size) qc.setQueryData<Category[]>(setupKeys.categories, (current) => current?.map((c) => run.saved.get(c.id) ?? c));
    },
    onError: (_e, run, context) => {
      const before = context?.before;
      if (before) qc.setQueryData<Category[]>(setupKeys.categories, (current) => (current ? rollBackUnsaved(current, before, run.saved) : current));
    },
    onSettled: (_n, _e, run) => {
      if (!run.changes.length) return;
      for (const key of [setupKeys.categories, budgetKeys.all, ["overview"]]) void qc.invalidateQueries({ queryKey: key });
    },
  });
  const save = (edits: readonly BudgetEdit[]) => {
    const categories = qc.getQueryData<Category[]>(setupKeys.categories) ?? [];
    return mutation.mutateAsync({ edits, changes: budgetChanges(categories, edits), saved: new Map() });
  };
  return { save, isPending: mutation.isPending };
}
