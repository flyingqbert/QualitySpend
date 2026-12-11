import { describe, expect, it } from "vitest";
import fixture from "../../test/fixtures/transactions.json";
import { dateFilterOf, EMPTY_FILTER, filterFromParams, filterToParams, isNarrowed, normalizeFilter, stillMatches, toQuery, withDateFilter, type Txn, type TxnFilter } from "./txnFilter";

const rows = fixture.items as Txn[];
const byId = (id: string) => rows.find((t) => t.id === id)!;

describe("filter ⇄ URL", () => {
  it("round-trips every field, defaults left out, arrays sorted", () => {
    const f: TxnFilter = {
      q: "coffee",
      month: "2026-11",
      from: null,
      to: null,
      category: ["cat-gas", "cat-dining"],
      account: "acc-bcu-4417",
      label: "label-kids",
      review: true,
      pending: true,
      excluded: false,
      source: ["rule", "plaid"],
      spending: false,
      sort: "amount",
      order: "asc",
    };
    const p = filterToParams(f, "txn-chipotle");
    expect(p.toString()).toBe(
      "q=coffee&month=2026-11&category=cat-dining&category=cat-gas&account=acc-bcu-4417&label=label-kids&review=1&pending=1&excluded=0&source=plaid&source=rule&sort=amount&order=asc&tx=txn-chipotle",
    );
    expect(filterFromParams(p)).toEqual({ ...f, category: ["cat-dining", "cat-gas"], source: ["plaid", "rule"] });
  });

  it("the empty filter is an empty URL; the default order isn't written", () => {
    expect(filterToParams(EMPTY_FILTER).toString()).toBe("");
    expect(filterToParams({ ...EMPTY_FILTER, sort: "merchant", order: "asc" }).toString()).toBe("sort=merchant");
    expect(filterToParams({ ...EMPTY_FILTER, order: "desc" }).toString()).toBe("");
  });

  it("drops malformed values from a hand-edited link", () => {
    const f = filterFromParams(new URLSearchParams("month=nov&from=2026-11-03&to=x&sort=color&order=up&excluded=maybe&source=magic&source=rule"));
    expect(f).toEqual({ ...EMPTY_FILTER, from: "2026-11-03", source: ["rule"] });
  });

  it("a month wins over from/to", () => {
    expect(filterFromParams(new URLSearchParams("month=2026-11&from=2026-01-01&to=2026-12-31"))).toMatchObject({ month: "2026-11", from: null, to: null });
  });

  it("normalizes so equal filters share a cache key", () => {
    expect(normalizeFilter({ ...EMPTY_FILTER, q: "  ", category: ["b", "a", "a"] })).toEqual({ ...EMPTY_FILTER, category: ["a", "b"] });
  });
});

describe("query params", () => {
  it("maps to GET /v1/transactions", () => {
    expect(toQuery({ ...EMPTY_FILTER, q: " amazon ", from: "2026-01-01", to: "2026-12-31", category: ["uncategorized"], review: true, excluded: true, source: ["none"], sort: "merchant" })).toEqual({
      search: "amazon",
      from: "2026-01-01",
      to: "2026-12-31",
      category: ["uncategorized"],
      needsReview: true,
      excluded: true,
      categorySource: ["none"],
      sort: "merchant",
    });
    expect(toQuery(EMPTY_FILTER)).toEqual({});
  });
  it("spending (what a budget counts) is asked for, kept in the cache key, and never comes from or goes in the URL", () => {
    const f = { ...EMPTY_FILTER, month: "2026-11", category: ["cat-dining"], spending: true };
    expect(toQuery(f)).toEqual({ month: "2026-11", category: ["cat-dining"], spending: true });
    expect(normalizeFilter(f)).toEqual(f);
    expect(filterToParams(f).toString()).toBe("month=2026-11&category=cat-dining");
    expect(filterFromParams(new URLSearchParams("spending=1")).spending).toBe(false);
  });
});

