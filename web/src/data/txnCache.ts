import type { InfiniteData, QueryClient, QueryKey } from "@tanstack/react-query";
import { EMPTY_FILTER, normalizeFilter, stillMatches, type Txn, type TxnFilter } from "./txnFilter";

/**
 * Per-row cache patches (PLAN §7): a transaction is replaced in place inside every cached infinite page, in
 * `['transaction', id]` and in the review queue; cursors and page boundaries are never touched. A row that stops
 * matching a filtered list leaves it at once; rollback puts it back where it was.
 */

export type TxnPage = { items: Txn[]; nextCursor: string | null };
export type TxnPages = InfiniteData<TxnPage, string | null>;

export const txKeys = {
  /** Every list and summary (invalidation). */
  all: ["transactions"] as const,
  lists: ["transactions", "list"] as const,
  list: (f: TxnFilter) => ["transactions", "list", normalizeFilter(f)] as const,
  summaries: ["transactions", "summary"] as const,
  summary: (f: TxnFilter) => ["transactions", "summary", normalizeFilter(f)] as const,
  one: (id: string) => ["transaction", id] as const,
  /** The needs-review queue (Review, P1 part b): an infinite list like the others, filter `review`. */
  reviewQueue: ["reviewQueue"] as const,
};

const REVIEW_FILTER: TxnFilter = { ...EMPTY_FILTER, review: true };

/** The filter a cached list key stands for, or null when the key isn't a transaction list. */
function filterOfKey(key: QueryKey): TxnFilter | null {
  if (key[0] === "reviewQueue") return REVIEW_FILTER;
  if (key[0] === "transactions" && key[1] === "list" && key[2] && typeof key[2] === "object") return key[2] as TxnFilter;
  return null;
}

const isPages = (d: unknown): d is TxnPages => !!d && typeof d === "object" && Array.isArray((d as TxnPages).pages);

/** Every cached list (and the review queue) with its data. */
function cachedLists(qc: QueryClient): [QueryKey, TxnPages][] {
  return qc
    .getQueryCache()
    .findAll()
    .flatMap((q) => {
      const data = q.state.data;
      return filterOfKey(q.queryKey) && isPages(data) ? [[q.queryKey, data] as [QueryKey, TxnPages]] : [];
    });
}

/** The newest copy of a row anywhere in the cache. */
export function findCached(qc: QueryClient, id: string): Txn | undefined {
  const one = qc.getQueryData<Txn>(txKeys.one(id));
  if (one) return one;
  for (const [, data] of cachedLists(qc)) {
    for (const page of data.pages) {
      const hit = page.items.find((t) => t.id === id);
      if (hit) return hit;
    }
  }
  return undefined;
}

/** What one patch did to one cached list, so it can be undone exactly. */
export type Touch = { key: QueryKey; kind: "replaced" } | { key: QueryKey; kind: "removed"; page: number; index: number };

function mapPages(data: TxnPages, fn: (items: Txn[], page: number) => Txn[]): TxnPages {
  let changed = false;
  const pages = data.pages.map((p, i) => {
    const items = fn(p.items, i);
    if (items === p.items) return p;
    changed = true;
    return { ...p, items };
  });
  return changed ? { ...data, pages } : data;
}

/**
 * Puts [row] in place of the row with its id in every cached list and in `['transaction', id]`. Lists it no longer
 * matches drop it. Returns what changed, for [undoTouches].
 */
export function applyRow(qc: QueryClient, row: Txn): Touch[] {
  const touched: Touch[] = [];
  for (const [key, data] of cachedLists(qc)) {
    const f = filterOfKey(key)!;
    const keep = stillMatches(row, f);
    const next = mapPages(data, (items, page) => {
      const index = items.findIndex((t) => t.id === row.id);
      if (index < 0) return items;
      if (keep) {
        touched.push({ key, kind: "replaced" });
        return items.map((t, i) => (i === index ? row : t));
      }
      touched.push({ key, kind: "removed", page, index });
      return items.filter((_, i) => i !== index);
    });
    if (next !== data) qc.setQueryData<TxnPages>(key, next);
  }
  if (qc.getQueryData(txKeys.one(row.id)) !== undefined) qc.setQueryData(txKeys.one(row.id), row);
  return touched;
}

/**
 * The inverse patch: [before] goes back into every list [touched] changed (a removed row returns at its old index),
 * and into `['transaction', id]`.
 */
export function undoTouches(qc: QueryClient, before: Txn, touched: Touch[]): void {
  for (const t of touched) {
    const data = qc.getQueryData<TxnPages>(t.key);
    if (!isPages(data)) continue;
    const next =
      t.kind === "replaced"
        ? mapPages(data, (items) => (items.some((r) => r.id === before.id) ? items.map((r) => (r.id === before.id ? before : r)) : items))
        : data.pages.some((p) => p.items.some((r) => r.id === before.id))
          ? data
          : mapPages(data, (items, page) => (page === t.page ? [...items.slice(0, t.index), before, ...items.slice(t.index)] : items));
    if (next !== data) qc.setQueryData<TxnPages>(t.key, next);
  }
  if (qc.getQueryData(txKeys.one(before.id)) !== undefined) qc.setQueryData(txKeys.one(before.id), before);
}
