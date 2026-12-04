/**
 * Every keyboard shortcut the app defines, in one table per screen, and the matchers the handlers use (PLAN §2
 * "Keyboard model"). The `?` help is drawn from the same tables ([SHORTCUT_GROUPS]), so it can't drift from what the
 * keys do. Kept pure so it's unit-tested. Native widget keys (Tab, arrows in sliders, radio groups and menus, Esc in a
 * dialog) aren't listed: they're the platform's.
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

/** The key event fields the matchers read (a DOM or React keyboard event). */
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

/** One row of the shortcut help, and the keys a handler matches for it. */
export interface Shortcut<A extends string = string> {
  /** `KeyboardEvent.key` → action. Letters in lower case (Caps Lock and Shift still match them). */
  keys: Readonly<Record<string, A>>;
  /** What the help shows, in order. "Mod" is ⌘ on a Mac, Ctrl elsewhere. */
  caps: readonly string[];
  label: string;
  /** A character-key shortcut (WCAG 2.1.4): off with Accounts › Keyboard shortcuts off. */
  letter: boolean;
  /** Shift: must be up (default), must be held, or either (keys Shift types, like `?`; arrows). */
  shift?: "up" | "held" | "either";
  /** Needs ⌘ (Mac) or Ctrl (elsewhere). Without it, Ctrl, ⌘ and Alt must be up. */
  mod?: boolean;
  /** A held key repeats it (moving through a list); otherwise auto-repeat is ignored. */
  repeats?: boolean;
}

export interface MatchOptions {
  /** Accounts › Keyboard shortcuts is on (default true). */
  letters?: boolean;
  /** This is a Mac (Mod = ⌘); see [isMacLike]. */
  mac?: boolean;
}

/** The action [e] stands for in [list], or null (browser and screen-reader keys, modifiers, anything else). */
export function matchShortcut<A extends string>(list: readonly Shortcut<A>[], e: KeyLike, { letters = true, mac = false }: MatchOptions = {}): A | null {
  if (e.isComposing || e.nativeEvent?.isComposing || e.key === "Process") return null;
  const key = e.key.length === 1 ? e.key.toLowerCase() : e.key;
  for (const s of list) {
    const action = Object.prototype.hasOwnProperty.call(s.keys, key) ? s.keys[key] : undefined;
    if (action === undefined) continue;
    if (s.letter && !letters) continue;
    if (e.repeat && !s.repeats) continue;
    if (e.altKey) continue;
    if (s.mod ? !(mac ? e.metaKey && !e.ctrlKey : e.ctrlKey && !e.metaKey) : e.ctrlKey || e.metaKey) continue;
    const shift = s.shift ?? "up";
    if ((shift === "up" && e.shiftKey) || (shift === "held" && !e.shiftKey)) continue;
    return action;
  }
  return null;
}

/** Mac, iPhone and iPad keyboards use ⌘ where others use Ctrl. */
export function isMacLike(userAgent: string): boolean {
  return /Mac|iPhone|iPad|iPod/.test(userAgent);
}

/** A cap as shown: "Mod" → "⌘" on a Mac, "Ctrl" elsewhere. */
export function capText(cap: string, mac: boolean): string {
  return cap === "Mod" ? (mac ? "⌘" : "Ctrl") : cap;
}

/** "⌘K" / "Ctrl+K": a modifier chord as one hint. */
export function chordText(caps: readonly string[], mac: boolean): string {
  return caps.map((c) => capText(c, mac)).join(mac ? "" : "+");
}

// ---------- Everywhere (the app shell) ----------

export type GlobalAction = "palette" | "help";

/** Cmd/Ctrl+K opens the command palette (a chord, so it stays on with single-key shortcuts off). */
export const PALETTE_SHORTCUT: Shortcut<GlobalAction> = { keys: { k: "palette" }, caps: ["Mod", "K"], label: "Jump to a screen, action or transaction", letter: false, mod: true };
/** `?` opens the shortcut help (Shift types it on most layouts). */
export const HELP_SHORTCUT: Shortcut<GlobalAction> = { keys: { "?": "help" }, caps: ["?"], label: "These shortcuts", letter: true, shift: "either" };
export const GLOBAL_SHORTCUTS: readonly Shortcut<GlobalAction>[] = [PALETTE_SHORTCUT, HELP_SHORTCUT];

// ---------- Lists (Review and Transactions: roving tabindex) ----------

export type ListAction = "next" | "previous" | "first" | "last" | "open";

export const LIST_SHORTCUTS: readonly Shortcut<ListAction>[] = [
  { keys: { ArrowDown: "next", ArrowUp: "previous" }, caps: ["↓", "↑"], label: "Move in the list", letter: false, shift: "either", repeats: true },
  { keys: { j: "next", k: "previous" }, caps: ["J", "K"], label: "Next / previous row", letter: true, shift: "either", repeats: true },
  { keys: { Home: "first", End: "last" }, caps: ["Home", "End"], label: "First / last row", letter: false, shift: "either" },
  { keys: { Enter: "open", " ": "open" }, caps: ["Enter"], label: "Open the row", letter: false, shift: "either" },
];

