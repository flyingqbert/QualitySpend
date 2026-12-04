import { act, render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import { setShortcutsEnabled, SHORTCUTS_KEY, shortcutsEnabled, useShortcuts } from "./shortcuts";

/** Accounts › Keyboard shortcuts (WCAG 2.1.4): on by default, off is remembered per browser, every reader follows. */

function Reader({ name }: { name: string }) {
  const [on] = useShortcuts();
  return (
    <p>
      {name}: {on ? "on" : "off"}
    </p>
  );
}

beforeEach(() => localStorage.clear());

describe("keyboard shortcuts setting", () => {
  it("is on until turned off, and off is stored", () => {
    expect(shortcutsEnabled()).toBe(true);
    setShortcutsEnabled(false);
    expect(localStorage.getItem(SHORTCUTS_KEY)).toBe("off");
    expect(shortcutsEnabled()).toBe(false);
    setShortcutsEnabled(true);
    expect(localStorage.getItem(SHORTCUTS_KEY)).toBeNull();
  });

  it("re-renders every reader when changed here or in another tab", () => {
    render(
      <>
        <Reader name="review" />
        <Reader name="transactions" />
      </>,
    );
    expect(screen.getByText("review: on")).toBeInTheDocument();
    act(() => setShortcutsEnabled(false));
    expect(screen.getByText("review: off")).toBeInTheDocument();
    expect(screen.getByText("transactions: off")).toBeInTheDocument();
    act(() => {
      localStorage.removeItem(SHORTCUTS_KEY);
      window.dispatchEvent(new StorageEvent("storage", { key: SHORTCUTS_KEY }));
    });
    expect(screen.getByText("review: on")).toBeInTheDocument();
  });

  it("storage that throws reads as on", () => {
    const broken = { getItem: () => { throw new Error("denied"); } };
    expect(shortcutsEnabled(broken)).toBe(true);
  });
});
