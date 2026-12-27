import { count, monthTitle } from "./dates";
import { formatMoney, formatMoneyShort, parseMoney } from "./money";
import { barFill, budgetSummary, type BudgetMonthLike } from "./overview";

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
  budgetCents: number | null;
}

/** `BudgetLine.countsAsBudgeted`: a budget above $0, the Total budget card's rule and the budgeted-only bar's. */
export const countsAsBudgeted = (l: { budgetCents: number | null }): boolean => l.budgetCents !== null && l.budgetCents > 0;

/** `SpendingBarText`: the spending bar's "Only categories with budgets" switch copy (same words on every client). */
export const SPENDING_BAR_TEXT = {
  /** The switch's label, under the bar. Off (default) = every category. */
  onlyBudgeted: "Only categories with budgets",
  /** The headline's caption when the switch is on, in place of "spent in November 2026". */
  spentInBudgeted: "spent in budgeted categories",
  /** In place of the bar when the switch is on and no budgeted category has spent anything this month. */
  budgetedEmpty: "Nothing spent in categories with budgets yet",
} as const;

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
}

/**
 * `BudgetMonth.spendingSegments`: a piece per colored category that spent money, biggest first, then one gray "Other".
 * [budgetedOnly] (the "Only categories with budgets" switch) keeps only [countsAsBudgeted] lines; shares and percents
 * are then of that spending ("34% of budgeted spending").
 */
export function spendingSegments(lines: readonly SpendLineLike[], budgetedOnly = false): SpendSegment[] {
  const spending = linesBySpent(lines).filter((l) => l.spentCents > 0 && (!budgetedOnly || countsAsBudgeted(l)));
  const of = budgetedOnly ? "of budgeted spending" : "of spending";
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
    text: `${name} · ${formatMoney(cents)} · ${pct(cents)} ${of}${countText ? ` · ${countText}` : ""}`,
  });
  const pieces = colored.map((l) => piece(l.categoryId, l.colorSlot, l.categoryName, l.spentCents, null));
  if (rest.length === 0) return pieces;
  const other = rest.reduce((s, l) => s + l.spentCents, 0);
  return [...pieces, piece(SPEND_OTHER, null, "Other", other, count(rest.length, "category", "categories"))];
}

/** Which bar piece a row belongs to: its category, or the gray "Other". */
export const segmentKey = (l: { categoryId: string; colorSlot: number | null }): string => (l.colorSlot !== null ? l.categoryId : SPEND_OTHER);

/** `BudgetMonth.categoriesSpentText`: the bar's whole, "$2,184.37" (whole dollars drop ".00"); [budgetedOnly] as above. */
export function categoriesSpentText(lines: readonly { spentCents: number; budgetCents: number | null }[], budgetedOnly = false): string {
  return formatMoneyShort(lines.filter((l) => l.spentCents > 0 && (!budgetedOnly || countsAsBudgeted(l))).reduce((s, l) => s + l.spentCents, 0));
}

/** The wire `BudgetLineDto` fields the Total budget card's caption counts. */
export interface CaptionLineLike {
  categoryName: string;
  budgetCents: number | null;
  spentCents: number;
}

/** `TOTAL_BUDGET_UNCOUNTED`: added when a category without a budget has spending. */
export const TOTAL_BUDGET_UNCOUNTED = ". Spending in categories without a budget isn't counted.";

/**
 * `totalBudgetCaption`: N = lines budgeted above $0. N ≥ 2 → "Sum of all N category budgets", N = 1 → "Only <name> has
 * a budget" (the name as stored), plus [TOTAL_BUDGET_UNCOUNTED] when a no-budget line has spending. Null when N = 0.
 * A count of lines, not money math.
 */
export function totalBudgetCaption(lines: readonly CaptionLineLike[]): string | null {
  const budgeted = lines.filter((l) => l.budgetCents !== null && l.budgetCents > 0);
  if (budgeted.length === 0) return null;
  const head = budgeted.length === 1 ? "Only " + budgeted[0]!.categoryName + " has a budget" : "Sum of all " + budgeted.length + " category budgets";
  return lines.some((l) => l.budgetCents === null && l.spentCents > 0) ? head + TOTAL_BUDGET_UNCOUNTED : head;
}

/**
 * `TotalBudgetModel` (design/total-budget/plan.md §3a, §7): Budgets › Spending's Total budget card. Every amount is
 * [budgetSummary]'s, from the server's figures; `:shared`'s Float `progress` is [fill] here (the server's percent
 * capped to 0–100, what BudgetProgressBar draws), so the web never divides cents.
 */
export interface TotalBudgetDisplay {
  /** "$2,184.37" spent in budgeted categories ($0 budgets included). */
  spentText: string;
  /** "of $2,800 · 78%". */
  ofText: string;
  /** "$615.63 left" or "Over by $12.00". */
  leftText: string;
  over: boolean;
  /** Uncapped, e.g. 107. */
  percent: number;
  /** 0–100: the bar's fill. */
  fill: number;
  /** "Sum of all 7 category budgets" | "Only Groceries has a budget", maybe + [TOTAL_BUDGET_UNCOUNTED]. Plain text. */
  caption: string;
  /** "Total budget, November 2026". */
  barLabel: string;
  /** "78% of budget used, $615.63 left". */
  barState: string;
  /** "$2,184.37 of $2,800, 78%, $615.63 left. Sum of all 7 category budgets." */
  accessibilityText: string;
}

/** `BudgetMonth.totalBudgetModel`: the card for this month, or null without budgets (or without the server's figures). */
export function totalBudget(b: BudgetMonthLike & { month: string; lines: readonly CaptionLineLike[] }): TotalBudgetDisplay | null {
  const s = budgetSummary(b);
  if (!s.hasBudgets) return null;
  const caption = totalBudgetCaption(b.lines);
  if (caption === null) return null;
  const a11yCaption = caption.endsWith(".") ? caption : `${caption}.`;
  return {
    spentText: s.spentText,
    ofText: s.ofText,
    leftText: s.leftText,
    over: s.over,
    percent: s.percent,
    fill: s.over ? 100 : barFill(s.percent),
    caption,
    barLabel: "Total budget, " + monthTitle(b.month),
    barState: `${s.percent}% of budget used, ${s.leftText}`,
    accessibilityText: `${s.spentText} of ${formatMoneyShort(b.totalBudgetCents)}, ${s.percent}%, ${s.leftText}. ${a11yCaption}`,
  };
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

