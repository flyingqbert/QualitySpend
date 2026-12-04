import type { Txn } from "@/data/txnFilter";

/**
 * Review's queue order and keyboard model (PLAN §2 "Keyboard model"), kept pure so they're unit-tested.
 */

/**
 * The shared `nextToReview`: the first row after [id] in queue order that isn't [id] and isn't skipped, else the first
 * such row from the top; null when none is left.
 */
export function nextInQueue(queue: readonly Txn[], id: string, skip: (t: Txn) => boolean = () => false): Txn | null {
  const pos = queue.findIndex((t) => t.id === id);
  const visible = queue.filter((t) => t.id !== id && !skip(t));
  if (visible.length === 0) return null;
  if (pos < 0) return visible[0]!;
  return visible.find((t) => queue.indexOf(t) > pos) ?? visible[0]!;
}

/** The row above [id] (K / Arrow up from the detail), or null at the top. */
export function previousInQueue(queue: readonly Txn[], id: string): Txn | null {
  const pos = queue.findIndex((t) => t.id === id);
  return pos > 0 ? queue[pos - 1]! : null;
}

/** Marks the elements whose own focus takes single-key shortcuts: the detail container and its heading. */
export const SHORTCUT_SCOPE = "data-shortcut-scope";

/**
 * Single-key shortcuts fire only when focus is on a list row or on the detail container itself (or its heading),
 * never on a control, text field, menu or dialog: there Enter and Space do what they always do.
 */
export function inShortcutScope(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  return target.matches(`[data-row], [${SHORTCUT_SCOPE}]`);
}

export type ReviewKey =
  | { kind: "next" }
  | { kind: "previous" }
  | { kind: "markReviewed" }
  | { kind: "confirm" }
  | { kind: "always" }
  | { kind: "more" }
  | { kind: "help" }
  /** 0 = Uncategorized; 1–9 = the picker's visible options in order. */
  | { kind: "digit"; n: number };

/** The key event fields [reviewKey] reads (a DOM or React keyboard event). */
export interface KeyLike {
  key: string;
  altKey: boolean;
  ctrlKey: boolean;
  metaKey: boolean;
  shiftKey: boolean;
  repeat?: boolean;
  isComposing?: boolean;
  /** React's synthetic event keeps `isComposing` here. */
  nativeEvent?: { isComposing?: boolean };
}

/**
 * The shortcut a key press stands for, or null (browser and screen-reader keys, modifiers, anything else). A held key
 * (auto-repeat) never acts again, so holding Enter or C reviews one row, not every row it advances to; nor does a key
 * an input method is composing.
 */
export function reviewKey(e: KeyLike): ReviewKey | null {
  if (e.repeat || e.isComposing || e.nativeEvent?.isComposing || e.key === "Process") return null;
  if (e.altKey || e.ctrlKey || e.metaKey) return null;
  if (e.key === "?") return { kind: "help" };
  if (e.shiftKey) return null;
  if (/^[0-9]$/.test(e.key)) return { kind: "digit", n: Number(e.key) };
  // Caps Lock gives "C"; Shift+letter is left alone. Arrows stay with the list (roving) and the pane (scrolling).
  switch (e.key.length === 1 ? e.key.toLowerCase() : e.key) {
    case "Enter":
      return { kind: "markReviewed" };
    case "j":
      return { kind: "next" };
    case "k":
      return { kind: "previous" };
    case "c":
      return { kind: "confirm" };
    case "a":
      return { kind: "always" };
    case "m":
      return { kind: "more" };
    default:
      return null;
  }
}
