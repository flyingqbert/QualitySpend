import { EMPTY_FILTER, type TxnFilter } from "@/data/txnFilter";

/** One category's purchases in [month], with [tx] open. */
export function categoryMonthHref(month: string, categoryId: string, tx?: string): string {
  return `/budgets/category/?${new URLSearchParams({ month, category: categoryId, ...(tx ? { tx } : {}) })}`;
}

/** `CategoryMonthDisplay.filter`: the purchases the category's budget line counts, so the rows add up to it. */
export const categoryFilter = (month: string, categoryId: string): TxnFilter => ({ ...EMPTY_FILTER, month, category: [categoryId], spending: true });
