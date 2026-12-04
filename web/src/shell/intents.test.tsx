import { act, render } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { sendIntent, takeIntent, useIntent } from "./intents";

function Screen({ onAddRule }: { onAddRule: () => void }) {
  useIntent("addRule", onAddRule);
  return null;
}

describe("palette intents", () => {
  it("a screen takes an intent sent before it mounted, once", () => {
    sendIntent({ kind: "addRule" });
    const onAddRule = vi.fn();
    const { unmount } = render(<Screen onAddRule={onAddRule} />);
    expect(onAddRule).toHaveBeenCalledTimes(1);
    unmount();
    render(<Screen onAddRule={onAddRule} />);
    expect(onAddRule).toHaveBeenCalledTimes(1);
  });

  it("a screen already showing takes it at once", () => {
    const onAddRule = vi.fn();
    render(<Screen onAddRule={onAddRule} />);
    act(() => sendIntent({ kind: "addRule" }));
    expect(onAddRule).toHaveBeenCalledTimes(1);
  });

  it("another kind is left for its screen; an old one is dropped", () => {
    sendIntent({ kind: "addMoney", goalId: "g1" }, 1_000);
    expect(takeIntent("addRule", 1_000)).toBeNull();
    expect(takeIntent("addMoney", 2_000)).toEqual({ kind: "addMoney", goalId: "g1" });
    sendIntent({ kind: "addRule" }, 1_000);
    expect(takeIntent("addRule", 12_000)).toBeNull();
    expect(takeIntent("addRule", 2_000)).toBeNull();
  });
});
