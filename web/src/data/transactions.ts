"use client";

import { useInfiniteQuery, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import { fromCode, type AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { applyRow, findCached, txKeys, undoTouches, type Touch, type TxnPage } from "./txnCache";
import { EMPTY_FILTER, toQuery, type Txn, type TxnFilter } from "./txnFilter";
import { WriteQueue } from "./writeQueue";

export type Category = components["schemas"]["CategoryDto"];
export type Label = components["schemas"]["LabelDto"];
export type Connection = components["schemas"]["ConnectionDto"];
export type Account = components["schemas"]["AccountDto"];
export type Rule = components["schemas"]["RuleDto"];
export type BudgetMonth = components["schemas"]["BudgetMonthDto"];
export type TxnSummary = components["schemas"]["TransactionSummaryDto"];
type TxnUpdate = components["schemas"]["TransactionUpdate"];

export { txKeys } from "./txnCache";

export const setupKeys = {
  categories: ["categories", { archived: false }] as const,
  labels: ["labels"] as const,
  connections: ["connections"] as const,
  rules: ["rules"] as const,
  budget: (month: string) => ["budgets", month] as const,
};

export const PAGE_SIZE = 50;

// ---------- Reads ----------

/** The list for [filter], newest first unless sorted; pages follow the server's cursor (infinite scroll). */
export function useTransactions(filter: TxnFilter) {
  const api = useApi();
  return useInfiniteQuery({
    queryKey: txKeys.list(filter),
    initialPageParam: null as string | null,
    queryFn: ({ pageParam, signal }): Promise<TxnPage> =>
      unwrap(api.GET("/v1/transactions", { params: { query: { ...toQuery(filter), limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) } }, signal })),
    getNextPageParam: (last) => last.nextCursor,
  });
}

/** Review queue size (PLAN §9 gap 11): `needsReview=true` in the server's default order, one page of up to 200. */
export const REVIEW_QUEUE_LIMIT = 200;

/**
 * The needs-review queue (Review): the shared `ReviewQueue`. An infinite list like the others, so every edit patches
 * it in place and a reviewed row leaves it at once; it isn't refetched after each write, so the order holds while
 * triaging.
 */
export function useReviewQueue() {
  const api = useApi();
  return useInfiniteQuery({
    queryKey: txKeys.reviewQueue,
    initialPageParam: null as string | null,
    queryFn: ({ pageParam, signal }): Promise<TxnPage> =>
      unwrap(
        api.GET("/v1/transactions", {
          params: { query: { needsReview: true, limit: REVIEW_QUEUE_LIMIT, ...(pageParam ? { cursor: pageParam } : {}) } },
          signal,
        }),
      ),
    getNextPageParam: (last) => last.nextCursor,
  });
}

/** How many need review (the Review nav badge and the Needs review chip): the server's count. */
export function useReviewCount() {
  return useTransactionSummary({ ...EMPTY_FILTER, review: true });
}

/** Server totals over everything [filter] matches (not just the loaded pages). */
export function useTransactionSummary(filter: TxnFilter) {
  const api = useApi();
  return useQuery({
    queryKey: txKeys.summary(filter),
    // Sort doesn't change a total; the summary takes the same filters without it.
    queryFn: ({ signal }) => unwrap(api.GET("/v1/transactions/summary", { params: { query: toQuery({ ...filter, sort: "date", order: null }) }, signal })),
  });
}

/** One transaction; starts from the cached list row (no extra request when the list has it). */
export function useTransaction(id: string | null) {
  const api = useApi();
  const qc = useQueryClient();
  return useQuery({
    queryKey: txKeys.one(id ?? ""),
    enabled: id !== null,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/transactions/{id}", { params: { path: { id: id! } }, signal })),
    initialData: () => (id ? findCached(qc, id) : undefined),
  });
}

/** Active categories in display order. */
export function useCategories() {
  const api = useApi();
  return useQuery({
    queryKey: setupKeys.categories,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/categories", { signal })),
    select: (cs: Category[]) => cs.filter((c) => !c.archived).sort((a, b) => a.position - b.position),
  });
}

export function useLabels() {
  const api = useApi();
  return useQuery({ queryKey: setupKeys.labels, queryFn: ({ signal }) => unwrap(api.GET("/v1/labels", { signal })) });
}

/** Every account across the linked banks. */
export function useAccounts() {
  const api = useApi();
  return useQuery({
    queryKey: setupKeys.connections,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/connections", { signal })),
    select: (cs: Connection[]) => cs.flatMap((c) => c.accounts),
  });
}

export function useBudgetMonth(month: string | null) {
  const api = useApi();
  return useQuery({
    queryKey: setupKeys.budget(month ?? ""),
    enabled: month !== null,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/budgets/{month}", { params: { path: { month: month! } }, signal })),
  });
}

// ---------- Writes (optimistic, serialized per row, inverse-patch rollback) ----------

const writers = new WeakMap<QueryClient, TxnWriter>();

/** The transaction writer for this query cache (one per cache, so the per-row queue is shared by every screen). */
export function useTxnWriter(): TxnWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w || w.api !== api) {
    w = new TxnWriter(api, qc);
    writers.set(qc, w);
  }
  return w;
}

