import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useRef, useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Button } from "./Button";
import { Sheet } from "./Sheet";
import { isToastTarget, ToastProvider, useToast, useToastClearance } from "./Toast";

/**
 * The toast's layout contract with the page (--toast-room, --toast-clearance) and with overlays (a tap on a toast is
 * never "outside" a Sheet). jsdom has no layout, so rects come from data-test-* attributes / the toast's text length.
 */

const root = () => document.documentElement.style;
const rect = (top: number, height: number) => ({ top, bottom: top + height, height, left: 0, right: 400, width: 400, x: 0, y: top, toJSON: () => ({}) }) as DOMRect;

beforeEach(() => {
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (this: HTMLElement) {
    // A toast: 48px, 64px when its message is long (wraps).
    if (this.matches("div[data-toast]")) return rect(700, (this.textContent ?? "").length > 40 ? 64 : 48);
    const top = this.dataset.testTop;
    return top ? rect(Number(top), 60) : rect(0, 0);
  });
  // Run rAF callbacks now, so measuring and uncovering happen inside act().
  vi.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
    cb(0);
    return 1;
  });
});
afterEach(() => {
  vi.restoreAllMocks();
  root().removeProperty("--toast-room");
  root().removeProperty("--toast-clearance");
});

function Shower() {
  const toast = useToast();
  return (
    <>
      <Button onClick={() => toast.show({ message: "Saved." })}>Short</Button>
      <Button onClick={() => toast.show({ message: "Filed Chipotle as Dining out. Next: Amazon, $34.99.", actionLabel: "Undo" })}>Long</Button>
    </>
  );
}

describe("--toast-room", () => {
  it("is set while a toast shows (its height + 16px), recomputed when it's replaced, cleared on dismiss", async () => {
    render(
      <ToastProvider>
        <Shower />
      </ToastProvider>,
    );
    expect(root().getPropertyValue("--toast-room")).toBe("");
    await userEvent.click(screen.getByRole("button", { name: "Short" }));
    expect(root().getPropertyValue("--toast-room")).toBe("64px");
    await userEvent.click(screen.getByRole("button", { name: "Long" }));
    expect(root().getPropertyValue("--toast-room")).toBe("80px");
    await userEvent.click(screen.getByRole("button", { name: "Dismiss" }));
    expect(screen.getByRole("status")).toBeEmptyDOMElement();
    expect(root().getPropertyValue("--toast-room")).toBe("");
  });

  it("is cleared when the provider unmounts with a toast showing", async () => {
    const { unmount } = render(
      <ToastProvider>
        <Shower />
      </ToastProvider>,
    );
    await userEvent.click(screen.getByRole("button", { name: "Short" }));
    expect(root().getPropertyValue("--toast-room")).toBe("64px");
    unmount();
    expect(root().getPropertyValue("--toast-room")).toBe("");
  });
});

describe("--toast-clearance", () => {
  function Footer({ top }: { top: number }) {
    const ref = useRef<HTMLDivElement>(null);
    useToastClearance(ref);
    return <div ref={ref} data-test-top={top} />;
  }
  function Two() {
    const [first, setFirst] = useState(true);
    const [second, setSecond] = useState(true);
    return (
      <>
        <button onClick={() => setFirst(false)}>Close first</button>
        <button onClick={() => setSecond(false)}>Close second</button>
        {first ? <Footer top={window.innerHeight - 80} /> : null}
        {second ? <Footer top={window.innerHeight - 120} /> : null}
      </>
    );
  }

  it("is the highest of the mounted footers, follows the one left, and is removed with the last", async () => {
    render(<Two />);
    expect(root().getPropertyValue("--toast-clearance")).toBe("120px");
    await userEvent.click(screen.getByRole("button", { name: "Close second" }));
    expect(root().getPropertyValue("--toast-clearance")).toBe("80px");
    await userEvent.click(screen.getByRole("button", { name: "Close first" }));
    expect(root().getPropertyValue("--toast-clearance")).toBe("");
  });
});

describe("isToastTarget", () => {
  it("is true inside a toast, on a detached toast too, and false elsewhere", () => {
    const toast = document.createElement("div");
    toast.setAttribute("data-toast", "");
    const undo = document.createElement("button");
    toast.append(undo);
    // Never attached: like Undo's button after the toast it removed.
    expect(isToastTarget(undo)).toBe(true);
    expect(isToastTarget(document.body)).toBe(false);
    expect(isToastTarget(null)).toBe(false);
  });
});

describe("Sheet under a toast", () => {
  function Page() {
    const [open, setOpen] = useState(true);
    const toast = useToast();
    return (
      <>
        <p>Outside</p>
        <Sheet open={open} onOpenChange={setOpen} title="Chipotle">
          <Button onClick={() => toast.show({ message: "Chipotle left out of budgets.", actionLabel: "Undo", onAction: () => {} })}>Leave out</Button>
        </Sheet>
      </>
    );
  }
  // Radix's modal layer sets pointer-events: none outside it; the toast opts back in (in CSS jsdom doesn't apply).
  const user = () => userEvent.setup({ pointerEventsCheck: 0 });

  it("stays open when Undo (which removes the toast) or Dismiss is tapped", async () => {
    render(
      <ToastProvider>
        <Page />
      </ToastProvider>,
    );
    const u = user();
    await u.click(screen.getByRole("button", { name: "Leave out" }));
    await u.click(screen.getByRole("button", { name: "Undo" }));
    expect(screen.getByRole("status")).toBeEmptyDOMElement();
    await act(() => new Promise((r) => setTimeout(r, 10)));
    expect(screen.getByRole("dialog", { name: "Chipotle" })).toBeInTheDocument();

    await u.click(screen.getByRole("button", { name: "Leave out" }));
    await u.click(screen.getByRole("button", { name: "Dismiss" }));
    await act(() => new Promise((r) => setTimeout(r, 10)));
    expect(screen.getByRole("dialog", { name: "Chipotle" })).toBeInTheDocument();
  });

  it("closes on a real tap outside", async () => {
    render(
      <ToastProvider>
        <Page />
      </ToastProvider>,
    );
    await user().click(screen.getByText("Outside"));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });
});
