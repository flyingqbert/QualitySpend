import { describe, expect, it } from "vitest";
import { inShortcutScope, reviewKey, selectionKey, SHORTCUT_SCOPE, type KeyLike } from "./keys";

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
