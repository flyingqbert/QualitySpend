"use client";

import { useCallback } from "react";
import { useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api } from "@/api/client";
import type { AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { setupKeys } from "./transactions";
import { LatestWinsSaves } from "./latestWins";
import { WriteQueue } from "./writeQueue";
import { AccountSettingsQueue, settingValuesOf, type AccountSettingResult, type AccountSettingSave, type AccountSettingValues } from "./accountSettingsQueue";
import type { SyncTotals } from "./overview";

export type Connection = components["schemas"]["ConnectionDto"];
export type Account = components["schemas"]["AccountDto"];
export type AccountUpdate = components["schemas"]["AccountUpdate"];
/** What [useUpdateAccount] may change: the switches. Alerts and the typed limit only go through [useQueueAccountSetting]. */
export type AccountSwitchUpdate = Pick<AccountUpdate, "shown" | "inOverview" | "pendingReversed">;
export type LinkedAccount = components["schemas"]["LinkedAccountDto"];
export type Plan529 = components["schemas"]["Plan529Dto"];

/**
 * Linked banks and their accounts (shared `ConnectionsRepository`): `GET /v1/connections`, Sync now per bank, the
 * account switches and credit limit (`PATCH /v1/accounts/{id}`), and the Plaid calls behind Link and Fix.
 */

/** PLAN §7 freshness map: a sync (or a link) can change everything but who's signed in and devices (Retirement too: balances sync from linked accounts). */
export function invalidateAfterSync(qc: QueryClient) {
  return qc.invalidateQueries({ predicate: (q) => !["me", "devices"].includes(String(q.queryKey[0])) });
}

/** The card that needs action first, then the server's order (oldest link first): `:shared` `AccountsDisplay.sortConnections`. */
export { sortConnections } from "@/display/accounts";

export function useConnections() {
  const api = useApi();
  const qc = useQueryClient();
  return useQuery({
    queryKey: setupKeys.connections,
    queryFn: async ({ signal }) => {
      const since = plan529Saves.stamp();
      const settingsSince = settingsSaves.stamp();
      const list = await unwrap(api.GET("/v1/connections", { signal }));
      return keepSettings(keepNewerPlans(list, qc.getQueryData<Connection[]>(setupKeys.connections), plan529Saves.kept(since)), settingsSaves.kept(settingsSince));
    },
  });
}

/** A refresh never overwrites a 529 plan saved (or rolled back) after it started: those accounts keep what's on screen. */
export function keepNewerPlans(list: Connection[], onScreen: readonly Connection[] | undefined, keep: ReadonlySet<string>): Connection[] {
  if (keep.size === 0 || !onScreen) return list;
  const shown = new Map(onScreen.flatMap((c) => c.accounts).map((a) => [a.id, a.plan529] as const));
  return list.map((c) => ({
    ...c,
    accounts: c.accounts.map((a) => (keep.has(a.id) && shown.has(a.id) ? { ...a, plan529: shown.get(a.id) ?? null } : a)),
  }));
}

/** A refresh never overwrites an alert or credit limit save that's pending (or showed values after it started). */
export function keepSettings(list: Connection[], keep: ReadonlyMap<string, AccountSettingValues>): Connection[] {
  if (keep.size === 0) return list;
  return list.map((c) => ({ ...c, accounts: c.accounts.map((a) => (keep.has(a.id) ? { ...a, ...keep.get(a.id)! } : a)) }));
}

function patchConnections(qc: QueryClient, f: (list: Connection[]) => Connection[]) {
  qc.setQueryData<Connection[]>(setupKeys.connections, (list) => (list ? f(list) : list));
}

function patchAccount(qc: QueryClient, id: string, f: (a: Account) => Account) {
  patchConnections(qc, (list) => list.map((c) => (c.accounts.some((a) => a.id === id) ? { ...c, accounts: c.accounts.map((a) => (a.id === id ? f(a) : a)) } : c)));
}

/** Every per-bank Sync now in flight (`useIsMutating`): the banks summary on Accounts says "syncing…". */
export const SYNC_CONNECTION_KEY = ["connections", "sync"] as const;

/**
 * Sync now for one bank (`POST /v1/connections/{id}/sync`). A `needs_reauth` answer flips its card to Fix at once;
 * then everything a sync can change refetches.
 */
export function useSyncConnection() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<SyncTotals, AppError, string>({
    mutationKey: SYNC_CONNECTION_KEY,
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
 * One account's switches (`PATCH /v1/accounts/{id}`): Show in QualitySpend, Count in Overview & budgets, Pending
 * charges come in reversed. (The balance alert and the typed credit limit go through [useQueueAccountSetting].)
 * Optimistic, serialized per account; a failure puts back the fields this write changed (only when no newer write
 * touched the account, else it refetches). Shown / counted changes what every list and total includes, so
 * those refetch.
 */
export function useUpdateAccount() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<Account, AppError, { id: string; update: AccountSwitchUpdate }, { before: Account | null; seq: number }>({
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
      // A 529 plan or an alert / limit saved meanwhile stays as shown (its own save settles it).
      if (latestWrite.get(id) === ctx.seq) {
        patchAccount(qc, id, (a) => ({ ...account, ...(plan529Saves.pending(id) ? { plan529: a.plan529 } : {}), ...(settingsSaves.pending(id) ?? {}) }));
      }
    },
    onSettled: (_a, _e, { update }) => {
      if (update.shown != null || update.inOverview != null || update.pendingReversed != null) {
        return qc.invalidateQueries({ predicate: (q) => !["me", "devices"].includes(String(q.queryKey[0])) });
      }
      return undefined;
    },
  });
}

const settingsSaves = new AccountSettingsQueue<AppError>();

/**
 * The account settings sheet's balance alert switch, its amount and the typed credit limit (shared
 * `ConnectionsRepository.setBalanceAlert` / `saveBalanceAlertAmount` / `setCreditLimit`; custom-amounts.md §3.4): one
 * serialized queue per account ([AccountSettingsQueue]), optimistic, one field per PATCH, rollback to the confirmed
 * values plus what's still queued. The values on screen change, and the save is queued, before this returns: two calls
 * in a row (the panel closing: limit, then amount) reach the server in that order. Resolves to the error only when this
 * save failed and was rolled back (say `.message`). Only these fields change: nothing counted moves, so no refetch.
 */
export function useQueueAccountSetting() {
  const api = useApi();
  const qc = useQueryClient();
  return useCallback(
    (id: string, save: AccountSettingSave): Promise<AccountSettingResult<AppError>> => {
      const account = qc.getQueryData<Connection[]>(setupKeys.connections)?.flatMap((c) => c.accounts).find((a) => a.id === id);
      if (!account) return Promise.resolve({ ok: true });
      return settingsSaves.save(id, settingValuesOf(account), save, {
        send: (accountId, body) => accountWrites.run(accountId, () => unwrap(api.PATCH("/v1/accounts/{id}", { params: { path: { id: accountId } }, body }))),
        show: (accountId, values) => patchAccount(qc, accountId, (a) => ({ ...a, ...values })),
        // unwrap throws the AppError (offline included).
        error: (thrown) => thrown as AppError,
      });
    },
    [api, qc],
  );
}

const plan529Saves = new LatestWinsSaves<Plan529 | null>();

/**
 * A 529 account's projection plan (`PATCH /v1/accounts/{id}` with the full `plan529`, or `clearPlan529`; shared
 * `ConnectionsRepository.setPlan529`, projection.md §7.2): shown at once, one save in flight per account and only the
 * newest queued one sent next, a failure rolls back to the last confirmed plan (unless a newer save is pending), and a
 * refresh never overwrites a newer save. Resolves to the error when this save failed and was rolled back (say it with
 * `.message`), else null. Pass a function to change the plan on screen at the moment of the save (a step, a slider
 * release): two quick edits then build on each other. Nothing is sent when the plan wouldn't change.
 */
export function useSavePlan529() {
  const api = useApi();
  const qc = useQueryClient();
  return useCallback(
    (id: string, change: Plan529 | null | ((shown: Plan529 | null) => Plan529 | null)): Promise<AppError | null> => {
      const shown = qc.getQueryData<Connection[]>(setupKeys.connections)?.flatMap((c) => c.accounts).find((a) => a.id === id)?.plan529 ?? null;
      // A change is applied to what's on screen now (saves still on their way included), never to an older render's copy.
      const plan = typeof change === "function" ? change(shown) : change;
      if (plan === shown || (plan !== null && shown !== null && samePlan(plan, shown))) return Promise.resolve(null);
      const show = (p: Plan529 | null) => patchAccount(qc, id, (a) => ({ ...a, plan529: p }));
      return plan529Saves.save<Account, AppError>({
        key: id,
        value: plan,
        shown,
        show,
        send: (p) => accountWrites.run(id, () => unwrap(api.PATCH("/v1/accounts/{id}", { params: { path: { id } }, body: p === null ? { clearPlan529: true } : { plan529: p } }))),
        confirmedFrom: (a) => a.plan529,
        onConfirmed: (a) => show(a.plan529),
      });
    },
    [api, qc],
  );
}

const samePlan = (a: Plan529, b: Plan529) =>
  a.growthBp === b.growthBp && a.monthlyContributionCents === b.monthlyContributionCents && a.drawStartMonth === b.drawStartMonth && a.drawYears === b.drawYears;

/** What the server will say after [update], so the switch moves at once. */
export function applyUpdate(a: Account, u: AccountSwitchUpdate): Account {
  return {
    ...a,
    ...(u.shown != null ? { shown: u.shown } : {}),
    ...(u.inOverview != null ? { inOverview: u.inOverview } : {}),
    ...(u.pendingReversed != null ? { pendingReversed: u.pendingReversed } : {}),
  };
}

/** The inverse of [applyUpdate]: only the fields [u] set go back to [before]'s. */
export function revertUpdate(a: Account, u: AccountSwitchUpdate, before: Account): Account {
  return {
    ...a,
    ...(u.shown != null ? { shown: before.shown } : {}),
    ...(u.inOverview != null ? { inOverview: before.inOverview } : {}),
    ...(u.pendingReversed != null ? { pendingReversed: before.pendingReversed } : {}),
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
