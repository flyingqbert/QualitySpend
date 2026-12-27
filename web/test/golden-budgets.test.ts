/**
 * Golden parity for Budgets › Spending (PLAN §8, §10 P3): the TypeScript ports equal what `:shared` produces for
 * November 2026 and the extra shapes (test/golden/budgets.json, `pnpm golden`), from the server's figures as sent.
 */
import { describe, expect, it } from "vitest";
import {
  budgetLineDisplay,
  budgetSummary,
  categoriesSpentText,
  linesBySpent,
  SPENDING_BAR_TEXT,
  spendingSegments,
  totalBudget,
  typedBudgetTotals,
  uncategorizedCaption,
  type SpendLineLike,
} from "@/display";
import golden from "./golden/budgets.json";
import budget from "./fixtures/budget-2026-11.json";

describe.each(golden.months)("$name", (m) => {
  it("days left", () => expect(budgetSummary(m.budget).daysLeftText).toBe(m.daysLeftText));
  it("total budget card", () => {
    const t = totalBudget(m.budget);
    if (m.totalBudget === null) return expect(t).toBeNull();
    // `:shared`'s Float progress is spent ÷ total; the web draws the server's percent capped (`fill`), never dividing cents.
    const { progress, ...words } = m.totalBudget;
    const { fill, ...rest } = t!;
    expect(rest).toEqual(words);
    expect(fill / 100).toBeCloseTo(progress, 2);
  });
  it("bar total", () => expect(categoriesSpentText(m.budget.lines)).toBe(m.spentText));
  it("rows most spent first", () => expect(linesBySpent<SpendLineLike>(m.budget.lines).map((l) => l.categoryId)).toEqual(m.linesBySpent));
  it("bar pieces", () => {
    const segs = spendingSegments(m.budget.lines);
    expect(segs.map((s) => [s.key, s.colorSlot, s.text])).toEqual(m.segments.map((s) => [s.key, s.colorSlot, s.text]));
    segs.forEach((s, i) => expect(s.share).toBeCloseTo(m.segments[i]!.share, 6));
  });
  it("budgeted-only bar total", () => expect(categoriesSpentText(m.budget.lines, true)).toBe(m.budgetedSpentText));
  it("budgeted-only bar pieces", () => {
    const segs = spendingSegments(m.budget.lines, true);
    expect(segs.map((s) => [s.key, s.colorSlot, s.text])).toEqual(m.budgetedSegments.map((s) => [s.key, s.colorSlot, s.text]));
    segs.forEach((s, i) => expect(s.share).toBeCloseTo(m.budgetedSegments[i]!.share, 6));
  });
  it.each(m.lines)("row $name", (l) => {
    const d = budgetLineDisplay(m.budget.lines.find((x) => x.categoryId === l.categoryId)!);
    expect(d).toEqual({
      name: l.name,
      spentText: l.spentText,
      ofText: l.ofText,
      statusText: l.statusText,
      over: l.over,
      percent: l.percent,
      accessibilityText: l.accessibilityText,
    });
  });
});

describe("November 2026", () => {
  it("the fixture is what the server sends (with its figures)", () => expect(budget).toEqual(golden.months[0]!.budget));
});

describe("Spending bar switch copy", () => {
  it("is SpendingBarText's", () => expect(SPENDING_BAR_TEXT).toEqual(golden.spendingBarText));
});

describe("Uncategorized caption", () => {
  it.each(golden.uncategorizedCaptions)("$count", (c) => expect(uncategorizedCaption(c.count)).toBe(c.text));
});

describe("Edit budgets typed total", () => {
  it.each(golden.typedTotals)("$totalText", (c) => {
    expect(typedBudgetTotals(c.rows)).toEqual({ totalCents: c.totalCents, totalText: c.totalText, budgetedCount: c.budgetedCount, rolloverCount: c.rolloverCount });
  });
});
