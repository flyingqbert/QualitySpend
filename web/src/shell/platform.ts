"use client";

import { useSyncExternalStore } from "react";
import { isMacLike } from "@/ui/keys";

const noSubscribe = () => () => {};

/** ⌘ (Mac) or Ctrl for shortcut chords; null until the page runs in a browser (the static HTML shows no hint). */
export function useIsMac(): boolean | null {
  return useSyncExternalStore(noSubscribe, () => isMacLike(navigator.userAgent), () => null);
}
