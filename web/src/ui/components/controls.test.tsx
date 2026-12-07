import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { Button } from "./Button";
import { IconButton } from "./IconButton";
import { NavigationRow } from "./NavigationRow";
import { OptionGroup, OptionRow } from "./OptionRow";
import { SegmentedControl } from "./SegmentedControl";
import { LabeledSwitch } from "./Switch";
import { MoneyField, TextField } from "./TextField";
import { NeedsReviewChip, PendingChip, SuggestedChip } from "./Chips";

describe("Button", () => {
  it("clicks when idle", async () => {
    const onClick = vi.fn();
    render(<Button onClick={onClick}>Sync now</Button>);
    await userEvent.click(screen.getByRole("button", { name: "Sync now" }));
    expect(onClick).toHaveBeenCalledOnce();
  });

  it("while loading shows loadingText, is busy and ignores clicks", async () => {
    const onClick = vi.fn();
    render(
      <Button onClick={onClick} loading loadingText="Syncing…">
        Sync now
      </Button>,
    );
    const button = screen.getByRole("button", { name: "Syncing…" });
    expect(button).toHaveAttribute("aria-busy", "true");
    expect(button).toHaveAttribute("aria-disabled", "true");
    await userEvent.click(button);
    expect(onClick).not.toHaveBeenCalled();
  });

  it("defaults to type=button so it never submits a form by accident", () => {
    render(<Button>Save</Button>);
    expect(screen.getByRole("button")).toHaveAttribute("type", "button");
  });
});

describe("IconButton", () => {
  it("is named by its required label", () => {
    render(<IconButton icon="Close" label="Close" />);
    expect(screen.getByRole("button", { name: "Close" })).toBeInTheDocument();
  });
});

describe("NavigationRow", () => {
  it("is a link with href and a button with onClick, each with one name", async () => {
    const onClick = vi.fn();
    render(
      <>
        <NavigationRow title="Manage categories" href="/categories/" />
        <NavigationRow title="Rules" trailing="3" onClick={onClick} />
      </>,
    );
    // A Next Link (client navigation); outside the app's config (`trailingSlash`) it drops the slash.
    expect(screen.getByRole("link", { name: "Manage categories" })).toHaveAttribute("href", expect.stringMatching(/^\/categories\/?$/));
    await userEvent.click(screen.getByRole("button", { name: "Rules 3" }));
    expect(onClick).toHaveBeenCalledOnce();
  });

  it("expanded mode with leading and supporting slots: one name, aria-expanded and aria-controls", async () => {
    const onClick = vi.fn();
    const { rerender } = render(
      <NavigationRow
        title="3 banks connected"
        leading={<span data-testid="tile" />}
        supporting={<span>Connected · synced 2 min ago</span>}
        accessibilityLabel="3 banks connected. Connected, synced 2 min ago"
        expanded={false}
        controls="list"
        onClick={onClick}
      />,
    );
    const row = screen.getByRole("button", { name: "3 banks connected. Connected, synced 2 min ago" });
    expect(row).toHaveAttribute("aria-expanded", "false");
    expect(row).toHaveAttribute("aria-controls", "list");
    expect(row).toHaveTextContent("Connected · synced 2 min ago");
    expect(screen.getByTestId("tile").parentElement).toHaveAttribute("aria-hidden", "true");
    await userEvent.click(row);
    expect(onClick).toHaveBeenCalledOnce();
    rerender(<NavigationRow title="3 banks connected" supporting="x" expanded controls="list" onClick={onClick} />);
    expect(screen.getByRole("button", { name: /3 banks connected/ })).toHaveAttribute("aria-expanded", "true");
  });

  it("heading: a group heading wraps the expanding button in hN; ignored without expanded", () => {
    const { rerender } = render(<NavigationRow title="Cards and loans" trailing="2 accounts" expanded heading={3} controls="g" onClick={() => {}} />);
    const button = screen.getByRole("button", { name: "Cards and loans 2 accounts" });
    expect(screen.getByRole("heading", { level: 3, name: "Cards and loans 2 accounts" })).toContainElement(button);
    expect(button).toHaveAttribute("aria-expanded", "true");
    rerender(<NavigationRow title="Rules" trailing="3" onClick={() => {}} />);
    expect(screen.queryByRole("heading")).toBeNull();
  });
});

function Picker({ onPick = () => {} }: { onPick?: (c: string) => void }) {
  const [value, setValue] = useState("Groceries");
  return (
    <OptionGroup label="Category">
      {["Dining out", "Groceries", "Household"].map((c) => (
        <OptionRow
          key={c}
          title={c}
          selected={value === c}
          suggested={c === "Dining out"}
          onSelect={() => {
            setValue(c);
            onPick(c);
          }}
        />
      ))}
    </OptionGroup>
  );
}

