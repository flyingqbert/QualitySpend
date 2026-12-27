"use client";

import { storedKeySet, useStoredKeySet } from "@/data/storedKeySet";

/**
 * Budgets › Spending's "Only categories with budgets" switch, per browser in localStorage under
 * `spending_bar_budgeted_only` (a JSON array holding "on" when it's on). Nothing stored, or anything else, is off:
 * the bar shows every category, as before. Off before hydration too.
 */
export const SPENDING_BAR_BUDGETED_ONLY_KEY = "spending_bar_budgeted_only";

const store = storedKeySet(SPENDING_BAR_BUDGETED_ONLY_KEY);

export const setBudgetedOnly = (on: boolean): void => store.write(on ? ["on"] : []);

export function useBudgetedOnly(): boolean {
  return useStoredKeySet(store).has("on");
}
