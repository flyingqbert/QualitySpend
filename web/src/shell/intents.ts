"use client";

import { useEffect, useRef } from "react";

/**
 * One-shot requests from the command palette to a screen ("open the rule editor", "add money to Couch"): the palette
 * sends one and navigates; the screen takes it when it mounts (or at once if it's already showing). Not URL state:
 * reload or Back doesn't open the editor again. An intent nobody takes within a few seconds (navigation failed, the
 * person went elsewhere) is dropped, so it can't fire on a later visit.
 */
export type Intent = { kind: "addRule" } | { kind: "addMoney"; goalId: string };

const TTL_MS = 10_000;
let pending: { intent: Intent; at: number } | null = null;
const listeners = new Set<() => void>();

export function sendIntent(intent: Intent, now = Date.now()) {
  pending = { intent, at: now };
  for (const l of listeners) l();
}

/** Takes the pending intent of [kind] (removing it), or null. */
export function takeIntent<K extends Intent["kind"]>(kind: K, now = Date.now()): Extract<Intent, { kind: K }> | null {
  if (!pending) return null;
  if (now - pending.at > TTL_MS) {
    pending = null;
    return null;
  }
  if (pending.intent.kind !== kind) return null;
  const { intent } = pending;
  pending = null;
  return intent as Extract<Intent, { kind: K }>;
}

/** Runs [handle] with each intent of [kind] sent to this screen (on mount, and while it's showing). */
export function useIntent<K extends Intent["kind"]>(kind: K, handle: (intent: Extract<Intent, { kind: K }>) => void) {
  const latest = useRef(handle);
  useEffect(() => {
    latest.current = handle;
  });
  useEffect(() => {
    const check = () => {
      const intent = takeIntent(kind);
      if (intent) latest.current(intent);
    };
    listeners.add(check);
    check();
    return () => {
      listeners.delete(check);
    };
  }, [kind]);
}
