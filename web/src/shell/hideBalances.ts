"use client";

import { useCallback, useEffect, useState, useSyncExternalStore } from "react";
import { HIDDEN_AMOUNTS, amountVisibility, togglePeek, type AmountVisibility } from "@/display/hiddenAmounts";

/**
 * Accounts › Hide balances (shared `HiddenAmounts`): a per-browser pref in localStorage under `hide_balances`, default
 * off. Before it's read (the static HTML and the first paint, i.e. until hydration) it's `null`, which masks: no real
 * amount is ever rendered before the pref says so. Changes reach every reader in this tab and, through the `storage`
 * event, in other tabs.
 */
export const HIDE_BALANCES_KEY = HIDDEN_AMOUNTS.PREF_KEY;

const listeners = new Set<() => void>();

/**
 * The pref this tab set when storage refused it (private mode, quota): the switch still works until the tab closes,
 * rather than silently doing nothing. Cleared once a write is stored.
 */
let unsaved: boolean | null = null;

function safeStorage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
}

/** The stored pref ("true" / "false"); anything else (or no storage) is the default, off. */
export function readHideBalances(storage: Pick<Storage, "getItem"> | null = safeStorage()): boolean {
  if (unsaved !== null) return unsaved;
  try {
    const v = storage?.getItem(HIDE_BALANCES_KEY);
    return v === "true" ? true : v === "false" ? false : HIDDEN_AMOUNTS.PREF_DEFAULT;
  } catch {
    return HIDDEN_AMOUNTS.PREF_DEFAULT;
  }
}

/** Stores the pref; returns false when this browser refused it (it then holds for this tab only). */
export function writeHideBalances(on: boolean, storage: Pick<Storage, "setItem"> | null = safeStorage()): boolean {
  let stored = false;
  try {
    if (storage) {
      storage.setItem(HIDE_BALANCES_KEY, String(on));
      stored = true;
    }
  } catch {
    // Refused (private mode, quota): fall through to the tab-only value.
  }
  unsaved = stored ? null : on;
  for (const l of listeners) l();
  return stored;
}

function subscribe(onChange: () => void) {
  listeners.add(onChange);
  const onStorage = (e: StorageEvent) => {
    if (e.key === HIDE_BALANCES_KEY || e.key === null) onChange();
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(onChange);
    window.removeEventListener("storage", onStorage);
  };
}

/** The pref (null until hydration has read it) and its setter. */
export function useHideBalances(): [boolean | null, (on: boolean) => void] {
  const on = useSyncExternalStore<boolean | null>(subscribe, () => readHideBalances(), () => null);
  const set = useCallback((value: boolean) => writeHideBalances(value), []);
  return [on, set];
}

export interface AmountPeek<G extends string> {
  /** The pref as read (null until hydration). */
  hideBalances: boolean | null;
  /** The group whose real amounts show right now (only while the pref is on). */
  peeking: G | null;
  /** How to word [group]: real only with the pref off, or on while that group peeks. */
  visibility: (group: G) => AmountVisibility;
  /** Show the Eye buttons: amounts are (or may be) masked. */
  masked: boolean;
  /** The Eye: peek [group] for `PEEK_MILLIS`, or mask it again if it's the one peeking; one group at a time. */
  toggle: (group: G) => void;
  maskAll: () => void;
}

/**
 * Peek state for one screen (Android's `AmountPeekController`): never stored, so leaving the screen masks. A peek ends
 * after `PEEK_MILLIS`, when the tab goes to the background (`visibilitychange`), and whenever the pref changes (the
 * peek is tied to the pref it was made under, so no peek outlives a switch flip, here or in another tab).
 */
export function useAmountPeek<G extends string>(hideBalances: boolean | null, peekMillis: number = HIDDEN_AMOUNTS.PEEK_MILLIS): AmountPeek<G> {
  const [state, setState] = useState<{ group: G | null; pref: boolean | null }>({ group: null, pref: hideBalances });
  const peeking = state.pref === hideBalances && hideBalances === true ? state.group : null;

  // Any pref change drops the peek for good (the check above already masks the render in between): on → off → on
  // doesn't bring an old peek back.
  useEffect(() => {
    setState((s) => (s.pref === hideBalances ? s : { group: null, pref: hideBalances }));
  }, [hideBalances]);

  useEffect(() => {
    if (peeking === null) return;
    const t = setTimeout(() => setState((s) => (s.group === peeking ? { ...s, group: null } : s)), peekMillis);
    return () => clearTimeout(t);
  }, [peeking, peekMillis]);

  useEffect(() => {
    const onVisibility = () => {
      if (document.visibilityState === "hidden") setState((s) => (s.group === null ? s : { ...s, group: null }));
    };
    document.addEventListener("visibilitychange", onVisibility);
    return () => document.removeEventListener("visibilitychange", onVisibility);
  }, []);

  const toggle = useCallback(
    (group: G) => setState((s) => ({ group: togglePeek(s.pref === hideBalances ? s.group : null, group), pref: hideBalances })),
    [hideBalances],
  );
  const maskAll = useCallback(() => setState((s) => ({ ...s, group: null })), []);
  const visibility = useCallback((group: G) => amountVisibility(hideBalances, peeking === group), [hideBalances, peeking]);
  return { hideBalances, peeking, visibility, masked: hideBalances !== false, toggle, maskAll };
}
