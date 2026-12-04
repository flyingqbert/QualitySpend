import { describe, expect, it } from "vitest";
import { allShownSelected, NO_SELECTION, selectAllMatching, selectedCount, selectedShown, selectRange, toggle, toggleShown } from "./selection";

const order = ["a", "b", "c", "d", "e"];
const ids = (s: { ids: ReadonlySet<string> }) => [...s.ids].sort();

describe("selection", () => {
  it("toggles one row and remembers it as the anchor", () => {
    const s = toggle(NO_SELECTION, "b");
    expect(ids(s)).toEqual(["b"]);
    expect(s.anchor).toBe("b");
    expect(ids(toggle(s, "b"))).toEqual([]);
  });
  it("shift selects the range from the anchor, either direction, and adds to what's selected", () => {
    const s = selectRange(toggle(NO_SELECTION, "b"), "d", order);
    expect(ids(s)).toEqual(["b", "c", "d"]);
    expect(ids(selectRange(toggle(NO_SELECTION, "d"), "a", order))).toEqual(["a", "b", "c", "d"]);
    expect(ids(selectRange(toggle(s, "e"), "e", order))).toEqual(["b", "c", "d", "e"]);
  });
  it("shift without an anchor (or one no longer shown) is a plain select", () => {
    expect(ids(selectRange(NO_SELECTION, "c", order))).toEqual(["c"]);
    expect(ids(selectRange({ ...NO_SELECTION, anchor: "gone" }, "c", order))).toEqual(["c"]);
  });
  it("the header box selects every loaded row, then none", () => {
    const s = toggleShown(toggle(NO_SELECTION, "a"), order);
    expect(allShownSelected(s, order)).toBe(true);
    expect(ids(toggleShown(s, order))).toEqual([]);
    expect(allShownSelected(NO_SELECTION, [])).toBe(false);
  });
  it("all matching counts the server's total until a row is unchecked", () => {
    const s = selectAllMatching(toggleShown(NO_SELECTION, order), order);
    expect(selectedCount(s, order, 214)).toBe(214);
    expect(selectedCount(s, order, null)).toBe(5);
    const less = toggle(s, "c");
    expect(less.all).toBe(false);
    expect(selectedCount(less, order, 214)).toBe(4);
  });
  it("rows that left the list stop counting", () => {
    const s = toggleShown(NO_SELECTION, order);
    expect(selectedShown(s, ["a", "e"])).toEqual(["a", "e"]);
    expect(selectedCount(s, ["a", "e"], 2)).toBe(2);
  });
});
