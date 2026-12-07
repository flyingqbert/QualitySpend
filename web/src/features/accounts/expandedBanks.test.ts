import { act, renderHook } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import golden from "../../../test/golden/accounts.json";
import { banksExpandedStore, useBanksExpanded } from "./expandedBanks";

/** The web port of `BanksExpandedStore`: same key and ids as :shared, collapsed by default, per screen. */
describe("banks expanded store", () => {
  afterEach(() => localStorage.clear());

  it("nothing stored (or junk) is collapsed on both screens", () => {
    expect(banksExpandedStore.isExpanded("overview")).toBe(false);
    expect(banksExpandedStore.isExpanded("accounts")).toBe(false);
    localStorage.setItem(golden.banksSummary.expandedPrefKey, "{not json");
    expect(banksExpandedStore.isExpanded("accounts")).toBe(false);
  });

  it("each screen keeps its own flag under the shared key", () => {
    banksExpandedStore.setExpanded("overview", true);
    expect(banksExpandedStore.isExpanded("overview")).toBe(true);
    expect(banksExpandedStore.isExpanded("accounts")).toBe(false);
    banksExpandedStore.setExpanded("accounts", true);
    expect(JSON.parse(localStorage.getItem(golden.banksSummary.expandedPrefKey)!)).toEqual(golden.banksSummary.screens.slice().sort());
    banksExpandedStore.setExpanded("overview", false);
    expect(JSON.parse(localStorage.getItem("banks_expanded")!)).toEqual(["accounts"]);
  });

  it("the hook toggles its screen and follows other tabs", () => {
    const { result } = renderHook(() => useBanksExpanded("accounts"));
    expect(result.current[0]).toBe(false);
    act(() => result.current[1]());
    expect(result.current[0]).toBe(true);
    act(() => {
      localStorage.setItem("banks_expanded", "[]");
      window.dispatchEvent(new StorageEvent("storage", { key: "banks_expanded" }));
    });
    expect(result.current[0]).toBe(false);
  });
});
