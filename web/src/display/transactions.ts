import { dateRange, dayHeader, monthTitle } from "./dates";
import { formatMoney } from "./money";

/**
 * Ports of the `:shared` transaction rules and words the Transactions list and detail show (model/Models.kt,
 * display/Formatters.kt, DateFilter.kt, GoalDisplay.kt, BudgetDisplay.kt). Tested word for word against
 * test/golden/transactions.json. Nothing here decides a number: amounts come from the server.
 */

/** The wire transaction fields these rules read (`TransactionDto`). */
export interface TxnLike {
  id: string;
  date: string;
  merchant: string;
  amountCents: number;
  categoryId: string | null;
  categorySource: string;
  excluded: boolean;
  splits: readonly unknown[];
}

/** `Category.UNCATEGORIZED_ID` / `_NAME`: the filter value and picker row for "no category". */
export const UNCATEGORIZED_ID = "uncategorized";
export const UNCATEGORIZED_NAME = "Uncategorized";

/** `Transaction.isSplit`. */
export const isSplit = (t: TxnLike): boolean => t.splits.length > 0;

/** `Transaction.isUncategorized`: no category, not split, not a card payment/transfer/income. */
export const isUncategorized = (t: TxnLike): boolean => t.categoryId === null && !isSplit(t) && !t.excluded;

/** `Transaction.suggestedCategoryId`: the bank's or a rule's pick (the one-tap confirm); null once picked by hand. */
export function suggestedCategoryId(t: TxnLike): string | null {
  return t.categorySource === "plaid" || t.categorySource === "rule" ? t.categoryId : null;
}

/** `Transaction.canPayFromSavings`: spending (not income, a refund, a payment or a transfer). */
export const canPayFromSavings = (t: TxnLike): boolean => t.amountCents > 0 && !t.excluded;

/** `Transaction.filedByMerchantRule`: an "Always categorize [merchant]" rule files it (never a hand-picked one). */
export function filedByMerchantRule(t: TxnLike, merchant: string): boolean {
  return t.categorySource !== "manual" && t.merchant.trim().toLowerCase() === merchant.trim().toLowerCase();
}

export interface DayGroup<T> {
  date: string;
  header: string;
  items: T[];
}

/** `groupByDay`: newest day first, each with its header ("Today · Sat, Nov 28"); rows keep their order. */
export function groupByDay<T extends { date: string }>(rows: readonly T[], today: string): DayGroup<T>[] {
  const byDate = new Map<string, T[]>();
  for (const r of rows) {
    const list = byDate.get(r.date);
    if (list) list.push(r);
    else byDate.set(r.date, [r]);
  }
  return [...byDate.entries()]
    .sort(([a], [b]) => (a < b ? 1 : a > b ? -1 : 0))
    .map(([date, items]) => ({ date, header: dayHeader(date, today), items }));
}

/** `Account.displayName`: "BCU Visa Signature ••4417"; the name alone without a mask. */
export function accountDisplayName(a: { name: string; mask?: string | null }): string {
  return a.mask ? `${a.name} ••${a.mask}` : a.name;
}

/** The wire `PaidFromGoalDto`. */
export interface PaidFromLike {
  goalName: string;
  amountCents: number;
}

/** `PaidFromGoal.text`: "Paid from Couch". */
export const paidFromText = (p: PaidFromLike): string => `Paid from ${p.goalName}`;
/** `PaidFromGoal.amountText`: "$212.63". */
export const paidFromAmountText = (p: PaidFromLike): string => formatMoney(p.amountCents);
/** `PaidFromGoal.accessibilityText`. */
export const paidFromAccessibilityText = (p: PaidFromLike): string =>
  `Paid from ${p.goalName}, ${formatMoney(p.amountCents)} from savings, left out of budgets`;

/** `BudgetLine.overBudgetNote`: "Dining out is over by $39.40 this month", or null when it isn't over. */
export function overBudgetNote(line: { categoryName: string; remainingCents: number | null }): string | null {
  const r = line.remainingCents;
  return r !== null && r < 0 ? `${line.categoryName} is over by ${formatMoney(-r)} this month` : null;
}

/** The Transactions "Date" filter (`DateFilter`): one month, one year, or an inclusive range. */
export type DateFilter = { kind: "month"; month: string } | { kind: "year"; year: number } | { kind: "range"; from: string; to: string };

/** `DateFilter.range`: a range in either order. */
export function dateFilterRange(a: string, b: string): DateFilter {
  return a <= b ? { kind: "range", from: a, to: b } : { kind: "range", from: b, to: a };
}

/** `DateFilter.label`: "November 2026", "2026", "Nov 3 – Nov 18, 2026". */
export function dateFilterLabel(f: DateFilter): string {
  switch (f.kind) {
    case "month":
      return monthTitle(f.month);
    case "year":
      return String(f.year);
    case "range":
      return dateRange(f.from, f.to);
  }
}

/** `DateFilter.recentMonths`: this month first, [count] months back ("2026-11", "2026-10", …). */
export function recentMonths(today: string, count = 24): string[] {
  let year = Number(today.slice(0, 4));
  let month = Number(today.slice(5, 7));
  const out: string[] = [];
  for (let i = 0; i < count; i++) {
    out.push(`${year}-${String(month).padStart(2, "0")}`);
    month -= 1;
    if (month === 0) {
      month = 12;
      year -= 1;
    }
  }
  return out;
}

/** `DateFilter.recentYears`: this year first. */
export function recentYears(today: string, count = 5): number[] {
  const year = Number(today.slice(0, 4));
  return Array.from({ length: count }, (_, i) => year - i);
}
