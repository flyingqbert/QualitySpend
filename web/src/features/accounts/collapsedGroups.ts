"use client";

import { useCallback } from "react";
import { ACCOUNTS_COLLAPSED_GROUPS_KEY } from "@/display";
import { storedKeySet, useStoredKeySet } from "@/data/storedKeySet";

/**
 * "Accounts in QualitySpend" groups this browser keeps closed (shared `AccountsDisplay.COLLAPSED_GROUPS_PREF_KEY`):
 * a JSON array of group keys in localStorage. Nothing stored, unreadable or refused means every group is open; a
 * refused write still holds for this tab. Other tabs follow through the `storage` event.
 */
const store = storedKeySet(ACCOUNTS_COLLAPSED_GROUPS_KEY);

/** The collapsed keys (the same Set until the stored value changes, as useSyncExternalStore needs). */
export const readCollapsedGroups = store.read;
export const writeCollapsedGroups = store.write;

/** The collapsed groups (none before hydration: every group starts open) and a toggle for one group. */
export function useCollapsedGroups(): [ReadonlySet<string>, (key: string) => void] {
  const collapsed = useStoredKeySet(store);
  const toggle = useCallback((key: string) => {
    const next = new Set(store.read());
    if (!next.delete(key)) next.add(key);
    store.write(next);
  }, []);
  return [collapsed, toggle];
}