/** The roving-list key a press stands for (focus on a row), or null. */
export function listKey(e: KeyLike, letters = true): ListAction | null {
  return matchShortcut(LIST_SHORTCUTS, e, { letters });
}

// ---------- Review (the open transaction) ----------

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

type ReviewAction = Exclude<ReviewKey["kind"], "help">;
const DIGITS = Object.fromEntries(["1", "2", "3", "4", "5", "6", "7", "8", "9"].map((d) => [d, "digit" as const]));

export const REVIEW_SHORTCUTS: readonly Shortcut<ReviewAction>[] = [
  { keys: { j: "next", k: "previous" }, caps: ["J", "K"], label: "Next / previous transaction", letter: true },
  { keys: DIGITS, caps: ["1–9"], label: "File under that category", letter: true },
  { keys: { "0": "digit" }, caps: ["0"], label: "Uncategorized", letter: true },
  { keys: { m: "more" }, caps: ["M"], label: "More categories", letter: true },
  { keys: { c: "confirm" }, caps: ["C"], label: "Confirm the suggested category", letter: true },
  { keys: { a: "always" }, caps: ["A"], label: "Always categorize this merchant", letter: true },
  { keys: { Enter: "markReviewed" }, caps: ["Enter"], label: "Mark reviewed and open the next", letter: true },
];

/** Esc on the open transaction: back to the list (Review) or close the pane (Transactions). */
export const CLOSE_DETAIL_SHORTCUT: Shortcut<"close"> = { keys: { Escape: "close" }, caps: ["Esc"], label: "Back to the list", letter: false };

/**
 * The review shortcut a key press stands for, or null. A held key (auto-repeat) never acts again, so holding Enter or
 * C reviews one row, not every row it advances to; nor does a key an input method is composing. The caller checks
 * the Keyboard shortcuts setting (every review key is a single key).
 */
export function reviewKey(e: KeyLike): ReviewKey | null {
  if (matchShortcut([HELP_SHORTCUT], e)) return { kind: "help" };
  const action = matchShortcut(REVIEW_SHORTCUTS, e);
  if (!action) return null;
  return action === "digit" ? { kind: "digit", n: Number(e.key) } : { kind: action };
}

// ---------- Transactions ----------

export type SelectionKey =
  /** X: select or unselect the focused row. */
  | { kind: "toggle" }
  /** Shift+X: select from the last toggled row to the focused one. */
  | { kind: "range" }
  /** B: the bulk bar's Set category. */
  | { kind: "bulkMenu" }
  /** Esc: clear the selection. */
  | { kind: "clear" };

/** `/` focuses the search field. */
export const SEARCH_SHORTCUT: Shortcut<"search"> = { keys: { "/": "search" }, caps: ["/"], label: "Search", letter: true, shift: "either" };

export const SELECTION_SHORTCUTS: readonly Shortcut<SelectionKey["kind"]>[] = [
  { keys: { x: "toggle" }, caps: ["X"], label: "Select the row", letter: true },
  { keys: { x: "range" }, caps: ["Shift", "X"], label: "Select up to the row", letter: true, shift: "held" },
  { keys: { b: "bulkMenu" }, caps: ["B"], label: "Set category for the selection", letter: true },
  { keys: { Escape: "clear" }, caps: ["Esc"], label: "Clear the selection", letter: false },
];

/**
 * The selection shortcut a key press stands for (Transactions), or null. Same rules as [reviewKey]: no auto-repeat,
 * no composition, never with Alt/Ctrl/Cmd.
 */
export function selectionKey(e: KeyLike): SelectionKey | null {
  const kind = matchShortcut(SELECTION_SHORTCUTS, e);
  return kind ? { kind } : null;
}

// ---------- Forms ----------

/** Cmd/Ctrl+Enter saves the rule editor from any field. */
export const SAVE_FORM_SHORTCUT: Shortcut<"save"> = { keys: { Enter: "save" }, caps: ["Mod", "Enter"], label: "Save the rule", letter: false, mod: true };

// ---------- The help ----------

export interface ShortcutGroup {
  title: string;
  shortcuts: readonly Shortcut[];
}

/** What `?` lists, by screen: the tables above, in the order a person meets them. */
export const SHORTCUT_GROUPS: readonly ShortcutGroup[] = [
  { title: "Everywhere", shortcuts: GLOBAL_SHORTCUTS },
  { title: "Review and Transactions lists", shortcuts: LIST_SHORTCUTS },
  { title: "Review", shortcuts: [...REVIEW_SHORTCUTS, CLOSE_DETAIL_SHORTCUT] },
  { title: "Transactions", shortcuts: [SEARCH_SHORTCUT, ...SELECTION_SHORTCUTS] },
  { title: "Rule editor", shortcuts: [SAVE_FORM_SHORTCUT] },
];
