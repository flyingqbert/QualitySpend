"use client";

import { useCallback, useSyncExternalStore } from "react";
import { ACCOUNTS_COLLAPSED_GROUPS_KEY } from "@/display";

/**
 * "Accounts in QualitySpend" groups this browser keeps closed (shared `AccountsDisplay.COLLAPSED_GROUPS_PREF_KEY`):
 * a JSON array of group keys in localStorage. Nothing stored, unreadable or refused means every group is open; a
 * refused write still holds for this tab. Other tabs follow through the `storage` event.
 */
const listeners = new Set<() => void>();
let unsaved: string | null = null;
const EMPTY: ReadonlySet<string> = new Set();
let cache: { raw: string | null; set: ReadonlySet<string> } = { raw: null, set: EMPTY };

function storage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
}

function readRaw(): string | null {
  if (unsaved !== null) return unsaved;
  try {
    return storage()?.getItem(ACCOUNTS_COLLAPSED_GROUPS_KEY) ?? null;
  } catch {
    return null;
  }
}

/** The collapsed keys (the same Set until the stored value changes, as useSyncExternalStore needs). */
export function readCollapsedGroups(): ReadonlySet<string> {
  const raw = readRaw();
  if (raw === cache.raw) return cache.set;
  let set: ReadonlySet<string> = EMPTY;
  try {
    const v: unknown = raw === null ? [] : JSON.parse(raw);
    if (Array.isArray(v)) set = new Set(v.filter((k): k is string => typeof k === "string"));
  } catch {
    // Not JSON: every group open.
  }
  cache = { raw, set };
  return set;
}

export function writeCollapsedGroups(keys: Iterable<string>): void {
  const raw = JSON.stringify([...keys].sort());
  let stored = false;
  try {
    const s = storage();
    if (s) {
      s.setItem(ACCOUNTS_COLLAPSED_GROUPS_KEY, raw);
      stored = true;
    }
  } catch {
    // Refused (private mode, quota): this tab only.
  }
  unsaved = stored ? null : raw;
  for (const l of listeners) l();
}

function subscribe(onChange: () => void) {
  listeners.add(onChange);
  const onStorage = (e: StorageEvent) => {
    if (e.key === ACCOUNTS_COLLAPSED_GROUPS_KEY || e.key === null) onChange();
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(onChange);
    window.removeEventListener("storage", onStorage);
  };
}

/** The collapsed groups (none before hydration: every group starts open) and a toggle for one group. */
export function useCollapsedGroups(): [ReadonlySet<string>, (key: string) => void] {
  const collapsed = useSyncExternalStore(subscribe, readCollapsedGroups, () => EMPTY);
  const toggle = useCallback((key: string) => {
    const next = new Set(readCollapsedGroups());
    if (!next.delete(key)) next.add(key);
    writeCollapsedGroups(next);
  }, []);
  return [collapsed, toggle];
}
