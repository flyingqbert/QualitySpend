/**
 * Golden parity for Budgets › Spending (PLAN §8, §10 P3): the TypeScript ports equal what `:shared` produces for
 * November 2026 and the extra shapes (test/golden/budgets.json, `pnpm golden`), from the server's figures as sent.
 */
import { describe, expect, it } from "vitest";
import {
  budgetLineDisplay,
  budgetSummary,
  budgetSummaryLine,
  categoriesSpentText,
  linesBySpent,
  spendingSegments,
  typedBudgetTotals,
  uncategorizedCaption,
} from "@/display";
import golden from "./golden/budgets.json";
import budget from "./fixtures/budget-2026-11.json";

describe.each(golden.months)("$name", (m) => {
  it("summary line", () => expect(budgetSummaryLine(budgetSummary(m.budget))).toBe(m.summaryLine));
  it("bar total", () => expect(categoriesSpentText(m.budget.lines)).toBe(m.spentText));
  it("rows most spent first", () => expect(linesBySpent(m.budget.lines).map((l) => l.categoryId)).toEqual(m.linesBySpent));
  it("bar pieces", () => {
    const segs = spendingSegments(m.budget.lines);
    expect(segs.map((s) => [s.key, s.colorSlot, s.text])).toEqual(m.segments.map((s) => [s.key, s.colorSlot, s.text]));
    segs.forEach((s, i) => expect(s.share).toBeCloseTo(m.segments[i]!.share, 6));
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

describe("Uncategorized caption", () => {
  it.each(golden.uncategorizedCaptions)("$count", (c) => expect(uncategorizedCaption(c.count)).toBe(c.text));
});

describe("Edit budgets typed total", () => {
  it.each(golden.typedTotals)("$totalText", (c) => {
    expect(typedBudgetTotals(c.rows)).toEqual({ totalCents: c.totalCents, totalText: c.totalText, budgetedCount: c.budgetedCount, rolloverCount: c.rolloverCount });
  });
});
