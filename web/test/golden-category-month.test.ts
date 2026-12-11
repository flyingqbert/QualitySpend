/**
 * Golden parity for one category's month and Year in review (PLAN §8): the TypeScript ports equal what `:shared`
 * `CategoryMonthDisplay` and `YearReviewDisplay` say (`pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  amountIn,
  CATEGORY_TRACK_ONLY,
  categoryEmptyBody,
  categoryEmptyTitle,
  categoryMonthSummary,
  formatMoney,
  formatMoneyWhole,
  YEAR_REVIEW,
  yearReview,
  yearSwitcher,
} from "@/display";
import { lookups, toRowModel } from "@/features/transactions/rowModel";
import type { Txn } from "@/data/txnFilter";
import budget from "./fixtures/budget-2026-11.json";
import days from "./fixtures/category-days-2026-11.json";
import categories from "./fixtures/categories.json";
import years from "./fixtures/spending-years.json";
import golden from "./golden/category-month.json";
import yearGolden from "./golden/year-review.json";

describe("CategoryMonthDisplay.summary", () => {
  it.each(golden.summaries)("$case", (c) => {
    const { percent, ...summary } = categoryMonthSummary(c.budget, c.categoryId, c.name);
    expect(summary).toEqual(c.summary);
    expect(`${percent}% of budget`).toBe(c.summary.percentText);
  });
  it("track only", () => expect(CATEGORY_TRACK_ONLY).toBe(golden.trackOnly));
  it("the fixture's graph ends at the category's spending", () => {
    for (const l of budget.lines) expect(days[l.categoryId as keyof typeof days].totalsCents.at(-1)).toBe(l.spentCents);
  });
});

describe("a category's rows", () => {
  const lk = lookups(categories, [], []);
  it.each(golden.rows)("$transaction.id in $categoryId", (c) => {
    const m = toRowModel(c.transaction as Txn, lk, { inCategory: c.categoryId });
    expect(m.amount).toBe(c.amount);
    expect(m.splitCategories).toBe(c.splitCategories);
    // Read as it's shown: the part, not the whole purchase.
    expect(m.accessibleName.endsWith(c.amount)).toBe(true);
    expect(amountIn(c.transaction, c.categoryId)).toBe(c.amountInCents);
    expect(formatMoney(c.amountInCents)).toBe(c.amount);
  });
});

it.each(golden.empty)("empty words for $month", (c) => {
  expect(categoryEmptyTitle(c.month, c.today)).toBe(c.title);
  expect(categoryEmptyBody(c.name, c.month)).toBe(c.body);
});

describe("YearReviewDisplay", () => {
  it("words", () => expect(YEAR_REVIEW).toEqual({ title: yearGolden.title, backLabel: yearGolden.backLabel, loadingLabel: yearGolden.loadingLabel }));
  it.each(yearGolden.years)("$case", (c) => {
    expect(yearReview(c.year, c.today)).toEqual({ heading: c.heading, total: c.total, emptyText: c.emptyText, months: c.months });
  });
  it("the fixtures are the first two years", () => expect(years).toEqual([yearGolden.years[1]!.year, yearGolden.years[0]!.year]));
  it.each(yearGolden.switchers)("arrows on $year, first year $firstYear", (c) => expect(yearSwitcher(c.year, c.firstYear, c.today)).toEqual(c.switcher));
  it.each(yearGolden.wholeDollars)("$cents", (c) => expect(formatMoneyWhole(c.cents)).toBe(c.text));
});
