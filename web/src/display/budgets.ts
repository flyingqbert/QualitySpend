import { count } from "./dates";
import { formatMoney, formatMoneyShort, parseMoney } from "./money";
import type { BudgetSummaryDisplay } from "./overview";

/**
 * Ports of the `:shared` words and shares the Budgets › Spending side shows (display/BudgetDisplay.kt). The month's
 * numbers (status, percent, left, spent in budgeted, days left) are the server's; what's worked out here is what
 * `:shared` works out on the device too (CONTRACT.md › Derived values): the spending bar's order and shares, the bar's
 * whole, and Edit budgets' total while typing. Tested against test/golden/budgets.json.
 */

/** The wire `BudgetLineDto` fields the bar and its rows read. */
export interface SpendLineLike {
  categoryId: string;
  categoryName: string;
  spentCents: number;
  colorSlot: number | null;
}

/** `BudgetMonth.linesBySpent`: most spent first (the bar's order, and the rows under it); ties by name, case-blind. */
export function linesBySpent<T extends SpendLineLike>(lines: readonly T[]): T[] {
  const name = (l: T) => l.categoryName.toLowerCase();
  return [...lines].sort((a, b) => b.spentCents - a.spentCents || (name(a) < name(b) ? -1 : name(a) > name(b) ? 1 : 0));
}

/** The gray piece's key: every category without a color, together. */
export const SPEND_OTHER = "other";

/**
 * `SpendSegment`: one piece of the spending bar. [key] is the category id, or [SPEND_OTHER]. [share] is of everything
 * spent in categories this month (0..1). [text]: "Groceries · $742.18 · 34% of spending", the piece's name everywhere.
 */
export interface SpendSegment {
  key: string;
  colorSlot: number | null;
  spentCents: number;
  share: number;
  text: string;
  /** The table alternative's cells: "Groceries" / "Other", "$742.18", "34%" (or "<1%"), and "3 categories" for Other. */
  name: string;
  amountText: string;
  percentText: string;
  countText: string | null;
}

/** `BudgetMonth.spendingSegments`: a piece per colored category that spent money, biggest first, then one gray "Other". */
export function spendingSegments(lines: readonly SpendLineLike[]): SpendSegment[] {
  const spending = linesBySpent(lines).filter((l) => l.spentCents > 0);
  const total = spending.reduce((s, l) => s + l.spentCents, 0);
  if (total <= 0) return [];
  const pct = (cents: number) => {
    const p = (cents * 100) / total;
    return p < 0.5 ? "<1%" : `${Math.round(p)}%`;
  };
  const colored = spending.filter((l) => l.colorSlot !== null);
  const rest = spending.filter((l) => l.colorSlot === null);
  const piece = (key: string, colorSlot: number | null, name: string, cents: number, countText: string | null): SpendSegment => ({
    key,
    colorSlot,
    spentCents: cents,
    share: cents / total,
    text: `${name} · ${formatMoney(cents)} · ${pct(cents)} of spending${countText ? ` · ${countText}` : ""}`,
    name,
    amountText: formatMoney(cents),
    percentText: pct(cents),
    countText,
  });
  const pieces = colored.map((l) => piece(l.categoryId, l.colorSlot, l.categoryName, l.spentCents, null));
  if (rest.length === 0) return pieces;
  const other = rest.reduce((s, l) => s + l.spentCents, 0);
  return [...pieces, piece(SPEND_OTHER, null, "Other", other, count(rest.length, "category", "categories"))];
}

/** Which bar piece a row belongs to: its category, or the gray "Other". */
export const segmentKey = (l: { categoryId: string; colorSlot: number | null }): string => (l.colorSlot !== null ? l.categoryId : SPEND_OTHER);

/** `BudgetMonth.categoriesSpentText`: the bar's whole, "$2,184.37" (whole dollars drop ".00"). */
export function categoriesSpentText(lines: readonly { spentCents: number }[]): string {
  return formatMoneyShort(lines.filter((l) => l.spentCents > 0).reduce((s, l) => s + l.spentCents, 0));
}

/** `BudgetMonthSummary.line`: "$2,184.37 of $2,800 · 78% · 2 days left" (no days for another month). */
export function budgetSummaryLine(s: Pick<BudgetSummaryDisplay, "spentText" | "ofText" | "daysLeftText">): string {
  return `${s.spentText} ${s.ofText}${s.daysLeftText ? ` · ${s.daysLeftText}` : ""}`;
}

/** `uncategorizedCaption`: "Not in any budget · 1 transaction". */
export function uncategorizedCaption(n: number): string {
  return `Not in any budget · ${count(n, "transaction")}`;
}

/** `BudgetInput.parse`: blank = no budget (track only), else an amount of $0 or more; anything else is invalid. */
export type BudgetInput = { kind: "amount"; cents: number } | { kind: "none" } | { kind: "invalid" };

export function parseBudgetInput(text: string): BudgetInput {
  if (text.trim() === "") return { kind: "none" };
  const cents = parseMoney(text);
  return cents === null || cents < 0 ? { kind: "invalid" } : { kind: "amount", cents };
}

/** One Edit budgets row as typed. */
export interface TypedBudget {
  amountText: string;
  rollover: boolean;
}

/** `TypedBudgetTotals`: Edit budgets' footer while typing ("$2,800.00", and "3 of 7" rolling over). */
export interface TypedBudgetTotals {
  totalCents: number;
  totalText: string;
  budgetedCount: number;
  rolloverCount: number;
}

/** `typedBudgetTotals`: blank, invalid and negative amounts count as no budget. */
export function typedBudgetTotals(rows: readonly TypedBudget[]): TypedBudgetTotals {
  const budgeted = rows.flatMap((r) => {
    const input = parseBudgetInput(r.amountText);
    return input.kind === "amount" ? [{ cents: input.cents, rollover: r.rollover }] : [];
  });
  const totalCents = budgeted.reduce((s, b) => s + b.cents, 0);
  return { totalCents, totalText: formatMoney(totalCents), budgetedCount: budgeted.length, rolloverCount: budgeted.filter((b) => b.rollover).length };
}

/**
 * The month override's words (wireframe 5): "November budget", "Changes November only", "Restore $350" (the
 * category's every-month amount) or "Restore no budget". Web only: Android edits every-month amounts only.
 */
/** The category panel's status line: "Over by $39.40 · 111% of budget", "$157.82 left · 82% of budget", "No budget". */
export function budgetStatusLine(d: { statusText: string; percent: number | null }): string {
  return d.percent === null ? d.statusText : `${d.statusText} · ${d.percent}% of budget`;
}

export function monthBudgetLabel(monthName: string): string {
  return `${monthName} budget`;
}

export function monthOnlyNote(monthName: string): string {
  return `Changes ${monthName} only`;
}

export function restoreBudgetLabel(defaultCents: number | null): string {
  return defaultCents === null ? "Restore no budget" : `Restore ${formatMoneyShort(defaultCents)}`;
}

