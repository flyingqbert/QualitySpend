import type { QueryClient } from "@tanstack/react-query";

/**
 * Walkthroughs closed in this session (shared `SeenGuides`): `GET /v1/me` may still answer without one whose save is
 * under way or failed, and it must not open again. Forgotten with the caches (sign-out, another family).
 */
const seen = new WeakMap<QueryClient, Set<string>>();

export function addSeenGuide(qc: QueryClient, guide: string): void {
  seen.set(qc, new Set(seen.get(qc)).add(guide));
}

export function forgetSeenGuides(qc: QueryClient): void {
  seen.delete(qc);
}

/** [me] with this session's guides in `seenGuides` (null stays null: an older server, which has no walkthroughs). */
export function withSeenGuides<M extends { seenGuides: string[] | null }>(qc: QueryClient, me: M): M {
  const more = [...(seen.get(qc) ?? [])].filter((g) => me.seenGuides?.includes(g) === false);
  return me.seenGuides && more.length > 0 ? { ...me, seenGuides: [...me.seenGuides, ...more] } : me;
}
