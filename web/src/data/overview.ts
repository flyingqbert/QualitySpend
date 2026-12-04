"use client";

import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { call, unwrap, type ApiResult } from "@/api/client";
import type { AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { setupKeys } from "./transactions";

export type Overview = components["schemas"]["OverviewDto"];
export type Retirement = components["schemas"]["RetirementDto"];
export type SyncTotals = { added: number; modified: number; removed: number };

/** Query keys mirror the shared repositories (PLAN §7). */
export const overviewKeys = {
  all: ["overview"] as const,
  month: (month: string) => ["overview", month] as const,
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

/** `GET /v1/retirement`: the plan and the server's projection (the Overview card; not tied to a month). */
export function useRetirement() {
  const api = useApi();
  return useQuery({ queryKey: overviewKeys.retirement, queryFn: ({ signal }) => unwrap(api.GET("/v1/retirement", { signal })) });
}

/**
 * Sync now (Android's pull to refresh, shared `ConnectionsRepository.syncAll`): every connected bank, one after the
 * other; a bank that needs re-auth shows on its row, not as an error. Then everything a sync can change refetches
 * (PLAN §7 freshness map: all but `me`, `devices` and `retirement`).
 */
export function useSyncAll() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<SyncTotals, AppError>({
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
        predicate: (q) => !["me", "devices", "retirement"].includes(String(q.queryKey[0])),
      }),
  });
}

/**
 * Syncs each connected bank in turn and adds up what came in. A bank that needs re-auth isn't an error (its row says
 * so); any other failure (offline, server) is, even when a re-auth answer came first.
 */
export async function syncConnections(
  connections: readonly { id: string; status: string }[],
  syncOne: (id: string) => Promise<ApiResult<SyncTotals>>,
): Promise<SyncTotals> {
  const total: SyncTotals = { added: 0, modified: 0, removed: 0 };
  let failure: AppError | null = null;
  for (const c of connections.filter((c) => c.status === "connected")) {
    const r = await syncOne(c.id);
    if (r.ok) {
      total.added += r.value.added;
      total.modified += r.value.modified;
      total.removed += r.value.removed;
    } else if (!failure && r.error.kind !== "needs_reauth") failure = r.error;
  }
  if (failure) throw failure;
  return total;
}
