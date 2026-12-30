"use client";

import { notifyManager, useInfiniteQuery, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import { fromCode, type AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { GOAL_PENDING_PREFIX, paidAmountCents } from "@/display/goals";
import { splitMismatchText } from "@/display/split";
import { applyRow, findCached, txKeys, undoTouches, type Touch, type TxnPage, type TxnPages } from "./txnCache";
import { EMPTY_FILTER, toBulkFilter, toQuery, type Txn, type TxnFilter } from "./txnFilter";
import { WriteQueue } from "./writeQueue";

export type Category = components["schemas"]["CategoryDto"];
export type Label = components["schemas"]["LabelDto"];
export type Connection = components["schemas"]["ConnectionDto"];
export type Account = components["schemas"]["AccountDto"];
export type Rule = components["schemas"]["RuleDto"];
export type BudgetMonth = components["schemas"]["BudgetMonthDto"];
export type TxnSummary = components["schemas"]["TransactionSummaryDto"];
type TxnUpdate = components["schemas"]["TransactionUpdate"];
type BulkBody = components["schemas"]["BulkTransactionUpdate"];
export type TxnSnapshot = components["schemas"]["TransactionSnapshotDto"];
export type BulkResult = components["schemas"]["BulkUpdateResponse"];
export type RestoreResult = components["schemas"]["RestoreTransactionsResponse"];
export type PaidFromGoalResult = components["schemas"]["PaidFromGoalResult"];

/** One bulk bar action (PLAN §9 gap 10). */
export type BulkChange =
  | { kind: "category"; categoryId: string }
  | { kind: "addLabel"; labelId: string }
  | { kind: "removeLabel"; labelId: string }
  | { kind: "reviewed"; reviewed: boolean }
  | { kind: "excluded"; excluded: boolean };

/**
 * Which rows: the selected [ids], or everything [filter] matches ("Select all N matching", resolved by the server;
 * [expectedCount] is the N the screen showed, so a list that changed meanwhile is refused, not half-applied).
 */
export type BulkTarget = { ids: readonly string[] } | { filter: TxnFilter; expectedCount: number };

/**
 * What [change] does to one row, as the server does it: a bulk category is `manual`, marks the row reviewed, and skips
 * split purchases (their lines, category and review state stay).
 */
export function applyBulkChange(t: Txn, change: BulkChange): Txn {
  switch (change.kind) {
    case "category":
      return t.splits.length ? t : { ...t, categoryId: change.categoryId, categorySource: "manual", ruleId: null, needsReview: false };
    case "addLabel":
      return t.labelIds.includes(change.labelId) ? t : { ...t, labelIds: [...t.labelIds, change.labelId] };
    case "removeLabel":
      return t.labelIds.includes(change.labelId) ? { ...t, labelIds: t.labelIds.filter((l) => l !== change.labelId) } : t;
    case "reviewed":
      return { ...t, needsReview: !change.reviewed };
    case "excluded":
      return { ...t, excluded: change.excluded };
  }
}

function bulkBody(change: BulkChange): Omit<BulkBody, "ids" | "filter" | "expectedCount"> {
  switch (change.kind) {
    case "category":
      return { categoryId: change.categoryId, markReviewed: true };
    case "addLabel":
      return { addLabelIds: [change.labelId] };
    case "removeLabel":
      return { removeLabelIds: [change.labelId] };
    case "reviewed":
      return { reviewed: change.reviewed };
    case "excluded":
      return { excluded: change.excluded };
  }
}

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
function snapshot(t: Txn): TxnSnapshot {
  return { id: t.id, categoryId: t.categoryId, categorySource: t.categorySource, ruleId: t.ruleId ?? null, excluded: t.excluded, needsReview: t.needsReview, labelIds: t.labelIds };
}

/** A row with a restore snapshot's fields put back. */
const withSnapshot = (t: Txn, s: TxnSnapshot): Txn => ({
  ...t,
  categoryId: s.categoryId,
  categorySource: s.categorySource,
  ruleId: s.ruleId ?? null,
  excluded: s.excluded,
  needsReview: s.needsReview,
  labelIds: s.labelIds,
});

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
  /** A settled write changed rows the cache can't show exactly (a bulk change): refetch lists when all are idle. */
  private refetchRows = false;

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
   * Splits it across categories (shared `setSplits`; empty = un-split). Lines that don't add up to the amount are
   * refused here first (`split_mismatch`, as the server would); the row shows its new lines at once.
   */
  setSplits(row: Txn, splits: readonly { categoryId: string; amountCents: number }[]): Promise<ApiResult<Txn>> {
    const lines = splits.map((s) => ({ categoryId: s.categoryId, amountCents: s.amountCents }));
    const mismatch = lines.length ? splitMismatchText(row.amountCents, lines.map((l) => l.amountCents)) : null;
    if (mismatch) return Promise.resolve({ ok: false, error: fromCode(400, "split_mismatch", mismatch) });
    const id = row.id;
    return this.write(id, (t) => ({ ...t, splits: lines }), async () => {
      const result = await call(this.api.PUT("/v1/transactions/{id}/splits", { params: { path: { id } }, body: { splits: lines } }));
      return { result, row: result.ok ? result.value : null };
    });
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

  /**
   * "Pay from savings" (shared `payFromGoal`): the row reads "Paid from Couch" at once (a pending line: what the goal
   * gives, at most what it holds) and is left out of budgets; back as it was if the server says no. The result has the
   * goal as the server left it (the caller puts it in the goals cache).
   */
  async payFromGoal(row: Txn, goal: { id: string; name: string; savedCents: number }): Promise<ApiResult<PaidFromGoalResult>> {
    let paid: PaidFromGoalResult | null = null;
    const id = row.id;
    const pending = { goalId: goal.id, goalName: goal.name, entryId: `${GOAL_PENDING_PREFIX}${id}`, amountCents: paidAmountCents(row.amountCents, goal.savedCents) };
    const r = await this.write(id, (t) => ({ ...t, paidFromGoal: pending }), async () => {
      const res = await call(this.api.POST("/v1/transactions/{id}/paid-from-goal", { params: { path: { id } }, body: { goalId: goal.id } }));
      if (!res.ok) return { result: res, row: null };
      paid = res.value;
      return { result: { ok: true, value: res.value.transaction }, row: res.value.transaction };
    });
    return r.ok && paid ? { ok: true, value: paid } : r.ok ? { ok: false, error: fromCode(500, "internal", null) } : r;
  }

  /** Undo "Paid from savings": back in budgets at once; the goal gets its money back (the server's answer). */
  async removePaidFromGoal(row: Txn): Promise<ApiResult<PaidFromGoalResult>> {
    if (row.paidFromGoal?.entryId.startsWith(GOAL_PENDING_PREFIX)) return { ok: false, error: fromCode(400, "bad_request", "Still saving. Try again in a moment.") };
    let paid: PaidFromGoalResult | null = null;
    const id = row.id;
    const r = await this.write(id, (t) => ({ ...t, paidFromGoal: null }), async () => {
      const res = await call(this.api.DELETE("/v1/transactions/{id}/paid-from-goal", { params: { path: { id } } }));
      if (!res.ok) return { result: res, row: null };
      paid = res.value;
      return { result: { ok: true, value: res.value.transaction }, row: res.value.transaction };
    });
    return r.ok && paid ? { ok: true, value: paid } : r.ok ? { ok: false, error: fromCode(500, "internal", null) } : r;
  }

  /**
   * The bulk bar: [change] on [target]. Every affected row that's cached is patched at once (for a filter, the loaded
   * rows of that list) and rolled back if the request fails; the response's `previous` is what [restoreMany] (Undo)
   * sends back. The server sends no rows, so lists and rows refetch when it settles.
   */
  bulk(target: BulkTarget, change: BulkChange): Promise<ApiResult<BulkResult>> {
    const byFilter = "filter" in target;
    const ids = byFilter ? this.loadedIds(target.filter) : [...new Set(target.ids)];
    const body: BulkBody = byFilter
      ? { filter: toBulkFilter(target.filter), expectedCount: target.expectedCount, ...bulkBody(change) }
      : { ids, ...bulkBody(change) };
    return this.writeMany(
      ids,
      (t) => applyBulkChange(t, change),
      async () => ({ result: await call(this.api.POST("/v1/transactions/bulk", { body })), rows: null }),
      (t) => applyBulkChange(t, change),
      true,
    );
  }

  /**
   * Undo for a bulk change: puts each row of [previous] back (`POST /v1/transactions/restore`, ownership checked per
   * row; gone or hidden rows are skipped and counted). Optimistic, like every edit; the restored rows come back.
   */
  restoreMany(previous: readonly TxnSnapshot[]): Promise<ApiResult<RestoreResult>> {
    const byId = new Map(previous.map((p) => [p.id, p]));
    const patch = (t: Txn) => {
      const p = byId.get(t.id);
      return p ? withSnapshot(t, p) : t;
    };
    return this.writeMany(
      [...byId.keys()],
      patch,
      async () => {
        const result = await call(this.api.POST("/v1/transactions/restore", { body: { items: [...previous] } }));
        return { result, rows: result.ok ? new Map(result.value.items.map((t) => [t.id, t])) : null };
      },
      null,
      true,
    );
  }

  /** The ids of every loaded row of the list for [filter]. */
  private loadedIds(filter: TxnFilter): string[] {
    const data = this.qc.getQueryData<TxnPages>(txKeys.list(filter));
    return [...new Set(data?.pages.flatMap((p) => p.items.map((t) => t.id)) ?? [])];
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
  private write(id: string, patch: (t: Txn) => Txn, send: () => Promise<Sent>): Promise<ApiResult<Txn>> {
    return this.writeMany(
      [id],
      patch,
      async () => {
        const { result, row } = await send();
        return { result, rows: row ? new Map([[id, row]]) : null };
      },
      null,
    );
  }

  /**
   * [write] for one request that touches several rows (a bulk change, its Undo). [send] returns the server's rows when
   * it has them; when it doesn't ([rows] null) but succeeded, each row's confirmed copy is [confirm] applied to its last
   * confirmed one. With [refetch] (or without rows), every list refetches once all writes have settled.
   */
  private async writeMany<R>(
    ids: readonly string[],
    patch: (t: Txn) => Txn,
    send: () => Promise<{ result: ApiResult<R>; rows: ReadonlyMap<string, Txn> | null }>,
    confirm: ((t: Txn) => Txn) | null,
    refetch = false,
  ): Promise<ApiResult<R>> {
    const unique = [...new Set(ids)];
    const bursts = unique.map((id) => {
      let burst = this.bursts.get(id);
      if (!burst) {
        burst = { pending: 0, base: undefined, confirmed: null, failed: false, touched: [] };
        this.bursts.set(id, burst);
      }
      burst.pending++;
      return [id, burst] as const;
    });
    const many = unique.length > 1;
    // Optimistic at once (not behind earlier writes to these rows); only the request waits its turn.
    await Promise.all([
      this.qc.cancelQueries({ queryKey: txKeys.lists }),
      ...(many ? [this.qc.cancelQueries({ queryKey: ["transaction"] })] : unique.map((id) => this.qc.cancelQueries({ queryKey: txKeys.one(id) }))),
      this.qc.cancelQueries({ queryKey: txKeys.reviewQueue }),
    ]);
    notifyManager.batch(() => {
      for (const [id, burst] of bursts) {
        const before = findCached(this.qc, id);
        if (burst.base === undefined) burst.base = before ?? null;
        if (before) burst.touched.push(...applyRow(this.qc, patch(before)));
      }
    });
    const { result, rows } = await this.queue.runAll(unique, send);
    // A bulk change sends no rows, and rows it (or its Undo) changed may join or leave lists: refetch them when idle.
    if (result.ok && (refetch || !rows)) this.refetchRows = true;
    notifyManager.batch(() => {
      // Last patched first: a removed row's index was taken after the earlier rows left, so they go back in reverse.
      for (const [id, burst] of [...bursts].reverse()) {
        const row = rows?.get(id);
        if (row) burst.confirmed = row;
        else if (result.ok && confirm) {
          const last = burst.confirmed ?? burst.base;
          if (last) burst.confirmed = confirm(last);
        }
        if (!result.ok) burst.failed = true;
        if (--burst.pending === 0) {
          this.bursts.delete(id);
          this.reconcile(burst);
        }
      }
    });
    if (this.queue.idle) {
      // Freshness map: totals, Overview, budgets and bills (a labeled payment fills its card) move with any
      // transaction write; rows are already the server's (unless a bulk change didn't send them).
      const keys: (readonly unknown[])[] = [txKeys.summaries, ["overview"], ["budgets"], ["bills"]];
      if (this.refetchRows) keys.push(txKeys.lists, ["transaction"], txKeys.reviewQueue);
      this.refetchRows = false;
      for (const key of keys) void this.qc.invalidateQueries({ queryKey: key });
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
