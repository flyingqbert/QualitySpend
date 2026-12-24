"use client";

import type { QueryClient } from "@tanstack/react-query";
import { call, type Api, type ApiResult } from "@/api/client";
import { addSeenGuide, withSeenGuides } from "./seenGuides";
import { storedKeySet, useStoredKeySet, type StoredKeySet } from "./storedKeySet";

/**
 * Walkthroughs' "seen" (shared `SessionRepository.markGuideSeen` and `PendingGuidesStore`, design/onboarding/plan.md
 * §1.3, §7.1). Per browser, per person, in localStorage (`pending_guides_<personId>`): the guides closed here whose save
 * the server hasn't confirmed. Written **before** the `PUT`, so a reload or a failed save never reopens one; cleared on
 * a 2xx or a 400 (an older server that doesn't know the guide: counts as seen); 401, offline and 5xx keep it, and every
 * `GET /v1/me` that succeeds sends it again. Kept at sign-out: keyed by person, so the next person never sends
 * someone else's.
 */

export const PENDING_GUIDES_PREFIX = "pending_guides_";

/** The guides the server knows (`PUT /v1/me/guides/{guide}`'s enum). */
export type GuideId = "bills" | "welcome" | "welcome_web";

const stores = new Map<string, StoredKeySet>();
function pendingStore(personId: string): StoredKeySet {
  let s = stores.get(personId);
  if (!s) stores.set(personId, (s = storedKeySet(PENDING_GUIDES_PREFIX + personId)));
  return s;
}

const NONE: ReadonlySet<string> = new Set();
const NO_STORE: StoredKeySet = { read: () => NONE, write: () => undefined, subscribe: () => () => undefined };

/** This person's pending guides (empty before hydration, or with no person yet). */
export function usePendingGuides(personId: string | undefined): ReadonlySet<string> {
  return useStoredKeySet(personId ? pendingStore(personId) : NO_STORE);
}

export function pendingGuides(personId: string): ReadonlySet<string> {
  return pendingStore(personId).read();
}

function addPending(personId: string, guide: string) {
  const s = pendingStore(personId);
  s.write([...s.read(), guide]);
}

function removePending(personId: string, guide: string) {
  const s = pendingStore(personId);
  s.write([...s.read()].filter((g) => g !== guide));
}

type MeLike = { userId: string; seenGuides: string[] | null };
const ME_KEY = ["me"] as const;

/** One send per person and guide at a time (a `me` refetch while one is under way doesn't send it twice). */
const sending = new Map<string, Promise<ApiResult<void>>>();

/** One `PUT /v1/me/guides/{guide}` under §7.1. */
function send(api: Api, personId: string | null, guide: GuideId): Promise<ApiResult<void>> {
  const key = `${personId ?? ""}\u0000${guide}`;
  const under = sending.get(key);
  if (under) return under;
  const p = (async (): Promise<ApiResult<void>> => {
    const r = await call(api.PUT("/v1/me/guides/{guide}", { params: { path: { guide } } }));
    const settled = r.ok || r.error.kind === "validation";
    if (settled && personId) removePending(personId, guide);
    return settled ? { ok: true, value: undefined } : { ok: false, error: r.error };
  })().finally(() => sending.delete(key));
  sending.set(key, p);
  return p;
}

/**
 * At a guide's write point: pending first, then `me`'s `seenGuides` has it at once, then the `PUT`. Show no error.
 * Replays never call this.
 */
export function markGuideSeen(api: Api, qc: QueryClient, guide: GuideId): Promise<ApiResult<void>> {
  const person = qc.getQueryData<MeLike>(ME_KEY)?.userId ?? null;
  if (person) addPending(person, guide);
  addSeenGuide(qc, guide);
  qc.setQueryData<MeLike>(ME_KEY, (me) => me && withSeenGuides(qc, me));
  return send(api, person, guide);
}

/**
 * After `GET /v1/me` succeeds: this person's pending guides count as seen here, and are sent again (not awaited).
 * `seenGuides` null (an older server) stays null; the entries stay and retry.
 */
export function withPendingGuides<M extends MeLike>(api: Api, qc: QueryClient, me: M): M {
  const pending = [...pendingGuides(me.userId)];
  if (pending.length === 0) return me;
  for (const g of pending) {
    addSeenGuide(qc, g);
    // An id this build doesn't know is still sent: the server answers 400 and it's cleared.
    void send(api, me.userId, g as GuideId);
  }
  return withSeenGuides(qc, me);
}
