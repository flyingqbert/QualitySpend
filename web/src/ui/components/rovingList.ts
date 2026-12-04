"use client";

import { useCallback, useLayoutEffect, useRef, type FocusEvent, type KeyboardEvent } from "react";
import { useShortcuts } from "../shortcuts";

const ROW = "[data-row]";

export interface RovingListOptions {
  /** The open row's id (`aria-current`): it holds the tab stop. */
  currentId: string | null;
  /** Enter (or Space) on a row. */
  onOpen: (id: string) => void;
}

/**
 * Roving tabindex for transaction lists and tables (PLAN §5): one tab stop (the open row, else the last focused,
 * else the first); Arrow keys or J/K move (J/K only with Keyboard shortcuts on), Home/End jump, Enter opens. Rows are any elements with `data-row` and
 * `data-id` inside the container. Keys only act when focus is on a row, never on a control inside one.
 */
export function useRovingList<T extends HTMLElement>({ currentId, onOpen }: RovingListOptions) {
  const ref = useRef<T>(null);
  const lastFocused = useRef<string | null>(null);
  const [letters] = useShortcuts();

  useLayoutEffect(() => {
    const rows = Array.from(ref.current?.querySelectorAll<HTMLElement>(ROW) ?? []);
    const active =
      rows.find((r) => r.dataset.id === currentId) ?? rows.find((r) => r.dataset.id === lastFocused.current) ?? rows[0];
    for (const r of rows) r.tabIndex = r === active ? 0 : -1;
  });

  const onFocus = useCallback((e: FocusEvent<T>) => {
    const row = (e.target as HTMLElement).closest<HTMLElement>(ROW);
    if (!row || !ref.current?.contains(row)) return;
    lastFocused.current = row.dataset.id ?? null;
    for (const r of ref.current.querySelectorAll<HTMLElement>(ROW)) r.tabIndex = r === row ? 0 : -1;
  }, []);

  const onKeyDown = useCallback(
    (e: KeyboardEvent<T>) => {
      const row = e.target as HTMLElement;
      if (!row.matches(ROW) || e.altKey || e.ctrlKey || e.metaKey) return;
      const rows = Array.from(ref.current?.querySelectorAll<HTMLElement>(ROW) ?? []);
      const i = rows.indexOf(row);
      let target: HTMLElement | undefined;
      if (!letters && e.key.length === 1 && e.key !== " ") return;
      switch (e.key) {
        case "ArrowDown":
        case "j":
        case "J":
          target = rows[Math.min(i + 1, rows.length - 1)];
          break;
        case "ArrowUp":
        case "k":
        case "K":
          target = rows[Math.max(i - 1, 0)];
          break;
        case "Home":
          target = rows[0];
          break;
        case "End":
          target = rows[rows.length - 1];
          break;
        case "Enter":
        case " ":
          e.preventDefault();
          if (row.dataset.id) onOpen(row.dataset.id);
          return;
        default:
          return;
      }
      e.preventDefault();
      target?.focus();
    },
    [onOpen, letters],
  );

  return { ref, onKeyDown, onFocus };
}

/** Puts focus back on a list row (after its detail pane closes). */
export function focusRow(container: HTMLElement | null, id: string): boolean {
  const row = container?.querySelector<HTMLElement>(`${ROW}[data-id="${CSS.escape(id)}"]`);
  row?.focus();
  return !!row;
}
