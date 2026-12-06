"use client";

import { useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api } from "@/api/client";
import { fromCode, type AppError } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { capabilitiesOf, familyRole, normalizeInviteCode, type FamilyCapabilities } from "@/display";
import { accountKeys, useMe, type Me } from "./account";

export type Family = components["schemas"]["FamilyDto"];
export type FamilyMember = Family["members"][number];
export type FamilyInvite = Family["invites"][number];
export type CreatedInvite = components["schemas"]["CreatedInviteDto"];

/**
 * Family accounts (shared `FamilyRepository`): `GET /v1/family`, invite (not optimistic: the code exists only once the
 * server made it), withdraw and remove (optimistic, put back in place on failure unless it's already gone), join and
 * leave (which swap the whole data set: every cache is dropped and `/me` reloads).
 */
export const familyKeys = {
  family: ["family"] as const,
};

export function useFamily() {
  const api = useApi();
  return useQuery({ queryKey: familyKeys.family, queryFn: ({ signal }) => unwrap(api.GET("/v1/family", { signal })) });
}

/**
 * What the signed-in person may do (`FamilyCapabilities.of(me)`): all off while `/me` loads or has failed, so nothing
 * owner-only shows on a guess. `me` is the query's own value: a refetch keeps the last one.
 */
export function useCapabilities(): { capabilities: FamilyCapabilities; me: Me | undefined } {
  const me = useMe().data;
  return { capabilities: capabilitiesOf(me), me };
}

/** A member's owner ("Matt"): `/me`'s `familyOwnerName`, else the loaded family's owner; null for an owner or unknown. */
export function familyOwnerName(me: Me | undefined, family: Family | undefined): string | null {
  if (!me || familyRole(me.role) === "owner") return null;
  return me.familyOwnerName ?? (family ? family.owner.name?.trim() || family.owner.email?.trim() || null : null);
}

/** The new invite listed, replacing a pending one for the same email (the server replaced it too). */
export function withInvite(family: Family, created: CreatedInvite): Family {
  const email = created.email.toLowerCase();
  return {
    ...family,
    invites: [...family.invites.filter((i) => i.id !== created.id && i.email.toLowerCase() !== email), { id: created.id, email: created.email, expiresAt: created.expiresAt }],
  };
}

/** `invite(email)` (owner): on success the pending invite is listed. Errors: AlreadyMember, OwnerOnly, Validation(email). */
export function useCreateInvite() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<CreatedInvite, AppError, string>({
    mutationFn: (email) => unwrap(api.POST("/v1/family/invites", { body: { email: email.trim() } })),
    onSuccess: (created) => {
      qc.setQueryData<Family>(familyKeys.family, (f) => (f ? withInvite(f, created) : f));
    },
  });
}

/**
 * Optimistic removal from one of the family's lists: gone at once, back at its index if the server says no. A
 * `not_found` answer means it's already gone: success.
 */
function useOptimisticRemoval<T extends { id: string }>(
  list: "invites" | "members",
  send: (api: Api, id: string) => Promise<{ ok: true } | { ok: false; error: AppError }>,
) {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<void, AppError, T, { item: T; index: number } | null>({
    mutationFn: async (item) => {
      const r = await send(api, item.id);
      if (!r.ok && r.error.kind !== "not_found") throw r.error;
    },
    onMutate: async (item) => {
      await qc.cancelQueries({ queryKey: familyKeys.family });
      const f = qc.getQueryData<Family>(familyKeys.family);
      const index = f ? (f[list] as unknown as T[]).findIndex((x) => x.id === item.id) : -1;
      if (!f || index < 0) return null;
      qc.setQueryData<Family>(familyKeys.family, { ...f, [list]: (f[list] as unknown as T[]).filter((x) => x.id !== item.id) });
      return { item, index };
    },
    onError: (_e, _item, ctx) => {
      if (!ctx) return;
      qc.setQueryData<Family>(familyKeys.family, (f) => {
        if (!f) return f;
        const items = (f[list] as unknown as T[]).filter((x) => x.id !== ctx.item.id);
        items.splice(Math.min(ctx.index, items.length), 0, ctx.item);
        return { ...f, [list]: items };
      });
    },
  });
}

/** `cancelInvite(id)` (owner): withdraw a pending invite. */
export const useWithdrawInvite = () =>
  useOptimisticRemoval<FamilyInvite>("invites", async (api, id) => {
    const r = await call(api.DELETE("/v1/family/invites/{id}", { params: { path: { id } } }));
    return r.ok ? { ok: true } : r;
  });

/** `removeMember(personId)` (owner): they get a fresh, empty account. */
export const useRemoveMember = () =>
  useOptimisticRemoval<FamilyMember>("members", async (api, personId) => {
    const r = await call(api.DELETE("/v1/family/members/{personId}", { params: { path: { personId } } }));
    return r.ok ? { ok: true } : r;
  });

/**
 * After a join or leave the server has swapped whose data this is: every cached query is dropped (without signing
 * out), the family keeps what the server answered (if anything), and `/me` reloads for the new role (retried once). If
 * `/me` still fails it stays in error: owner-only controls stay off until it loads.
 */
export async function swapDataSet(qc: QueryClient, api: Api, family: Family | null): Promise<void> {
  await qc.cancelQueries();
  // What no screen shows goes; what's on screen starts over (no data, so nothing from the old data set shows) and reloads.
  qc.removeQueries({ type: "inactive" });
  if (family) qc.setQueryData(familyKeys.family, family);
  const keep = (key: readonly unknown[]) => key[0] === accountKeys.me[0] || (family !== null && key[0] === familyKeys.family[0]);
  void qc.resetQueries({ type: "active", predicate: (q) => !keep(q.queryKey) });
  void qc.resetQueries({ queryKey: accountKeys.me, exact: true });
  await qc
    .fetchQuery({ queryKey: accountKeys.me, queryFn: ({ signal }) => unwrap(api.GET("/v1/me", { signal })), retry: 1, retryDelay: 300 })
    .catch(() => undefined);
}

/**
 * `join(code)`: typed or pasted, any form. A malformed code is `invalid_code` with no request (the server allows only a
 * few tries a second). On success the data set swaps ([swapDataSet]) and the joined family is returned.
 */
export function useJoinFamily() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<Family, AppError, string>({
    mutationFn: async (raw) => {
      const code = normalizeInviteCode(raw);
      if (code === null) throw fromCode(404, "invalid_code", null);
      const family = await unwrap(api.POST("/v1/family/join", { body: { code } }));
      await swapDataSet(qc, api, family);
      return family;
    },
  });
}

/** `leave()` (member): back to a fresh, empty account; the data set swaps ([swapDataSet]). */
export function useLeaveFamily() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation<void, AppError, void>({
    mutationFn: async () => {
      await unwrap(api.POST("/v1/family/leave"));
      await swapDataSet(qc, api, null);
    },
  });
}
