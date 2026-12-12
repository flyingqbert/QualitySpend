import { act, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { localToday, msToNextDay, useLocalToday } from "./today";

/**
 * `useLocalToday` (shared `LocalDateTicker`'s twin, Upcoming plan §2.6): the date moves when the tab comes back, on
 * window focus and at local midnight; unmounting removes its listeners and its timer.
 */

const SAT = new Date(2026, 10, 28, 15, 0, 0);
const SUN_MORNING = new Date(2026, 10, 29, 8, 0, 0);

describe("useLocalToday", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(SAT);
  });
  afterEach(() => vi.useRealTimers());

  it("localToday and the delay to the next local midnight", () => {
    expect(localToday(SAT)).toBe("2026-11-28");
    expect(msToNextDay(new Date(2026, 10, 28, 23, 59, 0))).toBe(61_000);
    expect(msToNextDay(new Date(2026, 10, 28, 23, 59, 59, 900))).toBe(1_100);
  });

  it("reads the date again when the tab comes back", () => {
    const { result } = renderHook(() => useLocalToday());
    expect(result.current).toBe("2026-11-28");
    vi.setSystemTime(SUN_MORNING);
    act(() => void document.dispatchEvent(new Event("visibilitychange")));
    expect(result.current).toBe("2026-11-29");
  });

  it("reads the date again on window focus", () => {
    const { result } = renderHook(() => useLocalToday());
    vi.setSystemTime(SUN_MORNING);
    act(() => void window.dispatchEvent(new Event("focus")));
    expect(result.current).toBe("2026-11-29");
  });

  it("moves at local midnight, and again the night after", () => {
    const { result } = renderHook(() => useLocalToday());
    act(() => void vi.advanceTimersByTime(msToNextDay(SAT) - 1_000));
    expect(result.current).toBe("2026-11-28");
    act(() => void vi.advanceTimersByTime(1_000));
    expect(result.current).toBe("2026-11-29");
    act(() => void vi.advanceTimersByTime(24 * 60 * 60 * 1_000));
    expect(result.current).toBe("2026-11-30");
  });

  it("unmounting removes the listeners and the timer", () => {
    const removeDoc = vi.spyOn(document, "removeEventListener");
    const removeWin = vi.spyOn(window, "removeEventListener");
    const { unmount } = renderHook(() => useLocalToday());
    expect(vi.getTimerCount()).toBe(1);
    unmount();
    expect(vi.getTimerCount()).toBe(0);
    expect(removeDoc).toHaveBeenCalledWith("visibilitychange", expect.any(Function));
    expect(removeWin).toHaveBeenCalledWith("focus", expect.any(Function));
    removeDoc.mockRestore();
    removeWin.mockRestore();
  });
});
