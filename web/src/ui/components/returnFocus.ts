"use client";

import { useCallback, useLayoutEffect, useRef } from "react";

/**
 * Radix Dialog only returns focus to a `Dialog.Trigger`. Our sheets and dialogs open from any control (a row, a
 * shortcut), so remember what had focus when `open` turned true and put focus back there on close.
 * Pass the returned handler as `onCloseAutoFocus`.
 */
export function useReturnFocus(open: boolean): (event: Event) => void {
  const opener = useRef<HTMLElement | null>(null);
  useLayoutEffect(() => {
    if (open && typeof document !== "undefined") {
      const active = document.activeElement;
      opener.current = active instanceof HTMLElement && active !== document.body ? active : null;
    }
  }, [open]);
  return useCallback((event: Event) => {
    const target = opener.current;
    if (target && target.isConnected) {
      event.preventDefault();
      target.focus();
    }
  }, []);
}
