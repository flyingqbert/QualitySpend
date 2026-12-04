import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { Button } from "./Button";
import { ConfirmDialog } from "./ConfirmDialog";
import { Sheet } from "./Sheet";
import { ToastProvider, useToast } from "./Toast";
import { EmptyState, ErrorState, InlineErrorBanner } from "./States";
import { SkeletonList } from "./Skeleton";

describe("Sheet", () => {
  function Harness() {
    const [open, setOpen] = useState(false);
    return (
      <>
        <Button onClick={() => setOpen(true)}>Pick category</Button>
        <Sheet open={open} onOpenChange={setOpen} title="Category" subtitle="Chipotle · $23.85">
          <Button>Dining out</Button>
        </Sheet>
      </>
    );
  }

  it("opens as a named dialog, closes on Esc and returns focus to the opener", async () => {
    render(<Harness />);
    const opener = screen.getByRole("button", { name: "Pick category" });
    await userEvent.click(opener);
    const dialog = screen.getByRole("dialog", { name: "Category" });
    expect(dialog).toHaveAccessibleDescription("Chipotle · $23.85");
    expect(screen.getByRole("heading", { name: "Category" })).toBeInTheDocument();
    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await waitFor(() => expect(opener).toHaveFocus());
  });

  it("closes from its Close button", async () => {
    render(<Harness />);
    await userEvent.click(screen.getByRole("button", { name: "Pick category" }));
    await userEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});

describe("ConfirmDialog", () => {
  it("is an alertdialog that starts on Cancel; confirm runs the action", async () => {
    const onConfirm = vi.fn();
    render(<ConfirmDialog open onOpenChange={() => {}} title="Unlink BCU?" body="Its purchases stay." confirmLabel="Unlink" onConfirm={onConfirm} destructive />);
    const dialog = screen.getByRole("alertdialog", { name: "Unlink BCU?" });
    expect(dialog).toHaveAccessibleDescription("Its purchases stay.");
    expect(screen.getByRole("button", { name: "Cancel" })).toHaveFocus();
    await userEvent.click(screen.getByRole("button", { name: "Unlink" }));
    expect(onConfirm).toHaveBeenCalledOnce();
  });
});

describe("Toast", () => {
  function Harness({ onUndo }: { onUndo: () => void }) {
    const toast = useToast();
    return <Button onClick={() => toast.show({ message: "Filed Chipotle as Dining out.", actionLabel: "Undo", onAction: onUndo })}>File</Button>;
  }

  it("announces in a status region and runs Undo", async () => {
    const onUndo = vi.fn();
    render(
      <ToastProvider>
        <Harness onUndo={onUndo} />
      </ToastProvider>,
    );
    await userEvent.click(screen.getByRole("button", { name: "File" }));
    expect(screen.getByRole("status")).toHaveTextContent("Filed Chipotle as Dining out.");
    await userEvent.click(screen.getByRole("button", { name: "Undo" }));
    expect(onUndo).toHaveBeenCalledOnce();
    expect(screen.getByRole("status")).toBeEmptyDOMElement();
  });

  it("hides itself after its duration", async () => {
    vi.useFakeTimers();
    try {
      function Auto() {
        const toast = useToast();
        return <button onClick={() => toast.show({ message: "Saved.", duration: 1000 })}>Save</button>;
      }
      render(
        <ToastProvider>
          <Auto />
        </ToastProvider>,
      );
      act(() => screen.getByRole("button", { name: "Save" }).click());
      expect(screen.getByRole("status")).toHaveTextContent("Saved.");
      act(() => vi.advanceTimersByTime(1000));
      expect(screen.getByRole("status")).toBeEmptyDOMElement();
    } finally {
      vi.useRealTimers();
    }
  });

  it("useToast outside a provider fails loudly", () => {
    function Orphan() {
      useToast();
      return null;
    }
    vi.spyOn(console, "error").mockImplementation(() => {});
    expect(() => render(<Orphan />)).toThrow(/ToastProvider/);
  });
});

describe("states", () => {
  it("ErrorState shows the read message and retries", async () => {
    const onRetry = vi.fn();
    render(<ErrorState message="Couldn't reach QualitySpend. Try again." onRetry={onRetry} />);
    expect(screen.getByRole("heading", { name: "Couldn't load this" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Couldn't reach QualitySpend. Try again.");
    await userEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(onRetry).toHaveBeenCalledOnce();
  });

  it("InlineErrorBanner announces its message and offers Retry", () => {
    render(<InlineErrorBanner message="You're offline." onRetry={() => {}} />);
    expect(screen.getByRole("status")).toHaveTextContent("You're offline.");
    expect(screen.getByRole("button", { name: "Retry" })).toBeInTheDocument();
  });

  it("EmptyState shows its action only with a handler", () => {
    const { rerender } = render(<EmptyState title="No transactions match" body="Clear the filters." actionLabel="Clear filters" />);
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
    rerender(<EmptyState title="No transactions match" body="Clear the filters." actionLabel="Clear filters" onAction={() => {}} />);
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
  });

  it("SkeletonList is one labelled loading status", () => {
    render(<SkeletonList rows={2} />);
    expect(screen.getByRole("status", { name: "Loading" })).toBeInTheDocument();
  });
});
