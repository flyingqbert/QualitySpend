"use client";

import { useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { upcomingIsFresh } from "@/display";
import { SerialWriter } from "./serialWriter";
import { localToday, useLocalToday } from "./today";
import { txKeys } from "./txnCache";

export type UpcomingList = components["schemas"]["UpcomingListDto"];
export type UpcomingItem = components["schemas"]["UpcomingItemDto"];

/**
 * Query keys (shared `UpcomingRepository`). Under `['overview']`: whatever refetches Overview (a sync, a label or
 * category change, Run all rules) refetches Upcoming too, as the shared repository reloads on every data change.
 */
export const upcomingKeys = {
  list: ["overview", "upcoming"] as const,
  charges: (id: string) => ["overview", "upcoming", "charges", id] as const,
};

/**
 * `GET /v1/upcoming?today=` for this browser's date. The answer echoes the `today` the server used; once the local date
 * moves past it (midnight, or the tab coming back the next morning) the list is stale and refetches at once (plan §2.6).
 * Until a refetch succeeds the list stays cached, and the card and screen show it without relative words or totals
 * (`upcomingCard` / `upcomingScreen`). Returns the query and the local date the views compare against.
 */
export function useUpcoming(enabled = true) {
  const writer = useUpcomingWriter();
  const today = useLocalToday();
  const query = useQuery({
    queryKey: upcomingKeys.list,
    queryFn: ({ signal }) => writer.fetch(signal),
    enabled,
  });
  const stale = query.data ? !upcomingIsFresh(query.data, today) : false;
  const { refetch } = query;
  // Once per date change (or a list that arrives stale): a server that keeps answering another day isn't asked again.
  useEffect(() => {
    if (enabled && stale) void refetch();
  }, [enabled, stale, today, refetch]);
  return { query, today };
}

/** `GET /v1/upcoming/{id}/charges`: the series' newest charges (up to 6), fetched when its sheet opens; not cached long. */
export function useUpcomingCharges(id: string | null) {
  const api = useApi();
  return useQuery({
    queryKey: upcomingKeys.charges(id ?? ""),
    queryFn: ({ signal }) => unwrap(api.GET("/v1/upcoming/{id}/charges", { params: { path: { id: id! }, query: { today: localToday() } }, signal })),
    enabled: id !== null,
    staleTime: 0,
  });
}

const writers = new WeakMap<QueryClient, UpcomingWriter>();

/**
 * The Upcoming writer for this query cache: one per cache, so its hidden rows and its write order outlive the page that
 * started them (an Undo after leaving Upcoming) and a new API client (a refreshed session) only swaps its `api`.
 */
export function useUpcomingWriter(): UpcomingWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w) {
    w = new UpcomingWriter(api, qc);
    writers.set(qc, w);
  } else w.api = api;
  return w;
}

const byMerchant = (a: { merchant: string }, b: { merchant: string }) => {
  const x = a.merchant.toLowerCase();
  const y = b.merchant.toLowerCase();
  return x < y ? -1 : x > y ? 1 : 0;
};
const insertAt = <T,>(list: readonly T[], index: number, item: T): T[] => {
  const out = [...list];
  out.splice(Math.max(0, Math.min(index, out.length)), 0, item);
  return out;
};

/**
 * Mirrors the shared `UpcomingRepositoryImpl` for the web cache. "Not recurring" hides the row at once (it moves to the
 * hidden list) and "Undo" / "Bring back" put it back where it was; each rolls back if the server says no. Writes go out
 * one at a time, in order, so an Undo tapped while its dismiss is in flight can't reach the server first. A list fetched
 * while a write was under way is dropped (it may predate the write); once the writes have landed the list refetches
 * for the server's card rows and total. Results are `ApiResult`s; the screen shows `error.message`.
 */
export class UpcomingWriter {
  private edits = 0;
  private refetch = false;
  /** Rows hidden from this tab and where they sat, so Undo puts them back in place before the refetch. */
  private readonly hiddenRows = new Map<string, { index: number; item: UpcomingItem }>();
  private readonly writes = new SerialWriter(() => {
    if (!this.refetch) return;
    this.refetch = false;
    void this.qc.invalidateQueries({ queryKey: upcomingKeys.list, exact: true });
  });