/** `TransactionSnapshotDto` for `POST /v1/transactions/restore` (Undo): the row's state before an edit. */
function snapshot(t: Txn): components["schemas"]["TransactionSnapshotDto"] {
  return { id: t.id, categoryId: t.categoryId, categorySource: t.categorySource, ruleId: null, excluded: t.excluded, needsReview: t.needsReview, labelIds: t.labelIds };
}

const sameSplits = (a: Txn["splits"], b: Txn["splits"]) =>
  a.length === b.length && a.every((s, i) => s.categoryId === b[i]!.categoryId && s.amountCents === b[i]!.amountCents);

/**
 * Mirrors the shared `TransactionsRepository` edits for the web cache (PLAN §7). Each edit: cancel the affected
 * queries, patch the row everywhere at once, send (after any earlier write to the same row); when the row's writes
 * have all settled, it becomes the last copy the server confirmed (see [write]). Results are `ApiResult`s; the screen
 * shows `error.message` and Undo.
 */
export class TxnWriter {
  private queue = new WriteQueue();
  private bursts = new Map<string, Burst>();

  constructor(
    readonly api: Api,
    private readonly qc: QueryClient,
  ) {}

  /** The newest copy of a row in the cache (with every optimistic patch applied). */
  latest(id: string): Txn | undefined {
    return findCached(this.qc, id);
  }

  /** Files it under [categoryId] (null = Uncategorized) by hand: `manual`, so rules and syncs never overwrite it. */
  categorize(row: Txn, categoryId: string | null): Promise<ApiResult<Txn>> {
    return this.edit(row, (t) => ({ ...t, categoryId, categorySource: "manual", splits: [] }), categoryId === null ? { clearCategory: true } : { categoryId });
  }

  markReviewed(row: Txn, reviewed = true): Promise<ApiResult<Txn>> {
    return this.edit(row, (t) => ({ ...t, needsReview: !reviewed }), { reviewed });
  }

  setLabels(row: Txn, labelIds: string[]): Promise<ApiResult<Txn>> {
    return this.edit(row, (t) => ({ ...t, labelIds }), { labelIds });
  }

  /** An empty note clears it. */
  setNote(row: Txn, note: string): Promise<ApiResult<Txn>> {
    return this.edit(row, (t) => ({ ...t, note: note.trim() || null }), { note });
  }

  setExcluded(row: Txn, excluded: boolean): Promise<ApiResult<Txn>> {
    return this.edit(row, (t) => ({ ...t, excluded }), { excluded });
  }

  /**
   * Undo: puts [previous] back exactly (category and its source, review state, labels, excluded), then its split
   * lines if they changed. Optimistic like every edit.
   */
  restore(previous: Txn): Promise<ApiResult<Txn>> {
    const id = previous.id;
    return this.write(id, () => previous, async () => {
      const r = await call(this.api.POST("/v1/transactions/restore", { body: { items: [snapshot(previous)] } }));
      if (!r.ok) return { result: r, row: null };
      const row = r.value.items.find((t) => t.id === id);
      if (!row) return { result: { ok: false, error: fromCode(404, "not_found", null) }, row: null };
      if (sameSplits(row.splits, previous.splits)) return { result: { ok: true, value: row }, row };
      const splits = previous.splits.map((s) => ({ categoryId: s.categoryId, amountCents: s.amountCents }));
      const put = await call(this.api.PUT("/v1/transactions/{id}/splits", { params: { path: { id } }, body: { splits } }));
      // The restore itself saved: the cache shows that row (not the pre-Undo one) and the caller says why the lines didn't.
      return { result: put, row: put.ok ? put.value : row };
    });
  }

