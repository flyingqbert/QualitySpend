/**
 * Golden parity for the bulk bar (PLAN §8): the TypeScript port of `:shared` `BulkDisplay` equals what `:shared`
 * produces (test/golden/bulk.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  BULK,
  bulkAllMatchingSelected,
  bulkCategorySubtitle,
  bulkCategorySubtitleAllMatching,
  bulkExcluded,
  bulkFiled,
  bulkIncluded,
  bulkLabelAdded,
  bulkLabelRemoved,
  bulkMarkedReviewed,
  bulkMovedToNeedsReview,
  bulkResultMessage,
  bulkSelectAllMatching,
  bulkSelectedAmounts,
  bulkSelectedDetail,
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
    expect(bulkCategorySubtitleAllMatching(c.n)).toBe(c.categorySubtitleAllMatching);
    expect(bulkFiled(c.n, "Groceries")).toBe(c.filed);
    expect(bulkLabelAdded(c.n, "Kids")).toBe(c.labelAdded);
    expect(bulkLabelRemoved(c.n, "Kids")).toBe(c.labelRemoved);
    expect(bulkMarkedReviewed(c.n)).toBe(c.markedReviewed);
    expect(bulkMovedToNeedsReview(c.n)).toBe(c.movedToNeedsReview);
    expect(bulkExcluded(c.n)).toBe(c.excluded);
    expect(bulkIncluded(c.n)).toBe(c.included);
  });
  it.each(golden.amounts)("$cents", (a) => expect(bulkSelectedAmounts(a.cents)).toBe(a.text));
  it.each(golden.results)("$change: $updated updated, $reviewed reviewed, $splitsKept splits kept", (r) =>
    expect(bulkResultMessage(r.change as "category" | "addLabel" | "removeLabel", r.name, r)).toEqual({ text: r.text, canUndo: r.canUndo }),
  );
  it.each(golden.categorySubtitles)("$selected selected, $needReview to review, $splits split", (s) =>
    expect(bulkCategorySubtitle(s.selected, s.needReview, s.splits)).toBe(s.text),
  );
  it.each(golden.undone)("$restored back, $skipped skipped", (u) => expect(bulkUndone(u.restored, u.skipped)).toBe(u.text));
});

describe("bulk bar detail (web-only)", () => {
  it("up to three: each amount, as bulkSelectedAmounts", () => {
    expect(bulkSelectedDetail([])).toBeNull();
    expect(bulkSelectedDetail([8642, 21263, 4107])).toBe("$86.42 · $212.63 · $41.07");
  });
  it("four or more: their total, refunds taken off", () => {
    expect(bulkSelectedDetail([8642, 21263, 4107, 2385])).toBe("$363.97");
    expect(bulkSelectedDetail([10000, 10000, 10000, 10000, 1230])).toBe("$412.30");
    expect(bulkSelectedDetail([5000, 5000, 5000, -20000])).toBe("-$50.00");
  });
});
