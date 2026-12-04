"use client";

import { useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api } from "@/api/client";
import type { AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { setupKeys } from "./transactions";
import { WriteQueue } from "./writeQueue";
import type { SyncTotals } from "./overview";

export type Connection = components["schemas"]["ConnectionDto"];
export type Account = components["schemas"]["AccountDto"];
export type AccountUpdate = components["schemas"]["AccountUpdate"];
export type LinkedAccount = components["schemas"]["LinkedAccountDto"];

/**
 * Linked banks and their accounts (shared `ConnectionsRepository`): `GET /v1/connections`, Sync now per bank, the
 * account switches and credit limit (`PATCH /v1/accounts/{id}`), and the Plaid calls behind Link and Fix.
 */

/** PLAN §7 freshness map: a sync (or a link) can change everything but who's signed in, devices and Retirement. */
export function invalidateAfterSync(qc: QueryClient) {
  return qc.invalidateQueries({ predicate: (q) => !["me", "devices", "retirement"].includes(String(q.queryKey[0])) });
}

/** The card that needs action first, then the server's order (oldest link first), as Android. */
export function sortConnections(list: readonly Connection[]): Connection[] {
  return [...list].sort((a, b) => Number(b.status === "needs_reauth") - Number(a.status === "needs_reauth"));
}

export function useConnections() {
  const api = useApi();
  return useQuery({
    queryKey: setupKeys.connections,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/connections", { signal })),
  });
}

function patchConnections(qc: QueryClient, f: (list: Connection[]) => Connection[]) {
  qc.setQueryData<Connection[]>(setupKeys.connections, (list) => (list ? f(list) : list));
}

function patchAccount(qc: QueryClient, id: string, f: (a: Account) => Account) {
  patchConnections(qc, (list) => list.map((c) => (c.accounts.some((a) => a.id === id) ? { ...c, accounts: c.accounts.map((a) => (a.id === id ? f(a) : a)) } : c)));
}

/**
 * Sync now for one bank (`POST /v1/connections/{id}/sync`). A `needs_reauth` answer flips its card to Fix at once;
 * then everything a sync can change refetches.
 */
export function useSyncConnection() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<SyncTotals, AppError, string>({
    mutationFn: (id) => unwrap(api.POST("/v1/connections/{id}/sync", { params: { path: { id } } })),
    onError: (error, id) => {
      if (error.kind === "needs_reauth") patchConnections(qc, (list) => list.map((c) => (c.id === id ? { ...c, status: "needs_reauth" } : c)));
    },
    onSettled: () => invalidateAfterSync(qc),
  });
}

const accountWrites = new WriteQueue();
const latestWrite = new Map<string, number>();
let writeSeq = 0;

/**
 * One account's settings (`PATCH /v1/accounts/{id}`): Show in QualitySpend, Count in Overview & budgets, or the typed
 * credit limit. Optimistic, serialized per account; a failure puts back the fields this write changed (only when no
 * newer write touched the account, else it refetches). Shown / counted changes what every list and total includes, so
 * those refetch; a credit limit only changes the card.
 */
export function useUpdateAccount() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<Account, AppError, { id: string; update: AccountUpdate }, { before: Account | null; seq: number }>({
    mutationFn: ({ id, update }) => accountWrites.run(id, () => unwrap(api.PATCH("/v1/accounts/{id}", { params: { path: { id } }, body: update }))),
    onMutate: async ({ id, update }) => {
      await qc.cancelQueries({ queryKey: setupKeys.connections });
      const before = qc.getQueryData<Connection[]>(setupKeys.connections)?.flatMap((c) => c.accounts).find((a) => a.id === id) ?? null;
      const seq = ++writeSeq;
      latestWrite.set(id, seq);
      patchAccount(qc, id, (a) => applyUpdate(a, update));
      return { before, seq };
    },
    onError: (_e, { id, update }, ctx) => {
      if (ctx?.before && latestWrite.get(id) === ctx.seq) patchAccount(qc, id, (a) => revertUpdate(a, update, ctx.before!));
      else void qc.invalidateQueries({ queryKey: setupKeys.connections });
    },
    onSuccess: (account, { id }, ctx) => {
      if (latestWrite.get(id) === ctx.seq) patchAccount(qc, id, () => account);
    },
    onSettled: (_a, _e, { update }) => {
      if (update.shown != null || update.inOverview != null) {
        return qc.invalidateQueries({ predicate: (q) => !["me", "devices", "retirement"].includes(String(q.queryKey[0])) });
      }
      return undefined;
    },
  });
}

/** What the server will say after [update], so the switch moves at once. */
export function applyUpdate(a: Account, u: AccountUpdate): Account {
  return {
    ...a,
    ...(u.shown != null ? { shown: u.shown } : {}),
    ...(u.inOverview != null ? { inOverview: u.inOverview } : {}),
    ...(u.creditLimitCents != null ? { manualCreditLimitCents: u.creditLimitCents } : {}),
    ...(u.clearCreditLimit ? { manualCreditLimitCents: null } : {}),
  };
}

/** The inverse of [applyUpdate]: only the fields [u] set go back to [before]'s. */
export function revertUpdate(a: Account, u: AccountUpdate, before: Account): Account {
  return {
    ...a,
    ...(u.shown != null ? { shown: before.shown } : {}),
    ...(u.inOverview != null ? { inOverview: before.inOverview } : {}),
    ...(u.creditLimitCents != null || u.clearCreditLimit ? { manualCreditLimitCents: before.manualCreditLimitCents } : {}),
  };
}

// ---------- Plaid (the browser only ever holds a short-lived link_token and Link's public_token) ----------

/** `POST /v1/plaid/link-token` for the web: the server adds its own OAuth redirect URI; [itemId] = Fix (update mode). */
export const createLinkToken = (api: Api, itemId: string | null) =>
  call(api.POST("/v1/plaid/link-token", { body: { itemId, platform: "web" } }));

/** Finish a new link: the server exchanges [publicToken] with Plaid and keeps the access token. */
export const exchangePublicToken = (
  api: Api,
  body: { publicToken: string; institutionId: string | null; institutionName: string | null; accounts: LinkedAccount[] },
) => call(api.POST("/v1/plaid/exchange", { body }));

/** After Link's update mode succeeded: the server clears needs re-auth and syncs. */
export const reauthComplete = (api: Api, itemId: string) => call(api.POST("/v1/connections/{id}/reauth-complete", { params: { path: { id: itemId } } }));
