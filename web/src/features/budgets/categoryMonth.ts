import { EMPTY_FILTER, type TxnFilter } from "@/data/txnFilter";

/** Where the category page was opened from: Budgets (the default) or Overview's Top categories (`from=overview`). */
export type CategoryMonthFrom = "budgets" | "overview";

/** One category's purchases in [month], with [tx] open; [from] decides where its back link goes. */
export function categoryMonthHref(month: string, categoryId: string, tx?: string, from: CategoryMonthFrom = "budgets"): string {
  return `/budgets/category/?${new URLSearchParams({ month, category: categoryId, ...(from === "overview" ? { from } : {}), ...(tx ? { tx } : {}) })}`;
}

/** `CategoryMonthDisplay.filter`: the purchases the category's budget line counts, so the rows add up to it. */
export const categoryFilter = (month: string, categoryId: string): TxnFilter => ({ ...EMPTY_FILTER, month, category: [categoryId], spending: true });
