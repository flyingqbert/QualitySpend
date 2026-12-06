import { act, render, renderHook, screen } from "@testing-library/react";
import { renderToString } from "react-dom/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { HIDDEN_AMOUNTS, amountVisibility, togglePeek } from "@/display/hiddenAmounts";
import { HIDE_BALANCES_KEY, readHideBalances, useAmountPeek, useHideBalances, writeHideBalances } from "./hideBalances";

/**
 * Hide balances on the web (shared `HiddenAmounts` rules): the pref (null until read = hidden), and the per-screen peek:
 * one group at a time, `PEEK_MILLIS`, masked again on a hidden tab and on any pref change.
 */

beforeEach(() => localStorage.clear());
afterEach(() => vi.useRealTimers());

describe("the rules", () => {
  it("a null pref (not read yet) masks, even a peeking group; off shows; on shows only the peeking group", () => {
    expect(amountVisibility(null)).toBe("hidden");
    expect(amountVisibility(null, true)).toBe("hidden");
    expect(amountVisibility(false)).toBe("shown");
    expect(amountVisibility(true)).toBe("hidden");
    expect(amountVisibility(true, true)).toBe("shown");
  });
  it("togglePeek: another group replaces the peek; the same group masks it", () => {
    expect(togglePeek(null, "a")).toBe("a");
    expect(togglePeek("a", "b")).toBe("b");
    expect(togglePeek("a", "a")).toBeNull();
  });
});

describe("the pref", () => {
  it("is off by default under hide_balances, and round-trips", () => {
    expect(HIDE_BALANCES_KEY).toBe("hide_balances");
    expect(readHideBalances()).toBe(false);
    writeHideBalances(true);
    expect(localStorage.getItem("hide_balances")).toBe("true");
    expect(readHideBalances()).toBe(true);
    expect(readHideBalances({ getItem: () => { throw new Error("blocked"); } })).toBe(false);
  });

  it("still switches for this tab when storage refuses the write, and says it wasn't stored", () => {
    const refusing = { setItem: () => { throw new Error("QuotaExceededError"); } };
    const { result } = renderHook(() => useHideBalances());
    let stored = true;
    act(() => { stored = writeHideBalances(true, refusing); });
    expect(stored).toBe(false);
    expect(result.current[0]).toBe(true);
    expect(readHideBalances({ getItem: () => { throw new Error("blocked"); } })).toBe(true);
    act(() => { stored = writeHideBalances(false); }); // storage works again: stored, the tab-only value is dropped
    expect(stored).toBe(true);
    expect(result.current[0]).toBe(false);
    expect(localStorage.getItem(HIDE_BALANCES_KEY)).toBe("false");
  });

  it("is null in the static HTML (server render), whatever is stored", () => {
    localStorage.setItem(HIDE_BALANCES_KEY, "false");
    function Probe() {
      const [on] = useHideBalances();
      return <span>{String(on)}</span>;
    }
    expect(renderToString(<Probe />)).toContain("null");
  });

  it("follows this tab's writes and another tab's storage event", () => {
    const { result } = renderHook(() => useHideBalances());
    expect(result.current[0]).toBe(false);
    act(() => result.current[1](true));
    expect(result.current[0]).toBe(true);
    act(() => {
      localStorage.setItem(HIDE_BALANCES_KEY, "false");
      window.dispatchEvent(new StorageEvent("storage", { key: HIDE_BALANCES_KEY }));
    });
    expect(result.current[0]).toBe(false);
  });
});

describe("useAmountPeek", () => {
  it("peeks one group for PEEK_MILLIS, then masks it", () => {
    vi.useFakeTimers();
    const { result } = renderHook(() => useAmountPeek<string>(true));
    expect(result.current.masked).toBe(true);
    expect(result.current.visibility("a")).toBe("hidden");
    act(() => result.current.toggle("a"));
    expect(result.current.visibility("a")).toBe("shown");
    act(() => vi.advanceTimersByTime(HIDDEN_AMOUNTS.PEEK_MILLIS - 1));
    expect(result.current.peeking).toBe("a");
    act(() => vi.advanceTimersByTime(1));
    expect(result.current.peeking).toBeNull();
    expect(result.current.visibility("a")).toBe("hidden");
  });

  it("one group at a time; the same Eye masks it at once; a new peek gets the full time", () => {
    vi.useFakeTimers();
    const { result } = renderHook(() => useAmountPeek<string>(true));
    act(() => result.current.toggle("a"));
    act(() => vi.advanceTimersByTime(4_000));
    act(() => result.current.toggle("b"));
    expect(result.current.visibility("a")).toBe("hidden");
    expect(result.current.visibility("b")).toBe("shown");
    act(() => vi.advanceTimersByTime(4_000));
    expect(result.current.peeking).toBe("b");
    act(() => result.current.toggle("b"));
    expect(result.current.peeking).toBeNull();
  });

  it("a pref change clears the peek (off → everything shows, on again → everything masked)", () => {
    const { result, rerender } = renderHook(({ pref }) => useAmountPeek<string>(pref), { initialProps: { pref: true as boolean | null } });
    act(() => result.current.toggle("a"));
    expect(result.current.peeking).toBe("a");
    rerender({ pref: false });
    expect(result.current.peeking).toBeNull();
    expect(result.current.masked).toBe(false);
    expect(result.current.visibility("b")).toBe("shown");
    rerender({ pref: true });
    expect(result.current.peeking).toBeNull();
    expect(result.current.visibility("a")).toBe("hidden");
  });

  it("a null pref never peeks and still shows the Eye (masked until read)", () => {
    const { result } = renderHook(() => useAmountPeek<string>(null));
    expect(result.current.masked).toBe(true);
    act(() => result.current.toggle("a"));
    expect(result.current.visibility("a")).toBe("hidden");
  });

  it("the tab going to the background masks everything", () => {
    const { result } = renderHook(() => useAmountPeek<string>(true));
    act(() => result.current.toggle("a"));
    const state = vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
    act(() => {
      document.dispatchEvent(new Event("visibilitychange"));
    });
    expect(result.current.peeking).toBeNull();
    state.mockRestore();
  });

  it("leaving the screen masks (peek state is never stored)", () => {
    const first = renderHook(() => useAmountPeek<string>(true));
    act(() => first.result.current.toggle("a"));
    first.unmount();
    const again = renderHook(() => useAmountPeek<string>(true));
    expect(again.result.current.peeking).toBeNull();
  });
});

describe("PeekButton", () => {
  it("Eye + Show while masked, EyeOff + Hide while peeking (icon and words, never color alone)", async () => {
    const { PeekButton } = await import("@/ui");
    const { rerender } = render(<PeekButton peeking={false} onClick={() => {}} showLabel="Show balance for Visa" hideLabel="Hide balance for Visa" />);
    expect(screen.getByRole("button", { name: "Show balance for Visa" })).toBeInTheDocument();
    rerender(<PeekButton peeking onClick={() => {}} />);
    expect(screen.getByRole("button", { name: "Hide amounts" })).toBeInTheDocument();
  });
});
