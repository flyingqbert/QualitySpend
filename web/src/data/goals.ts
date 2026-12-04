"use client";

import { keepPreviousData, useInfiniteQuery, useQuery, useQueryClient, type InfiniteData, type QueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import { fromCode } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { goalChangesFrom, goalCreateBody, type GoalDraft } from "@/display/goals";
import { setupKeys } from "./transactions";
import { txKeys } from "./txnCache";
import { WriteQueue } from "./writeQueue";

export type Goal = components["schemas"]["SavingsGoalDto"];
export type GoalEntry = components["schemas"]["SavingsEntryDto"];
export type PaycheckCandidate = components["schemas"]["PaycheckCandidateDto"];
type EntryPage = components["schemas"]["SavingsEntryPage"];
export type EntryPages = InfiniteData<EntryPage, string | null>;
type PreviewBody = components["schemas"]["GoalPreviewRequest"];

/** Query keys (PLAN §7): `['goals']`, `['goal', id, 'entries']` (infinite). */
export const goalKeys = {
  all: ["goals"] as const,
  entries: (id: string) => ["goal", id, "entries"] as const,
  paychecks: (accountId: string) => ["goals", "paychecks", accountId] as const,
  preview: (body: PreviewBody) => ["goals", "preview", body] as const,
};

/** Ledger lines per page (shared `ENTRIES_PAGE_SIZE`). */
export const ENTRIES_PAGE_SIZE = 50;

/** Every goal (active, reached, completed and paid), in the server's order, with its `derived` values. */
export function useGoals() {
  const api = useApi();
  return useQuery({ queryKey: goalKeys.all, queryFn: ({ signal }) => unwrap(api.GET("/v1/goals", { signal })) });
}

/** A goal's ledger, newest first, a page at a time (the server's cursor). */
export function useGoalEntries(id: string | null) {
  const api = useApi();
  return useInfiniteQuery({
    queryKey: goalKeys.entries(id ?? ""),
    enabled: id !== null,
    initialPageParam: null as string | null,
    queryFn: ({ pageParam, signal }): Promise<EntryPage> =>
      unwrap(
        api.GET("/v1/goals/{id}/entries", {
          params: { path: { id: id! }, query: { limit: ENTRIES_PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) } },
          signal,
        }),
      ),
    getNextPageParam: (last) => last.nextCursor,
  });
}

/** "Pick a paycheck": repeating deposits into [accountId] (loaded when the picker opens). */
export function usePaycheckCandidates(accountId: string | null) {
  const api = useApi();
  return useQuery({
    queryKey: goalKeys.paychecks(accountId ?? ""),
    enabled: accountId !== null,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/goals/paycheck-candidates", { params: { query: { accountId: accountId! } }, signal })),
    staleTime: 0,
  });
}

/** How long typing settles before the editor asks for a preview (PLAN §9: previews are debounced). */
export const PREVIEW_DEBOUNCE_MS = 300;

/** The preview request for what's typed: the draft, plus the goal being edited (its ledger and schedule). */
export function previewBody(draft: GoalDraft, goalId: string | null): PreviewBody {
  return {
    goalId,
    goalCents: draft.goalCents,
    accountId: draft.accountId,
    contributionCents: draft.autoSave ? draft.contributionCents : 0,
    schedule: draft.paycheck ? "paycheck" : "day_of_month",
    scheduleDay: draft.scheduleDay,
    paycheckPayer: draft.paycheck?.payer ?? null,
    paycheckEvery: draft.paycheck?.every ?? 1,
    autoIncrease: draft.increase,
    autoSave: draft.autoSave,
  };
}

/**
 * `POST /v1/goals/preview` (gap 4): what the server would do with the typed goal (next contribution, increase,
 * projection), debounced; null while nothing valid is typed. The last answer stays while the next one loads.
 */
export function useGoalPreview(body: PreviewBody | null) {
  const api = useApi();
  const [settled, setSettled] = useState(body);
  const key = JSON.stringify(body);
  useEffect(() => {
    const t = setTimeout(() => setSettled(body), PREVIEW_DEBOUNCE_MS);
    return () => clearTimeout(t);
    // The key is the body's content: a new object with the same fields doesn't restart the wait.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  const query = useQuery({
    queryKey: goalKeys.preview(settled ?? ({} as PreviewBody)),
    enabled: settled !== null,
    queryFn: ({ signal }) => unwrap(api.POST("/v1/goals/preview", { body: settled!, signal })),
    placeholderData: keepPreviousData,
    retry: false,
    staleTime: 60_000,
  });
  return body === null ? null : (query.data?.derived ?? null);
}

const writers = new WeakMap<QueryClient, GoalWriter>();

/** The goal writer for this query cache. */
export function useGoalWriter(): GoalWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w || w.api !== api) {
    w = new GoalWriter(api, qc);
    writers.set(qc, w);
  }
  return w;
}

