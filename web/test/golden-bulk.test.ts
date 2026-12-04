/**
 * Golden parity for the bulk bar (PLAN §8): the TypeScript port of `:shared` `BulkDisplay` equals what `:shared`
 * produces (test/golden/bulk.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  BULK,
  bulkAllMatchingSelected,
  bulkExcluded,
  bulkFiled,
  bulkIncluded,
  bulkLabelAdded,
  bulkLabelRemoved,
  bulkMarkedReviewed,
  bulkMovedToNeedsReview,
  bulkSelectAllMatching,
  bulkSelectedAmounts,
  bulkSelectedCount,
  bulkSelectLabel,
  bulkSelectShown,
  bulkTooManyMatching,
  bulkUndone,
} from "@/display";
import golden from "./golden/bulk.json";
import fixture from "./fixtures/transactions.json";

describe("bulk words", () => {
  it("constants", () => {
    expect(BULK.max).toBe(golden.max);
    expect(Object.fromEntries(Object.entries(BULK).filter(([k]) => k !== "max"))).toEqual(golden.words);
  });
  it.each(golden.selectLabels)("$id", (s) => {
    const t = fixture.items.find((r) => r.id === s.id)!;
    expect(bulkSelectLabel(t.merchant, t.amountCents)).toBe(s.text);
  });
  it.each(golden.counts)("$n", (c) => {
    expect(bulkSelectShown(c.n)).toBe(c.selectShown);
    expect(bulkSelectedCount(c.n)).toBe(c.selected);
    expect(bulkSelectAllMatching(c.n)).toBe(c.selectAllMatching);
    expect(bulkAllMatchingSelected(c.n)).toBe(c.allMatchingSelected);
    expect(bulkTooManyMatching(c.n)).toBe(c.tooManyMatching);
    expect(bulkFiled(c.n, "Groceries")).toBe(c.filed);
    expect(bulkLabelAdded(c.n, "Kids")).toBe(c.labelAdded);
    expect(bulkLabelRemoved(c.n, "Kids")).toBe(c.labelRemoved);
    expect(bulkMarkedReviewed(c.n)).toBe(c.markedReviewed);
    expect(bulkMovedToNeedsReview(c.n)).toBe(c.movedToNeedsReview);
    expect(bulkExcluded(c.n)).toBe(c.excluded);
    expect(bulkIncluded(c.n)).toBe(c.included);
  });
  it.each(golden.amounts)("$cents", (a) => expect(bulkSelectedAmounts(a.cents)).toBe(a.text));
  it.each(golden.undone)("$restored back, $skipped skipped", (u) => expect(bulkUndone(u.restored, u.skipped)).toBe(u.text));
});
