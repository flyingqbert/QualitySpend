import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";
import fixture from "../../test/fixtures/transactions.json";
import { applyRow, findCached, txKeys, undoTouches, type TxnPages } from "./txnCache";
import { EMPTY_FILTER, type Txn } from "./txnFilter";

const rows = fixture.items as Txn[];
const byId = (id: string) => rows.find((t) => t.id === id)!;
const pages = (...chunks: Txn[][]): TxnPages => ({ pages: chunks.map((items, i) => ({ items, nextCursor: i < chunks.length - 1 ? `c${i}` : null })), pageParams: chunks.map((_, i) => (i === 0 ? null : `c${i - 1}`)) });
const ids = (qc: QueryClient, key: readonly unknown[]) => qc.getQueryData<TxnPages>(key)!.pages.map((p) => p.items.map((t) => t.id));

function seeded() {
  const qc = new QueryClient();
  const all = txKeys.list(EMPTY_FILTER);
  const dining = txKeys.list({ ...EMPTY_FILTER, category: ["cat-dining"] });
  const review = txKeys.list({ ...EMPTY_FILTER, review: true });
  qc.setQueryData(all, pages(rows.slice(0, 6), rows.slice(6)));
  qc.setQueryData(dining, pages(rows.filter((t) => t.categoryId === "cat-dining")));
  qc.setQueryData(review, pages(rows.filter((t) => t.needsReview).slice(0, 3), rows.filter((t) => t.needsReview).slice(3)));
  qc.setQueryData(txKeys.reviewQueue, pages(rows.filter((t) => t.needsReview)));
  qc.setQueryData(txKeys.one("txn-chipotle"), byId("txn-chipotle"));
  qc.setQueryData(txKeys.summary(EMPTY_FILTER), { count: 12, totalCents: 1, excludedCount: 0 });
  return { qc, all, dining, review };
}

describe("per-row patches", () => {
  it("replaces in place where it still matches, removes where it doesn't, never touches cursors or summaries", () => {
    const { qc, all, dining, review } = seeded();
    const before = byId("txn-chipotle");
    const after = { ...before, categoryId: "cat-groceries", categorySource: "manual" as const };
    const allBefore = ids(qc, all);
    const touched = applyRow(qc, after);
    expect(ids(qc, all)).toEqual(allBefore);
    expect(qc.getQueryData<TxnPages>(all)!.pages[0]!.items.find((t) => t.id === "txn-chipotle")!.categoryId).toBe("cat-groceries");
    expect(ids(qc, dining)).toEqual([["txn-caribou"]]);
    expect(ids(qc, review)[0]).toContain("txn-chipotle");
    expect(qc.getQueryData<Txn>(txKeys.one("txn-chipotle"))!.categoryId).toBe("cat-groceries");
    expect(qc.getQueryData<TxnPages>(all)!.pages.map((p) => p.nextCursor)).toEqual(["c0", null]);
    expect(qc.getQueryData(txKeys.summary(EMPTY_FILTER))).toEqual({ count: 12, totalCents: 1, excludedCount: 0 });
    expect(touched.filter((t) => t.kind === "removed")).toHaveLength(1);

    undoTouches(qc, before, touched);
    expect(ids(qc, dining)).toEqual([["txn-chipotle", "txn-caribou"]]);
    expect(findCached(qc, "txn-chipotle")).toEqual(before);
    expect(qc.getQueryData<TxnPages>(all)!.pages[0]!.items.find((t) => t.id === "txn-chipotle")).toEqual(before);
  });

  it("a reviewed row leaves the review list and the queue, and comes back at its old index", () => {
    const { qc, review } = seeded();
    const before = byId("txn-amazon");
    const reviewBefore = ids(qc, review);
    const queueBefore = ids(qc, txKeys.reviewQueue);
    const touched = applyRow(qc, { ...before, needsReview: false });
    expect(ids(qc, review).flat()).not.toContain("txn-amazon");
    expect(ids(qc, txKeys.reviewQueue).flat()).not.toContain("txn-amazon");
    undoTouches(qc, before, touched);
    expect(ids(qc, review)).toEqual(reviewBefore);
    expect(ids(qc, txKeys.reviewQueue)).toEqual(queueBefore);
  });

  it("findCached prefers the detail copy, then any list", () => {
    const { qc } = seeded();
    expect(findCached(qc, "txn-wps")?.merchant).toBe("Wayzata Public Schools");
    expect(findCached(qc, "nope")).toBeUndefined();
  });
});
