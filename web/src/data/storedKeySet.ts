"use client";

import { useSyncExternalStore } from "react";

/**
 * A set of string keys kept in localStorage as a sorted JSON array, for `useSyncExternalStore` (Accounts' collapsed
 * groups, the banks summary's open screens). Nothing stored, unreadable or refused reads as the empty set; a refused
 * write still holds for this tab. Other tabs follow through the `storage` event.
 */
export interface StoredKeySet {
  read(): ReadonlySet<string>;
  write(keys: Iterable<string>): void;
  subscribe(onChange: () => void): () => void;
}

const EMPTY: ReadonlySet<string> = new Set();

function storage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
}

export function storedKeySet(key: string): StoredKeySet {
  const listeners = new Set<() => void>();
  let unsaved: string | null = null;
  let cache: { raw: string | null; set: ReadonlySet<string> } = { raw: null, set: EMPTY };

  const readRaw = (): string | null => {
    if (unsaved !== null) return unsaved;
    try {
      return storage()?.getItem(key) ?? null;
    } catch {
      return null;
    }
  };

  // The same Set until the stored value changes, as useSyncExternalStore needs.
  const read = (): ReadonlySet<string> => {
    const raw = readRaw();
    if (raw === cache.raw) return cache.set;
    let set: ReadonlySet<string> = EMPTY;
    try {
      const v: unknown = raw === null ? [] : JSON.parse(raw);
      if (Array.isArray(v)) set = new Set(v.filter((k): k is string => typeof k === "string"));
    } catch {
      // Not JSON: the empty set.
    }
    cache = { raw, set };
    return set;
  };

  const write = (keys: Iterable<string>): void => {
    const raw = JSON.stringify([...keys].sort());
    let stored = false;
    try {
      const s = storage();
      if (s) {
        s.setItem(key, raw);
        stored = true;
      }
    } catch {
      // Refused (private mode, quota): this tab only.
    }
    unsaved = stored ? null : raw;
    for (const l of listeners) l();
  };

  const subscribe = (onChange: () => void) => {
    listeners.add(onChange);
    const onStorage = (e: StorageEvent) => {
      if (e.key === key || e.key === null) onChange();
    };
    window.addEventListener("storage", onStorage);
    return () => {
      listeners.delete(onChange);
      window.removeEventListener("storage", onStorage);
    };
  };

  return { read, write, subscribe };
}

/** [s]'s keys (empty before hydration). */
export function useStoredKeySet(s: StoredKeySet): ReadonlySet<string> {
  return useSyncExternalStore(s.subscribe, s.read, () => EMPTY);
}