describe("date filter", () => {
  it("a whole year reads as the year; other ranges as ranges", () => {
    const year = withDateFilter(EMPTY_FILTER, { kind: "year", year: 2026 });
    expect(year).toMatchObject({ from: "2026-01-01", to: "2026-12-31" });
    expect(dateFilterOf(year)).toEqual({ kind: "year", year: 2026 });
    expect(dateFilterOf({ ...EMPTY_FILTER, from: "2026-11-03", to: "2026-11-18" })).toEqual({ kind: "range", from: "2026-11-03", to: "2026-11-18" });
    expect(dateFilterOf(withDateFilter(year, { kind: "month", month: "2026-11" }))).toEqual({ kind: "month", month: "2026-11" });
    expect(dateFilterOf(withDateFilter(year, null))).toBeNull();
  });
  it("narrowed", () => {
    expect(isNarrowed(EMPTY_FILTER)).toBe(false);
    expect(isNarrowed({ ...EMPTY_FILTER, sort: "amount" })).toBe(false);
    expect(isNarrowed({ ...EMPTY_FILTER, label: "x" })).toBe(true);
  });
});

describe("membership after an edit", () => {
  it("a reviewed row leaves Needs review", () => {
    const chipotle = byId("txn-chipotle");
    expect(stillMatches(chipotle, { ...EMPTY_FILTER, review: true })).toBe(true);
    expect(stillMatches({ ...chipotle, needsReview: false }, { ...EMPTY_FILTER, review: true })).toBe(false);
  });
  it("a row filed elsewhere leaves a category filter; a split matches each line; uncategorized excludes payments", () => {
    const f = { ...EMPTY_FILTER, category: ["cat-dining"] };
    expect(stillMatches(byId("txn-chipotle"), f)).toBe(true);
    expect(stillMatches({ ...byId("txn-chipotle"), categoryId: "cat-groceries" }, f)).toBe(false);
    expect(stillMatches(byId("txn-target"), { ...EMPTY_FILTER, category: ["cat-kids"] })).toBe(true);
    const unc = { ...EMPTY_FILTER, category: ["uncategorized"] };
    expect(stillMatches(byId("txn-amazon"), unc)).toBe(true);
    expect(stillMatches({ ...byId("txn-amazon"), excluded: true }, unc)).toBe(false);
  });
  it("labels, excluded and source", () => {
    const kids = { ...EMPTY_FILTER, label: "label-kids" };
    expect(stillMatches(byId("txn-wps"), kids)).toBe(true);
    expect(stillMatches({ ...byId("txn-wps"), labelIds: [] }, kids)).toBe(false);
    expect(stillMatches({ ...byId("txn-costco"), excluded: true }, { ...EMPTY_FILTER, excluded: false })).toBe(false);
    expect(stillMatches({ ...byId("txn-costco"), categorySource: "manual" }, { ...EMPTY_FILTER, source: ["rule"] })).toBe(false);
  });
  it("spending leaves out what budgets don't count: excluded, paid from savings, a split filed elsewhere", () => {
    const f = { ...EMPTY_FILTER, category: ["cat-dining"], spending: true };
    const t = byId("txn-chipotle");
    expect(stillMatches(t, f)).toBe(true);
    expect(stillMatches({ ...t, excluded: true }, f)).toBe(false);
    expect(stillMatches({ ...t, paidFromGoal: { goalId: "g", goalName: "Couch", entryId: "e", amountCents: 1 } }, f)).toBe(false);
    expect(stillMatches({ ...t, splits: [{ categoryId: "cat-kids", amountCents: 1000 }, { categoryId: "cat-gas", amountCents: 1385 }] }, f)).toBe(false);
  });
  it("search and dates are left to the server", () => {
    expect(stillMatches(byId("txn-costco"), { ...EMPTY_FILTER, q: "nothing like it", month: "2020-01" })).toBe(true);
  });
});