const notFound = <T>(): ApiResult<T> => ({ ok: false, error: fromCode(404, "not_found", null) });

/**
 * Mirrors the shared `GoalsRepository` for the web cache. Status, pause, delete and removing a history line show at
 * once and go back if the server says no (only when no newer write has changed that goal since); writes to a goal go
 * out one at a time, in order. Amounts are the server's: money added or taken out, and what a goal holds after paying,
 * show when the server answers (the dialog waits, as Android's sheet does), never worked out here (no-money-math).
 * Once a goal's writes have landed, goals, Overview (Saving card) and accounts (set aside, Free to spend) refetch.
 */
export class GoalWriter {
  private queue = new WriteQueue();
  /** The newest write per goal, so an older write's rollback can't undo a newer one. */
  private latest = new Map<string, number>();
  private seq = 0;

  constructor(
    readonly api: Api,
    private readonly qc: QueryClient,
  ) {}

  goal(id: string): Goal | undefined {
    return this.qc.getQueryData<Goal[]>(goalKeys.all)?.find((g) => g.id === id);
  }

  private set(f: (list: Goal[]) => Goal[]) {
    this.qc.setQueryData<Goal[]>(goalKeys.all, (list) => (list ? f(list) : list));
  }

  /** The server's copy of a goal. */
  replace(g: Goal) {
    this.set((list) => (list.some((x) => x.id === g.id) ? list.map((x) => (x.id === g.id ? g : x)) : [...list, g]));
  }

  private settled(id: string, extra: readonly (readonly unknown[])[] = []) {
    if (!this.queue.idle) return;
    for (const key of [goalKeys.all, ["overview"], setupKeys.connections, goalKeys.entries(id), ...extra]) void this.qc.invalidateQueries({ queryKey: key });
  }

  /** One optimistic edit of goal [id]: [patch] at once, [send] in turn; back to how it was if it fails and nothing newer touched it. */
  private async edit(id: string, patch: (g: Goal) => Goal, send: () => Promise<ApiResult<Goal>>): Promise<ApiResult<Goal>> {
    const before = this.goal(id);
    if (!before) return notFound();
    const mine = ++this.seq;
    this.latest.set(id, mine);
    const optimistic = patch(before);
    this.replace(optimistic);
    await this.qc.cancelQueries({ queryKey: goalKeys.all });
    this.replace(optimistic);
    const r = await this.queue.run(id, send);
    if (this.latest.get(id) === mine) {
      if (r.ok) this.replace(r.value);
      else this.replace(before);
    }
    this.settled(id);
    return r;
  }

  /** New goal (not optimistic: the server picks the id and the order). */
  async create(draft: GoalDraft): Promise<ApiResult<Goal>> {
    const body = goalCreateBody(draft);
    if (!body) return { ok: false, error: fromCode(400, "bad_request", "Pick an account.") };
    const r = await call(this.api.POST("/v1/goals", { body }));
    if (r.ok) this.replace(r.value);
    this.settled(r.ok ? r.value.id : "");
    return r;
  }

  /** Saves an edit: only what changed (shared `changesFrom`); nothing changed is a no-op. The editor waits for it. */
  async update(id: string, draft: GoalDraft): Promise<ApiResult<Goal>> {
    const before = this.goal(id);
    if (!before) return notFound();
    const body = goalChangesFrom(draft, before);
    if (Object.keys(body).length === 0) return { ok: true, value: before };
    const r = await this.queue.run(id, () => call(this.api.PATCH("/v1/goals/{id}", { params: { path: { id } }, body })));
    if (r.ok) this.replace(r.value);
    this.settled(id);
    return r;
  }

  /** Mark complete (`completed`), Reopen (`active`), or "Take $150 out" after paying (`paid`). */
  setStatus(id: string, status: "active" | "completed" | "paid"): Promise<ApiResult<Goal>> {
    return this.edit(
      id,
      (g) => (status === "active" && (g.status === "active" || g.status === "reached") ? g : { ...g, status }),
      () => call(this.api.PATCH("/v1/goals/{id}", { params: { path: { id } }, body: { status } })),
    );
  }

  /** "Pause saving" / "Resume saving" (only a goal saving on its own). */
  setPaused(id: string, paused: boolean): Promise<ApiResult<Goal>> {
    const g = this.goal(id);
    if (g && !g.derived?.canPause) return Promise.resolve({ ok: false, error: fromCode(400, "bad_request", "Only a goal that's saving on its own can be paused.") });
    return this.edit(
      id,
      (x) => ({ ...x, paused }),
      () => call(this.api.PATCH("/v1/goals/{id}", { params: { path: { id } }, body: { paused } })),
    );
  }