  constructor(
    public api: Api,
    private readonly qc: QueryClient,
  ) {}

  /** The list's query function: a list that started before a write (or arrives while one is in flight) keeps the cache. */
  async fetch(signal?: AbortSignal): Promise<UpcomingList> {
    const edit = this.edits;
    const list = await unwrap(this.api.GET("/v1/upcoming", { params: { query: { today: localToday() } }, signal }));
    const cached = this.qc.getQueryData<UpcomingList>(upcomingKeys.list);
    if (cached && (edit !== this.edits || this.writes.inFlight > 0)) {
      // The writes refetch when they land; if they already have, ask again now.
      this.refetch = true;
      if (this.writes.inFlight === 0) setTimeout(() => this.writes.settled(), 0);
      return cached;
    }
    return list;
  }

  private put(f: (l: UpcomingList) => UpcomingList) {
    this.qc.setQueryData<UpcomingList>(upcomingKeys.list, (l) => (l ? f(l) : l));
  }

  /** "Not recurring": the row leaves the list (and joins the hidden ones) now; back in place if the server says no. */
  async dismiss(id: string): Promise<ApiResult<unknown>> {
    const before = this.qc.getQueryData<UpcomingList>(upcomingKeys.list);
    const index = before?.items.findIndex((i) => i.id === id) ?? -1;
    const row = index >= 0 ? before!.items[index]! : null;
    this.edits++;
    if (row) {
      this.hiddenRows.set(id, { index, item: row });
      this.put((l) => ({
        ...l,
        items: l.items.filter((i) => i.id !== id),
        dismissed: [...l.dismissed.filter((d) => d.id !== id), { id, merchant: row.merchant }].sort(byMerchant),
      }));
    }
    const r = await this.writes.run(() => call(this.api.POST("/v1/upcoming/{id}/dismiss", { params: { path: { id } } })));
    if (r.ok) this.refetch = true;
    else {
      if (row) {
        this.hiddenRows.delete(id);
        this.put((l) => (l.items.some((i) => i.id === id) ? l : { ...l, items: insertAt(l.items, index, row), dismissed: l.dismissed.filter((d) => d.id !== id) }));
      }
      // A stale id (404): the series was re-keyed or is gone; the fresh list shows what's there now.
      if (r.error.kind === "not_found") this.refetch = true;
    }
    this.writes.settled();
    return r;
  }

  /** Undo and "Bring back": the merchant leaves the hidden list now (a row hidden here goes back in place). */
  async restore(id: string): Promise<ApiResult<unknown>> {
    const before = this.qc.getQueryData<UpcomingList>(upcomingKeys.list);
    const wasDismissed = before?.dismissed.find((d) => d.id === id) ?? null;
    const hidden = this.hiddenRows.get(id) ?? null;
    this.edits++;
    this.put((l) => ({
      ...l,
      items: hidden && !l.items.some((i) => i.id === id) ? insertAt(l.items, hidden.index, hidden.item) : l.items,
      dismissed: l.dismissed.filter((d) => d.id !== id),
    }));
    const r = await this.writes.run(() => call(this.api.POST("/v1/upcoming/{id}/restore", { params: { path: { id } } })));
    if (r.ok) {
      this.hiddenRows.delete(id);
      this.refetch = true;
      // Restoring labels the charges that came while it was hidden.
      for (const key of [txKeys.all, ["transaction"]]) void this.qc.invalidateQueries({ queryKey: key });
    } else {
      this.put((l) => ({
        ...l,
        items: hidden ? l.items.filter((i) => i.id !== id) : l.items,
        dismissed: wasDismissed && !l.dismissed.some((d) => d.id === id) ? [...l.dismissed, wasDismissed].sort(byMerchant) : l.dismissed,
      }));
      if (r.error.kind === "not_found") this.refetch = true;
    }
    this.writes.settled();
    return r;
  }
}
