import { describe, expect, it } from "vitest";
import {
  chordText,
  CLOSE_DETAIL_SHORTCUT,
  GLOBAL_SHORTCUTS,
  inShortcutScope,
  isMacLike,
  LIST_SHORTCUTS,
  listKey,
  matchShortcut,
  REVIEW_SHORTCUTS,
  reviewKey,
  SAVE_FORM_SHORTCUT,
  SEARCH_SHORTCUT,
  SELECTION_SHORTCUTS,
  selectionKey,
  SHORTCUT_GROUPS,
  SHORTCUT_SCOPE,
  type KeyLike,
  type Shortcut,
} from "./keys";

type Mods = Partial<Omit<KeyLike, "key">>;
const base = { altKey: false, ctrlKey: false, metaKey: false, shiftKey: false };
const key = (k: string, mods: Mods = {}) => reviewKey({ key: k, ...base, ...mods });
const sel = (k: string, mods: Mods = {}) => selectionKey({ key: k, ...base, ...mods });

describe("keys", () => {
  it("maps the single keys", () => {
    expect(key("Enter")).toEqual({ kind: "markReviewed" });
    expect(key("c")).toEqual({ kind: "confirm" });
    expect(key("C")).toEqual({ kind: "confirm" }); // Caps Lock
    expect(key("a")).toEqual({ kind: "always" });
    expect(key("m")).toEqual({ kind: "more" });
    expect(key("j")).toEqual({ kind: "next" });
    expect(key("k")).toEqual({ kind: "previous" });
    expect(key("0")).toEqual({ kind: "digit", n: 0 });
    expect(key("7")).toEqual({ kind: "digit", n: 7 });
    expect(key("?", { shiftKey: true })).toEqual({ kind: "help" });
  });
  it("never takes browser or screen-reader keys", () => {
    expect(key("c", { metaKey: true })).toBeNull();
    expect(key("c", { ctrlKey: true })).toBeNull();
    expect(key("1", { altKey: true })).toBeNull();
    expect(key("C", { shiftKey: true })).toBeNull();
    expect(key("Tab")).toBeNull();
    expect(key(" ")).toBeNull();
    expect(key("ArrowDown")).toBeNull();
    expect(key("Escape")).toBeNull();
  });
  it("ignores a held key (auto-repeat) and input-method composition", () => {
    expect(key("Enter", { repeat: true })).toBeNull();
    expect(key("c", { repeat: true })).toBeNull();
    expect(key("a", { repeat: true })).toBeNull();
    expect(key("3", { repeat: true })).toBeNull();
    expect(key("1", { isComposing: true })).toBeNull();
    expect(key("Enter", { nativeEvent: { isComposing: true } })).toBeNull();
    expect(key("Process")).toBeNull();
  });
  it("fire only on a row or the detail container, never on a control or field", () => {
    document.body.innerHTML = `<ul><li data-row data-id="x" tabindex="0"><button>in row</button></li></ul>
      <aside ${SHORTCUT_SCOPE} tabindex="-1"><h2 ${SHORTCUT_SCOPE} tabindex="-1">Chipotle</h2><input /><button>Mark reviewed</button></aside>`;
    expect(inShortcutScope(document.querySelector("li"))).toBe(true);
    expect(inShortcutScope(document.querySelector("aside"))).toBe(true);
    expect(inShortcutScope(document.querySelector("h2"))).toBe(true);
    expect(inShortcutScope(document.querySelector("input"))).toBe(false);
    expect(inShortcutScope(document.querySelector("aside button"))).toBe(false);
    expect(inShortcutScope(document.querySelector("li button"))).toBe(false);
  });
});

describe("selection keys", () => {
  it("X toggles, Shift+X extends, B opens Set category, Esc clears", () => {
    expect(sel("x")).toEqual({ kind: "toggle" });
    expect(sel("X")).toEqual({ kind: "toggle" }); // Caps Lock
    expect(sel("X", { shiftKey: true })).toEqual({ kind: "range" });
    expect(sel("b")).toEqual({ kind: "bulkMenu" });
    expect(sel("Escape")).toEqual({ kind: "clear" });
  });
  it("never takes browser keys, held keys or composition", () => {
    expect(sel("x", { metaKey: true })).toBeNull();
    expect(sel("x", { ctrlKey: true })).toBeNull();
    expect(sel("b", { shiftKey: true })).toBeNull();
    expect(sel("Escape", { shiftKey: true })).toBeNull();
    expect(sel("x", { repeat: true })).toBeNull();
    expect(sel("x", { isComposing: true })).toBeNull();
    expect(sel("j")).toBeNull();
    // X isn't a review key: Review leaves it to the list.
    expect(key("x")).toBeNull();
  });
});

describe("list keys (roving tabindex)", () => {
  const list = (k: string, mods: Mods = {}, letters = true) => listKey({ key: k, ...base, ...mods }, letters);
  it("arrows and J/K move, Home/End jump, Enter and Space open", () => {
    expect(list("ArrowDown")).toBe("next");
    expect(list("ArrowUp")).toBe("previous");
    expect(list("j")).toBe("next");
    expect(list("K")).toBe("previous");
    expect(list("Home")).toBe("first");
    expect(list("End")).toBe("last");
    expect(list("Enter")).toBe("open");
    expect(list(" ")).toBe("open");
  });
  it("a held arrow keeps moving; J/K go with Keyboard shortcuts off, arrows stay", () => {
    expect(list("ArrowDown", { repeat: true })).toBe("next");
    expect(list("j", {}, false)).toBeNull();
    expect(list("ArrowDown", {}, false)).toBe("next");
    expect(list("Enter", {}, false)).toBe("open");
  });
  it("never with Ctrl, Cmd or Alt", () => {
    expect(list("ArrowDown", { altKey: true })).toBeNull();
    expect(list("j", { ctrlKey: true })).toBeNull();
    expect(list("Enter", { metaKey: true })).toBeNull();
  });
});

