"use client";

import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { call, unwrap, type ApiResult } from "@/api/client";
import type { AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { setupKeys } from "./transactions";

export type Overview = components["schemas"]["OverviewDto"];
export type Retirement = components["schemas"]["RetirementDto"];
/** One bank's (or every bank's) Sync now totals. `refreshing`: the server also asked Plaid to check the bank (ORed across banks). */
export type SyncTotals = { added: number; modified: number; removed: number; refreshing?: boolean };

/** Query keys mirror the shared repositories (PLAN §7). */
export const overviewKeys = {
  all: ["overview"] as const,
  month: (month: string) => ["overview", month] as const,
  /** Under `['overview']`: each month equals its Overview total, so whatever refetches Overview refetches the years. */
  year: (year: number) => ["overview", "year", year] as const,
  retirement: ["retirement"] as const,
};

/**
 * `GET /v1/overview?month=`: the month's budget, review count and first rows, connections and the Saving card, in one
 * call. Switching months keeps the last month on screen until the new one arrives (no skeleton flash).
 */
export function useOverview(month: string) {
  const api = useApi();
  return useQuery({
    queryKey: overviewKeys.month(month),
    queryFn: ({ signal }) => unwrap(api.GET("/v1/overview", { params: { query: { month } }, signal })),
    placeholderData: keepPreviousData,
  });
}

/** `GET /v1/spending/years/{year}` (shared `OverviewRepository.spendingYear`): what each month of a calendar year spent. */
export function useSpendingYear(year: number) {
  const api = useApi();
  return useQuery({
    queryKey: overviewKeys.year(year),
    queryFn: ({ signal }) => unwrap(api.GET("/v1/spending/years/{year}", { params: { path: { year } }, signal })),
  });
}

/** `GET /v1/retirement`: the plan and the server's projection (the Overview card; not tied to a month). */
export function useRetirement() {
  const api = useApi();
  return useQuery({ queryKey: overviewKeys.retirement, queryFn: ({ signal }) => unwrap(api.GET("/v1/retirement", { signal })) });
}

/**
 * Sync now (Android's pull to refresh, shared `ConnectionsRepository.syncAll`): every bank but those needing re-auth,
 * one after the other; a bank that needs re-auth shows on its row, not as an error. One bank failing keeps the others'
 * totals (`SyncOutcome`). Then everything a sync can change refetches
 * (PLAN §7 freshness map: all but `me` and `devices`; retirement balances sync from linked accounts).
 */
/** Every Sync now across all banks in flight (`useIsMutating`): Accounts' banks summary says "syncing…". */
export const SYNC_ALL_KEY = ["connections", "syncAll"] as const;

export function useSyncAll() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<SyncOutcome, AppError>({
    mutationKey: SYNC_ALL_KEY,
    mutationFn: async () => {
      const connections = await qc.fetchQuery({
        queryKey: setupKeys.connections,
        queryFn: ({ signal }) => unwrap(api.GET("/v1/connections", { signal })),
        staleTime: 30_000,
      });
      return syncConnections(connections, (id) => call(api.POST("/v1/connections/{id}/sync", { params: { path: { id } } })));
    },
    onSettled: () =>
      qc.invalidateQueries({
        predicate: (q) => !["me", "devices"].includes(String(q.queryKey[0])),
      }),
  });
}

/** One bank in a Sync now run: its id, status and what its row is called (`connectionTitle`). */
export type SyncConnection = {
  id: string;
  status: string;
  institutionName: string | null;
  accounts: readonly { name: string; mask?: string | null }[];
};

/** What Sync now did: the totals from the banks that synced, which ones did, which failed (and why), which need re-auth. */
export type SyncOutcome = {
  totals: SyncTotals;
  synced: SyncConnection[];
  failed: { connection: SyncConnection; error: AppError }[];
  /** Skipped (already `needs_reauth`) or answered `needs_reauth` now. */
  reauth: SyncConnection[];
};

/**
 * Syncs every bank in turn except one known to need re-auth (its row says so), and adds up what came in. A status
 * this client doesn't know is still tried: the server answers for it rather than the bank being skipped silently.
 * A re-auth answer isn't a failure. When some banks synced and others failed, the totals are kept and the failures
 * listed (`overviewSyncOutcome`, from `:shared` `OverviewDisplay.syncOutcome`, words them); when none synced and one failed, the first failure is thrown.
 */
export async function syncConnections<C extends SyncConnection>(
  connections: readonly C[],
  syncOne: (id: string) => Promise<ApiResult<SyncTotals>>,
): Promise<SyncOutcome> {
  const totals: SyncTotals = { added: 0, modified: 0, removed: 0, refreshing: false };
  const synced: SyncConnection[] = [];
  const failed: SyncOutcome["failed"] = [];
  const reauth: SyncConnection[] = [];
  for (const c of connections) {
    if (c.status === "needs_reauth") {
      reauth.push(c);
      continue;
    }
    const r = await syncOne(c.id);
    if (r.ok) {
      totals.added += r.value.added;
      totals.modified += r.value.modified;
      totals.removed += r.value.removed;
      totals.refreshing = totals.refreshing || (r.value.refreshing ?? false);
      synced.push(c);
    } else if (r.error.kind === "needs_reauth") reauth.push(c);
    else failed.push({ connection: c, error: r.error });
  }
  if (synced.length === 0 && failed.length > 0) throw failed[0]!.error;
  return { totals, synced, failed, reauth };
}
