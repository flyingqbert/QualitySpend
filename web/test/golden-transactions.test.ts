/**
 * Golden parity for the Transactions list and detail (PLAN §8): the TypeScript ports of the `:shared` transaction rules
 * and words equal what `:shared` produces (test/golden/transactions.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  accountDisplayName,
  canPayFromSavings,
  dateFilterLabel,
  dateFilterRange,
  filedByMerchantRule,
  groupByDay,
  isSplit,
  isUncategorized,
  overBudgetNote,
  paidFromAccessibilityText,
  paidFromAmountText,
  paidFromText,
  recentMonths,
  recentYears,
  suggestedCategoryId,
  type DateFilter,
} from "@/display";
import golden from "./golden/transactions.json";
import fixture from "./fixtures/transactions.json";

describe("transaction rules", () => {
  it.each(golden.rows)("$transaction.id", (c) => {
    const t = c.transaction;
    expect(suggestedCategoryId(t)).toBe(c.suggestedCategoryId);
    expect(isUncategorized(t)).toBe(c.uncategorized);
    expect(isSplit(t)).toBe(c.split);
    expect(canPayFromSavings(t)).toBe(c.canPayFromSavings);
    expect(filedByMerchantRule(t, " chipotle ")).toBe(c.filedByChipotleRule);
  });
});

describe("day groups", () => {
  it("groups the fixture rows (plus one from last year) under shared's headers", () => {
    const old = { ...fixture.items.find((t) => t.id === "txn-amazon")!, id: "txn-old", date: "2025-12-31" };
    const groups = groupByDay([...fixture.items, old], golden.today);
    expect(groups.map((g) => ({ date: g.date, header: g.header, ids: g.items.map((t) => t.id) }))).toEqual(golden.dayGroups);
  });
});

describe("words", () => {
  it.each(golden.accountNames)("$displayName", (c) => expect(accountDisplayName(c.account)).toBe(c.displayName));
  it.each(golden.paidFrom)("$text", (c) => {
    expect(paidFromText(c.paidFromGoal)).toBe(c.text);
    expect(paidFromAmountText(c.paidFromGoal)).toBe(c.amountText);
    expect(paidFromAccessibilityText(c.paidFromGoal)).toBe(c.accessibilityText);
  });
  it.each(golden.overBudgetNotes)("over budget: $line.categoryName", (c) => expect(overBudgetNote(c.line)).toBe(c.text));
});

describe("date filters", () => {
  it.each(golden.dateFilters)("$label", (c) => {
    const f: DateFilter =
      "month" in c && c.month ? { kind: "month", month: c.month } : "year" in c && c.year ? { kind: "year", year: c.year } : dateFilterRange(c.from!, c.to!);
    expect(dateFilterLabel(f)).toBe(c.label);
  });
  it("recent months and years", () => {
    expect(recentMonths(golden.today)).toEqual(golden.recentMonths);
    expect(recentYears(golden.today)).toEqual(golden.recentYears);
  });
});