describe("chords and the global keys", () => {
  const global = (k: string, mods: Mods, opts: { mac?: boolean; letters?: boolean } = {}) => matchShortcut(GLOBAL_SHORTCUTS, { key: k, ...base, ...mods }, opts);
  it("Mod+K is ⌘K on a Mac and Ctrl+K elsewhere, never the other", () => {
    expect(global("k", { metaKey: true }, { mac: true })).toBe("palette");
    expect(global("k", { ctrlKey: true }, { mac: true })).toBeNull(); // Ctrl+K deletes to the line's end in Mac text fields
    expect(global("k", { ctrlKey: true }, { mac: false })).toBe("palette");
    expect(global("k", { metaKey: true }, { mac: false })).toBeNull();
    expect(global("k", {}, { mac: true })).toBeNull();
    expect(global("k", { metaKey: true, shiftKey: true }, { mac: true })).toBeNull();
  });
  it("the palette chord stays on with Keyboard shortcuts off; `?` doesn't", () => {
    expect(global("k", { metaKey: true }, { mac: true, letters: false })).toBe("palette");
    expect(global("?", { shiftKey: true }, { letters: false })).toBeNull();
    expect(global("?", { shiftKey: true })).toBe("help");
    expect(global("?", {})).toBe("help"); // layouts that type ? without Shift
  });
  it("Cmd/Ctrl+Enter saves the rule editor; Enter alone doesn't", () => {
    const save = (mods: Mods, mac: boolean) => matchShortcut([SAVE_FORM_SHORTCUT], { key: "Enter", ...base, ...mods }, { mac });
    expect(save({ metaKey: true }, true)).toBe("save");
    expect(save({ ctrlKey: true }, false)).toBe("save");
    expect(save({}, true)).toBeNull();
  });
  it("`/` searches, with or without Shift (layouts differ); Esc closes the details", () => {
    expect(matchShortcut([SEARCH_SHORTCUT], { key: "/", ...base })).toBe("search");
    expect(matchShortcut([SEARCH_SHORTCUT], { key: "/", ...base, shiftKey: true })).toBe("search");
    expect(matchShortcut([SEARCH_SHORTCUT], { key: "/", ...base, metaKey: true })).toBeNull();
    expect(matchShortcut([CLOSE_DETAIL_SHORTCUT], { key: "Escape", ...base })).toBe("close");
  });
  it("names the modifier for this platform", () => {
    expect(isMacLike("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)")).toBe(true);
    expect(isMacLike("Mozilla/5.0 (iPad; CPU OS 18_0 like Mac OS X)")).toBe(true);
    expect(isMacLike("Mozilla/5.0 (Windows NT 10.0; Win64; x64)")).toBe(false);
    expect(chordText(["Mod", "K"], true)).toBe("⌘K");
    expect(chordText(["Mod", "K"], false)).toBe("Ctrl+K");
  });
});

/**
 * The help can't drift: it is drawn from these tables, and every table row's keys act as listed through the same
 * matcher the handlers call. A key added to a handler without a row, or a row whose keys do nothing, fails here.
 */
describe("the `?` help is the handlers' own table", () => {
  const press = (s: Shortcut, key: string): KeyLike => ({
    key: s.shift === "held" ? key.toUpperCase() : key,
    ...base,
    shiftKey: s.shift === "held",
    ...(s.mod ? { metaKey: true } : {}),
  });
  it("every listed key does what its row says", () => {
    for (const g of SHORTCUT_GROUPS) {
      for (const s of g.shortcuts) {
        expect(Object.keys(s.keys).length, s.label).toBeGreaterThan(0);
        for (const [key, action] of Object.entries(s.keys)) expect(matchShortcut([s], press(s, key), { mac: true }), `${g.title}: ${s.label} (${key})`).toBe(action);
      }
    }
  });
  it("lists every table the handlers match, each row once", () => {
    const listed = SHORTCUT_GROUPS.flatMap((g) => g.shortcuts);
    for (const s of [...GLOBAL_SHORTCUTS, ...LIST_SHORTCUTS, ...REVIEW_SHORTCUTS, CLOSE_DETAIL_SHORTCUT, SEARCH_SHORTCUT, ...SELECTION_SHORTCUTS, SAVE_FORM_SHORTCUT]) {
      expect(listed.filter((x) => x === s), s.label).toHaveLength(1);
    }
  });
  it("covers every review and selection action", () => {
    const actions = (list: readonly Shortcut[]) => new Set(list.flatMap((s) => Object.values(s.keys)));
    expect([...actions(REVIEW_SHORTCUTS)].sort()).toEqual(["always", "confirm", "digit", "markReviewed", "more", "next", "previous"]);
    expect([...actions(SELECTION_SHORTCUTS)].sort()).toEqual(["bulkMenu", "clear", "range", "toggle"]);
    expect([...actions(LIST_SHORTCUTS)].sort()).toEqual(["first", "last", "next", "open", "previous"]);
  });
  it("every review key a handler sees maps to a listed row", () => {
    for (const k of ["j", "k", "1", "5", "9", "0", "m", "c", "a", "Enter"]) {
      const r = reviewKey({ key: k, ...base });
      expect(r, k).not.toBeNull();
      expect(REVIEW_SHORTCUTS.some((s) => Object.prototype.hasOwnProperty.call(s.keys, k.length === 1 ? k.toLowerCase() : k)), k).toBe(true);
    }
  });
});
