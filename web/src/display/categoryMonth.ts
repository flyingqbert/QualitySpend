import { daysLeftText, monthTitle } from "./dates";
import { formatMoney } from "./money";
import { budgetLineDisplay, type BudgetLineLike } from "./overview";

/**
 * Port of `:shared` `CategoryMonthDisplay` (display/CategoryMonthDisplay.kt): one category's purchases in one month, the
 * page a Budgets row opens. Every figure is the server's; only a split purchase's part is added up here, as `:shared`
 * does. Tested against test/golden/category-month.json.
 */

/** The wire `BudgetMonthDto` fields the page reads. */
export interface CategoryMonthLike {
  month: string;
  daysLeft: number | null;
  lines: readonly (BudgetLineLike & { categoryId: string; carryInCents: number })[];
}

/** `CategoryMonthSummary`: the top of the page. */
export interface CategoryMonthSummary {
  /** "Spent in November 2026". */
  heading: string;
  /** "2 days left"; null for another month. */
  daysLeft: string | null;
  /** "$389.40". */
  spent: string;
  /** "of $350", or "Track only · no budget". */
  caption: string;
  /** False = track only: no bar, percent or status. */
  hasBudget: boolean;
  over: boolean;
  /** Uncapped, e.g. 111 (the server's). */
  percent: number;
  /** "111% of budget". */
  percentText: string;
  /** "Over by $39.40" / "$157.82 left". */
  status: string;
  /** "Includes $50.00 carried over" / "Includes -$20.00 from last month's overspend"; null without rollover money. */
  carryIn: string | null;
  /** The bar's accessible name and value: "Dining out budget", "Over by $39.40, 111% of budget". */
  barLabel: string;
  barState: string;
}

export const CATEGORY_TRACK_ONLY = "Track only · no budget";

/** [name] is only for a category the month has no line for (archived, nothing spent): it reads as $0.00 spent. */
export function categoryMonthSummary(budget: CategoryMonthLike, categoryId: string, name: string): CategoryMonthSummary {
  const line = budget.lines.find((l) => l.categoryId === categoryId);
  const d = budgetLineDisplay(line ?? { categoryId, categoryName: name, budgetCents: null, spentCents: 0, remainingCents: null, status: "no_budget", percent: null });
  const percent = d.percent ?? 0;
  const percentText = `${percent}% of budget`;
  const carry = line?.carryInCents ?? 0;
  return {
    heading: `Spent in ${monthTitle(budget.month)}`,
    daysLeft: budget.daysLeft === null ? null : daysLeftText(budget.daysLeft),
    spent: d.spentText,
    caption: d.ofText ?? CATEGORY_TRACK_ONLY,
    hasBudget: d.ofText !== null,
    over: d.over,
    percent,
    percentText,
    status: d.statusText,
    carryIn: carry === 0 || d.ofText === null ? null : `Includes ${formatMoney(carry)} ${carry < 0 ? "from last month's overspend" : "carried over"}`,
    barLabel: `${d.name} budget`,
    barState: d.over ? `${d.statusText}, ${percentText}` : `${percentText} used, ${d.statusText}`,
  };
}

/** The wire transaction fields a split's part reads. */
export interface SplittableLike {
  amountCents: number;
  splits: readonly { categoryId: string; amountCents: number }[];
}

/** `Transaction.amountIn`: what it adds to [categoryId]'s spending: all of it, or for a split the lines filed there. */
export function amountIn(t: SplittableLike, categoryId: string): number {
  return t.splits.length ? t.splits.filter((s) => s.categoryId === categoryId).reduce((sum, s) => sum + s.amountCents, 0) : t.amountCents;
}

/**
 * `toCategoryRowModel`'s part of a split purchase in one category's list: its amount there ("$38.20") and what it's part
 * of ("Part of $64.19 · rest in Kids & school"). Null when the whole purchase is in the category (the usual row).
 */
export function categoryRowPart(t: SplittableLike, categoryId: string, categoryName: (id: string) => string): { amount: string; partOf: string } | null {
  const rest = [...new Set(t.splits.map((s) => s.categoryId))].filter((id) => id !== categoryId);
  if (rest.length === 0) return null;
  return {
    amount: formatMoney(amountIn(t, categoryId)),
    partOf: `Part of ${formatMoney(t.amountCents)} · rest in ${rest.map(categoryName).join(", ")}`,
  };
}

/** "No purchases yet" while more can come in, "No purchases" for a month that's over. */
export const categoryEmptyTitle = (month: string, today: string): string => (month < today.slice(0, 7) ? "No purchases" : "No purchases yet");

/** "Nothing in Dining out for November 2026." */
export const categoryEmptyBody = (name: string, month: string): string => `Nothing in ${name} for ${monthTitle(month)}.`;