  /** Delete (optimistic: it leaves the list at once and comes back where it was if the server says no). */
  async delete(id: string): Promise<ApiResult<null>> {
    const list = this.qc.getQueryData<Goal[]>(goalKeys.all) ?? [];
    const index = list.findIndex((g) => g.id === id);
    const before = list[index];
    if (!before) return notFound();
    await this.qc.cancelQueries({ queryKey: goalKeys.all });
    this.set((l) => l.filter((g) => g.id !== id));
    const r = await this.queue.run(id, () => call(this.api.DELETE("/v1/goals/{id}", { params: { path: { id } } })));
    if (!r.ok) this.set((l) => (l.some((g) => g.id === id) ? l : [...l.slice(0, index), before, ...l.slice(index)]));
    // Its ledger went with it: purchases paid from it count in budgets again.
    this.settled(id, r.ok ? [txKeys.all, ["transaction"], txKeys.reviewQueue, ["budgets"]] : []);
    return r.ok ? { ok: true, value: null } : r;
  }

  /** Add money (`one_time`) or take money out (`withdrawal`). The goal and its new line are the server's. */
  async addEntry(id: string, kind: "one_time" | "withdrawal", amountCents: number, note: string): Promise<ApiResult<GoalEntry>> {
    const clean = note.trim() || null;
    const r = await this.queue.run(id, () => call(this.api.POST("/v1/goals/{id}/entries", { params: { path: { id } }, body: { kind, amountCents, note: clean } })));
    if (r.ok) {
      this.replace(r.value.goal);
      this.patchEntries(id, (pages) => insertNewest(pages, r.value.entry));
    }
    this.settled(id);
    return r.ok ? { ok: true, value: r.value.entry } : r;
  }

  /** Removes one history line (optimistic: it leaves the list at once and comes back where it was on failure). */
  async removeEntry(id: string, entry: GoalEntry): Promise<ApiResult<Goal>> {
    let at: { page: number; index: number } | null = null;
    await this.qc.cancelQueries({ queryKey: goalKeys.entries(id) });
    this.patchEntries(id, (pages) => {
      const page = pages.pages.findIndex((p) => p.items.some((e) => e.id === entry.id));
      if (page < 0) return pages;
      at = { page, index: pages.pages[page]!.items.findIndex((e) => e.id === entry.id) };
      return { ...pages, pages: pages.pages.map((p, i) => (i === page ? { ...p, items: p.items.filter((e) => e.id !== entry.id) } : p)) };
    });
    const r = await this.queue.run(id, () => call(this.api.DELETE("/v1/goals/{id}/entries/{entryId}", { params: { path: { id, entryId: entry.id } } })));
    if (r.ok) this.replace(r.value);
    else if (at) {
      const { page, index } = at;
      this.patchEntries(id, (pages) =>
        pages.pages.some((p) => p.items.some((e) => e.id === entry.id))
          ? pages
          : { ...pages, pages: pages.pages.map((p, i) => (i === page ? { ...p, items: [...p.items.slice(0, index), entry, ...p.items.slice(index)] } : p)) },
      );
    }
    // A removed "Paid" line puts its purchase back in budgets.
    this.settled(id, r.ok && entry.transactionId ? [txKeys.all, ["transaction"], ["budgets"]] : []);
    return r;
  }

  /** Undo removing a history line. */
  async restoreEntry(id: string, entry: GoalEntry): Promise<ApiResult<GoalEntry>> {
    const r = await this.queue.run(id, () => call(this.api.POST("/v1/goals/{id}/entries/{entryId}/restore", { params: { path: { id, entryId: entry.id } } })));
    if (r.ok) {
      this.replace(r.value.goal);
      this.patchEntries(id, (pages) => insertNewest(pages, r.value.entry));
    }
    this.settled(id, r.ok && entry.transactionId ? [txKeys.all, ["transaction"], ["budgets"]] : []);
    return r.ok ? { ok: true, value: r.value.entry } : r;
  }

  /** After "Paid from savings" (or undoing it): the goal as the server left it, and its ledger reloads. */
  paid(goal: Goal) {
    this.replace(goal);
    this.settled(goal.id);
  }

  private patchEntries(id: string, f: (pages: EntryPages) => EntryPages) {
    this.qc.setQueryData<EntryPages>(goalKeys.entries(id), (pages) => (pages ? f(pages) : pages));
  }
}

/** [entry] in its place in the first page (newest first by date, then when it was made), once. */
function insertNewest(pages: EntryPages, entry: GoalEntry): EntryPages {
  if (pages.pages.some((p) => p.items.some((e) => e.id === entry.id)) || pages.pages.length === 0) return pages;
  const [first, ...rest] = pages.pages;
  const items = [...first!.items, entry].sort((a, b) => (a.onDate !== b.onDate ? (a.onDate < b.onDate ? 1 : -1) : a.createdAt < b.createdAt ? 1 : a.createdAt > b.createdAt ? -1 : 0));
  return { ...pages, pages: [{ ...first!, items }, ...rest] };
}