describe("OptionGroup / OptionRow", () => {
  it("is a radiogroup with the selected option checked and the only tab stop", () => {
    render(<Picker />);
    expect(screen.getByRole("radiogroup", { name: "Category" })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "Groceries" })).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("radio", { name: "Groceries" })).toHaveAttribute("tabindex", "0");
    expect(screen.getByRole("radio", { name: /Dining out/ })).toHaveAttribute("tabindex", "-1");
  });

  it("arrows move focus; a click commits immediately", async () => {
    const onPick = vi.fn();
    render(<Picker onPick={onPick} />);
    screen.getByRole("radio", { name: "Groceries" }).focus();
    await userEvent.keyboard("{ArrowDown}");
    expect(screen.getByRole("radio", { name: "Household" })).toHaveFocus();
    await userEvent.keyboard("{ArrowDown}");
    expect(screen.getByRole("radio", { name: /Dining out/ })).toHaveFocus();
    await userEvent.keyboard(" ");
    expect(onPick).toHaveBeenCalledWith("Dining out");
    expect(screen.getByRole("radio", { name: /Dining out/ })).toHaveAttribute("aria-checked", "true");
  });

  it("Suggested is a neutral chip, not the selection", () => {
    render(<Picker />);
    expect(screen.getByRole("radio", { name: "Dining out Suggested" })).toHaveAttribute("aria-checked", "false");
  });
});

describe("status chips", () => {
  it("carry words, never color alone", () => {
    render(
      <>
        <NeedsReviewChip />
        <PendingChip />
        <SuggestedChip />
      </>,
    );
    expect(screen.getByText("Needs review")).toBeInTheDocument();
    expect(screen.getByText("Pending")).toBeInTheDocument();
    expect(screen.getByText("Suggested")).toBeInTheDocument();
  });
});

describe("LabeledSwitch", () => {
  it("is a switch named by its label, described by its helper, toggled by clicking the label", async () => {
    function Harness() {
      const [on, setOn] = useState(false);
      return <LabeledSwitch label="Rollover" description="Unspent money carries over" checked={on} onCheckedChange={setOn} />;
    }
    render(<Harness />);
    const sw = screen.getByRole("switch", { name: "Rollover" });
    expect(sw).toHaveAccessibleDescription("Unspent money carries over");
    expect(sw).toHaveAttribute("aria-checked", "false");
    await userEvent.click(screen.getByText("Rollover"));
    expect(sw).toHaveAttribute("aria-checked", "true");
    await userEvent.keyboard(" ");
    expect(sw).toHaveAttribute("aria-checked", "false");
  });
});

describe("TextField / MoneyField", () => {
  it("labels the input and reports typed text", async () => {
    const onValueChange = vi.fn();
    render(<TextField label="Note" value="" onValueChange={onValueChange} />);
    await userEvent.type(screen.getByRole("textbox", { name: "Note" }), "x");
    expect(onValueChange).toHaveBeenCalledWith("x");
  });

  it("marks errors invalid and describes the field with the error", () => {
    render(<MoneyField label="Amount" value="1.2.3" onValueChange={() => {}} error="Enter an amount like 250.00" description="Monthly" />);
    const input = screen.getByRole("textbox", { name: "Amount" });
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input).toHaveAccessibleDescription("Monthly Enter an amount like 250.00");
    expect(input).toHaveAttribute("inputmode", "decimal");
  });

  it("reports integer cents as the amount is typed", async () => {
    const cents: (number | null)[] = [];
    function Field() {
      const [text, setText] = useState("");
      return <MoneyField label="Amount" value={text} onValueChange={setText} onCentsChange={(c) => cents.push(c)} />;
    }
    render(<Field />);
    await userEvent.type(screen.getByRole("textbox", { name: "Amount" }), "1,200.5");
    expect(cents).toEqual([100, 100, 1200, 12000, 120000, 120000, 120050]);
  });
});

describe("SegmentedControl", () => {
  it("is a tab list; arrows move and select", async () => {
    const onSelect = vi.fn();
    render(<SegmentedControl label="Budgets view" options={["Spending", "Saving"]} selectedIndex={0} onSelect={onSelect} />);
    const spending = screen.getByRole("tab", { name: "Spending" });
    expect(spending).toHaveAttribute("aria-selected", "true");
    act(() => spending.focus());
    await userEvent.keyboard("{ArrowRight}");
    expect(onSelect).toHaveBeenLastCalledWith(1);
    await userEvent.click(screen.getByRole("tab", { name: "Spending" }));
    expect(onSelect).toHaveBeenLastCalledWith(0);
  });
});
