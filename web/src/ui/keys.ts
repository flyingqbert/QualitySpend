/**
 * The keyboard model shared by Review and Transactions (PLAN §2 "Keyboard model"), kept pure so it's unit-tested:
 * where single-key shortcuts may fire, the review keys and the selection keys.
 */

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

export type SelectionKey =
  /** X: select or unselect the focused row. */
  | { kind: "toggle" }
  /** Shift+X: select from the last toggled row to the focused one. */
  | { kind: "range" }
  /** B: the bulk bar's Set category. */
  | { kind: "bulkMenu" }
  /** Esc: clear the selection. */
  | { kind: "clear" };

/**
 * The selection shortcut a key press stands for (Transactions), or null. Same rules as [reviewKey]: no auto-repeat,
 * no composition, never with Alt/Ctrl/Cmd.
 */
export function selectionKey(e: KeyLike): SelectionKey | null {
  if (e.repeat || e.isComposing || e.nativeEvent?.isComposing || e.key === "Process") return null;
  if (e.altKey || e.ctrlKey || e.metaKey) return null;
  if (e.key === "Escape") return e.shiftKey ? null : { kind: "clear" };
  switch (e.key.length === 1 ? e.key.toLowerCase() : e.key) {
    case "x":
      return e.shiftKey ? { kind: "range" } : { kind: "toggle" };
    case "b":
      return e.shiftKey ? null : { kind: "bulkMenu" };
    default:
      return null;
  }
}