  /** "Always categorize [merchant] as …": a Merchant-is rule, applied to past purchases (updates one if it exists). */
  async alwaysCategorize(merchant: string, categoryId: string): Promise<ApiResult<Rule>> {
    let rules: Rule[];
    try {
      rules = await this.qc.fetchQuery({ queryKey: setupKeys.rules, queryFn: ({ signal }) => unwrap(this.api.GET("/v1/rules", { signal })) });
    } catch (e) {
      return { ok: false, error: e as AppError };
    }
    const value = merchant.trim();
    const existing = rules.find((r) => r.field === "merchant" && r.op === "is" && r.value.trim().toLowerCase() === value.toLowerCase());
    const r = existing
      ? await call(
          this.api.PUT("/v1/rules/{id}", {
            params: { path: { id: existing.id } },
            body: { field: "merchant", op: "is", value: existing.value, categoryId, labelIds: existing.labelIds, enabled: true, applyToPast: true },
          }),
        )
      : await call(this.api.POST("/v1/rules", { body: { field: "merchant", op: "is", value, categoryId, applyToPast: true } }));
    if (!r.ok) return r;
    // The rule filed past purchases on the server: every list, row and total may have changed.
    for (const key of [setupKeys.rules, txKeys.all, ["transaction"], txKeys.reviewQueue, ["overview"], ["budgets"]]) void this.qc.invalidateQueries({ queryKey: key });
    return { ok: true, value: r.value.rule };
  }

  /** A new label, added to the cached label list. */
  async createLabel(name: string): Promise<ApiResult<Label>> {
    const r = await call(this.api.POST("/v1/labels", { body: { name: name.trim() } }));
    if (r.ok) this.qc.setQueryData<Label[]>(setupKeys.labels, (old) => (old ? [...old.filter((l) => l.id !== r.value.id), r.value] : old));
    return r;
  }

  private edit(row: Txn, patch: (t: Txn) => Txn, body: TxnUpdate): Promise<ApiResult<Txn>> {
    const id = row.id;
    return this.write(id, patch, async () => {
      const result = await call(this.api.PATCH("/v1/transactions/{id}", { params: { path: { id } }, body }));
      return { result, row: result.ok ? result.value : null };
    });
  }

  /**
   * One write. Writes to a row in flight together form a burst: each patches the cache at once; requests go out in
   * order; when the last one settles, the row becomes the last server-confirmed copy (the newest successful response,
   * else the row as it was before the burst) in every list it was patched in. No refetch races a newer write, and a
   * failed write's patch can't survive in a later write's rollback.
   */
  private async write(id: string, patch: (t: Txn) => Txn, send: () => Promise<Sent>): Promise<ApiResult<Txn>> {
    let burst = this.bursts.get(id);
    if (!burst) {
      burst = { pending: 0, base: undefined, confirmed: null, failed: false, touched: [] };
      this.bursts.set(id, burst);
    }
    burst.pending++;
    // Optimistic at once (not behind earlier writes to this row); only the request waits its turn.
    await Promise.all([
      this.qc.cancelQueries({ queryKey: txKeys.lists }),
      this.qc.cancelQueries({ queryKey: txKeys.one(id) }),
      this.qc.cancelQueries({ queryKey: txKeys.reviewQueue }),
    ]);
    const before = findCached(this.qc, id);
    if (burst.base === undefined) burst.base = before ?? null;
    if (before) burst.touched.push(...applyRow(this.qc, patch(before)));
    const { result, row } = await this.queue.run(id, send);
    if (row) burst.confirmed = row;
    if (!result.ok) burst.failed = true;
    if (--burst.pending === 0) {
      this.bursts.delete(id);
      this.reconcile(burst);
    }
    if (this.queue.idle) {
      // Freshness map: totals, Overview and budgets move with any transaction write; rows are already the server's.
      for (const key of [txKeys.summaries, ["overview"], ["budgets"]]) void this.qc.invalidateQueries({ queryKey: key });
    }
    return result;
  }

  private reconcile(b: Burst): void {
    const final = b.confirmed ?? b.base;
    if (!final) return;
    // Back into every list a patch touched (at its old index), then out of the ones the final row doesn't match.
    if (b.failed) undoTouches(this.qc, final, [...b.touched].reverse());
    applyRow(this.qc, final);
  }
}

/** What a request produced: its result, and the server's row when one was saved (even if a follow-up call failed). */
type Sent = { result: ApiResult<Txn>; row: Txn | null };

/** Writes to one row in flight together. */
interface Burst {
  pending: number;
  /** The row before the burst's first patch (undefined until then; null when it wasn't cached). */
  base: Txn | null | undefined;
  /** The newest row the server returned. */
  confirmed: Txn | null;
  failed: boolean;
  touched: Touch[];
}
