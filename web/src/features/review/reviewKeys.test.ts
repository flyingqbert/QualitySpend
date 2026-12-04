import { describe, expect, it } from "vitest";
import fixture from "../../../test/fixtures/transactions.json";
import type { Txn } from "@/data/txnFilter";
import { inShortcutScope, nextInQueue, previousInQueue, reviewKey, SHORTCUT_SCOPE } from "./reviewKeys";

const queue = (fixture.items as Txn[]).filter((t) => t.needsReview);
const ids = (ts: (Txn | null)[]) => ts.map((t) => t?.id ?? null);
const key = (k: string, mods: Partial<{ altKey: boolean; ctrlKey: boolean; metaKey: boolean; shiftKey: boolean; repeat: boolean; isComposing: boolean; nativeEvent: { isComposing: boolean } }> = {}) =>
  reviewKey({ key: k, altKey: false, ctrlKey: false, metaKey: false, shiftKey: false, ...mods });

describe("queue order", () => {
  it("next is the row after, wrapping to the top, skipping what the caller skips", () => {
    expect(ids([nextInQueue(queue, "txn-chipotle")])).toEqual(["txn-amazon"]);
    expect(ids([nextInQueue(queue, "txn-barnes")])).toEqual(["txn-chipotle"]);
    expect(ids([nextInQueue(queue, "txn-gone")])).toEqual(["txn-chipotle"]);
    expect(ids([nextInQueue(queue, "txn-chipotle", (t) => t.id === "txn-amazon")])).toEqual(["txn-caribou"]);
    expect(nextInQueue(queue.slice(0, 1), "txn-chipotle")).toBeNull();
  });
  it("previous stops at the top", () => {
    expect(ids([previousInQueue(queue, "txn-amazon"), previousInQueue(queue, "txn-chipotle")])).toEqual(["txn-chipotle", null]);
  });
});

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
