"use client";

import { useCallback } from "react";
import { BANKS_EXPANDED_KEY, type BanksScreen } from "@/display";
import { storedKeySet, useStoredKeySet } from "@/data/storedKeySet";

/**
 * Port of `:shared` `BanksExpandedStore` on localStorage: whether the connected banks summary is open, per screen
 * (`BanksScreen` ids "overview" / "accounts", a JSON array under `banks_expanded`). Nothing stored = collapsed. The flag
 * is the only truth: it isn't cleared when the bank count drops to 1, so 2 → 1 → 2 comes back as it was.
 */
export interface BanksExpandedStore {
  isExpanded(screen: BanksScreen): boolean;
  setExpanded(screen: BanksScreen, expanded: boolean): void;
}

const store = storedKeySet(BANKS_EXPANDED_KEY);

export const banksExpandedStore: BanksExpandedStore = {
  isExpanded: (screen) => store.read().has(screen),
  setExpanded: (screen, expanded) => {
    const next = new Set(store.read());
    if (expanded) next.add(screen);
    else next.delete(screen);
    store.write(next);
  },
};

/** This screen's summary open or closed (closed before hydration) and its toggle. */
export function useBanksExpanded(screen: BanksScreen): [boolean, () => void] {
  const expanded = useStoredKeySet(store).has(screen);
  const toggle = useCallback(() => banksExpandedStore.setExpanded(screen, !banksExpandedStore.isExpanded(screen)), [screen]);
  return [expanded, toggle];
}
