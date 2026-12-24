"use client";

import { useSyncExternalStore } from "react";

/**
 * Developer options' opt-in (design/onboarding/plan.md §9): per browser, in localStorage, kept at sign-out and not shared
 * with other devices. Dev builds (`next dev`, the catalog) always show the screen; the production site after 7 clicks on
 * Accounts' version line (`devOptionsTap`). Other tabs follow through the `storage` event.
 */
export const DEV_OPTIONS_KEY = "qs.devOptions";

/**
 * A dev build: always on, no counter, no Show developer options switch. The dev tools themselves (Remove all
 * transactions) keep their own inline `process.env` check, so production builds drop them and their strings.
 */
export const isDevBuild = (): boolean => process.env.NEXT_PUBLIC_DEV_AUTH === "1";

const listeners = new Set<() => void>();
/** A write localStorage refused (private mode, quota) still holds for this tab. */
let unsaved: boolean | null = null;

/** The stored opt-in now (for a check that can't wait for hydration). */
export function readDevOptionsOptIn(): boolean {
  if (unsaved !== null) return unsaved;
  try {
    return localStorage.getItem(DEV_OPTIONS_KEY) === "1";
  } catch {
    return false;
  }
}

export function setDevOptionsOptIn(on: boolean): void {
  try {
    if (on) localStorage.setItem(DEV_OPTIONS_KEY, "1");
    else localStorage.removeItem(DEV_OPTIONS_KEY);
    unsaved = null;
  } catch {
    unsaved = on;
  }
  for (const l of [...listeners]) l();
}

function subscribe(onChange: () => void): () => void {
  listeners.add(onChange);
  const onStorage = (e: StorageEvent) => {
    if (e.key === DEV_OPTIONS_KEY || e.key === null) onChange();
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(onChange);
    window.removeEventListener("storage", onStorage);
  };
}

/** This browser opted in (false before hydration). */
export function useDevOptionsOptIn(): boolean {
  return useSyncExternalStore(subscribe, readDevOptionsOptIn, () => false);
}
