"use client";

import { useCallback, useSyncExternalStore } from "react";

/**
 * Accounts › Keyboard shortcuts (WCAG 2.1.4 Character Key Shortcuts): on by default; off turns every single-key
 * shortcut in Review and Transactions off (J/K, digits, C, A, M, X, B, `/`, `?` and Enter = Mark reviewed) and hides
 * their key hints. Arrows, Home/End, Enter/Space on a control and Esc keep working. Kept per browser in localStorage.
 */
export const SHORTCUTS_KEY = "qs.shortcuts";

const listeners = new Set<() => void>();

export function shortcutsEnabled(storage: Pick<Storage, "getItem"> | null = safeStorage()): boolean {
  try {
    return storage?.getItem(SHORTCUTS_KEY) !== "off";
  } catch {
    return true;
  }
}

export function setShortcutsEnabled(on: boolean, storage: Pick<Storage, "setItem" | "removeItem"> | null = safeStorage()) {
  try {
    if (on) storage?.removeItem(SHORTCUTS_KEY);
    else storage?.setItem(SHORTCUTS_KEY, "off");
  } catch {
    // Not stored (private mode): the setting stays as it was.
  }
  for (const l of listeners) l();
}

function safeStorage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
}

function subscribe(onChange: () => void) {
  listeners.add(onChange);
  // Another tab changed it.
  const onStorage = (e: StorageEvent) => {
    if (e.key === SHORTCUTS_KEY || e.key === null) onChange();
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(onChange);
    window.removeEventListener("storage", onStorage);
  };
}

/** Whether single-key shortcuts are on, and the setter (re-renders every reader, in this tab and others). */
export function useShortcuts(): [boolean, (on: boolean) => void] {
  const on = useSyncExternalStore(subscribe, () => shortcutsEnabled(), () => true);
  const set = useCallback((value: boolean) => setShortcutsEnabled(value), []);
  return [on, set];
}
