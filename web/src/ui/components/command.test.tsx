import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { SHORTCUT_GROUPS } from "../keys";
import { CommandMenu, type CommandGroup, type CommandItem } from "./CommandMenu";
import { ShortcutHelp } from "./ShortcutHelp";

const GROUPS: CommandGroup[] = [
  { id: "go", title: "Go to", items: [{ id: "overview", title: "Overview", icon: "Overview" }, { id: "rules", title: "Rules", icon: "Rules" }] },
  { id: "actions", title: "Actions", items: [{ id: "help", title: "Keyboard shortcuts", hint: "?" }, { id: "dark", title: "Dark theme", current: true }] },
  { id: "transactions", title: "Transactions", items: [{ id: "tx", title: "Chipotle", detail: "Fri, Nov 27 · Dining out", trailing: "$23.85" }] },
];

function Harness({ onRun, groups = GROUPS }: { onRun: (i: CommandItem) => void; groups?: CommandGroup[] }) {
  const [q, setQ] = useState("");
  return <CommandMenu label="Search screens" query={q} onQueryChange={setQ} groups={groups} onRun={onRun} emptyText={`Nothing matches “${q}”.`} resultsText="5 results" />;
}

describe("CommandMenu (ARIA 1.2 combobox)", () => {
  it("is a combobox over a grouped listbox; the first option is active", () => {
    render(<Harness onRun={() => {}} />);
    const box = screen.getByRole("combobox", { name: "Search screens" });
    expect(box).toHaveAttribute("aria-expanded", "true");
    expect(box).toHaveAttribute("aria-autocomplete", "list");
    const list = screen.getByRole("listbox", { name: "Search screens" });
    expect(box).toHaveAttribute("aria-controls", list.id);
    expect(within(list).getAllByRole("group").map((g) => g.getAttribute("aria-labelledby") && document.getElementById(g.getAttribute("aria-labelledby")!)?.textContent)).toEqual(["Go to", "Actions", "Transactions"]);
    const first = screen.getByRole("option", { name: "Overview" });
    expect(first).toHaveAttribute("aria-selected", "true");
    expect(box).toHaveAttribute("aria-activedescendant", first.id);
    expect(screen.getByRole("option", { name: "Chipotle, Fri, Nov 27 · Dining out, $23.85" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Dark theme, current" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("5 results");
  });

  it("↓/↑ move the active option (wrapping) with focus kept in the field; Enter runs it", async () => {
    const onRun = vi.fn();
    render(<Harness onRun={onRun} />);
    const box = screen.getByRole("combobox");
    box.focus();
    await userEvent.keyboard("{ArrowDown}{ArrowDown}");
    expect(box).toHaveFocus();
    expect(box).toHaveAttribute("aria-activedescendant", screen.getByRole("option", { name: "Keyboard shortcuts" }).id);
    await userEvent.keyboard("{ArrowUp}{ArrowUp}{ArrowUp}");
    expect(screen.getByRole("option", { name: /^Chipotle/ })).toHaveAttribute("aria-selected", "true");
    await userEvent.keyboard("{Enter}");
    expect(onRun).toHaveBeenCalledWith(expect.objectContaining({ id: "tx" }));
  });

  it("typing makes the first option active again; a click runs any option", async () => {
    const onRun = vi.fn();
    render(<Harness onRun={onRun} />);
    const box = screen.getByRole("combobox");
    await userEvent.click(box);
    await userEvent.keyboard("{ArrowDown}");
    await userEvent.keyboard("r");
    expect(screen.getByRole("option", { name: "Overview" })).toHaveAttribute("aria-selected", "true");
    await userEvent.click(screen.getByRole("option", { name: "Rules" }));
    expect(onRun).toHaveBeenCalledWith(expect.objectContaining({ id: "rules" }));
    expect(box).toHaveFocus();
  });

  it("with nothing to show: no listbox, the empty sentence, not expanded", async () => {
    render(<Harness onRun={() => {}} groups={[{ id: "go", title: "Go to", items: [] }]} />);
    await userEvent.type(screen.getByRole("combobox"), "zz");
    expect(screen.getByRole("combobox")).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();
    expect(screen.getByText("Nothing matches “zz”.")).toBeInTheDocument();
  });

  it("a group's status shows when it has no options (searching)", () => {
    render(<Harness onRun={() => {}} groups={[{ id: "transactions", title: "Transactions", items: [], status: "Searching transactions…" }]} />);
    expect(within(screen.getByRole("listbox")).getByText("Searching transactions…")).toBeInTheDocument();
  });
});

describe("ShortcutHelp", () => {
  it("lists every shortcut of every group, with ⌘ on a Mac", () => {
    render(<ShortcutHelp open onOpenChange={() => {}} groups={SHORTCUT_GROUPS} mac lettersOn />);
    const dialog = screen.getByRole("dialog", { name: "Keyboard shortcuts" });
    for (const g of SHORTCUT_GROUPS) {
      const section = within(dialog).getByRole("region", { name: g.title });
      for (const s of g.shortcuts) expect(within(section).getByText(s.label)).toBeInTheDocument();
    }
    const palette = within(dialog).getByText("Jump to a screen, action or transaction").closest("div")!;
    expect(within(palette).getAllByText(/./, { selector: "kbd" }).map((k) => k.textContent)).toEqual(["⌘", "K"]);
    expect(within(dialog).queryByText(/Single-key shortcuts are off/)).not.toBeInTheDocument();
    expect(within(dialog).queryByText(/need a keyboard/)).not.toBeInTheDocument();
  });

  it("touch-only phone: says a keyboard is needed; every row stays (only a keyboard opens the help there)", () => {
    render(<ShortcutHelp open onOpenChange={() => {}} groups={SHORTCUT_GROUPS} mac lettersOn touchOnly />);
    const dialog = screen.getByRole("dialog", { name: "Keyboard shortcuts" });
    expect(within(dialog).getByText("These need a keyboard.")).toBeInTheDocument();
    expect(within(dialog).getByText("Jump to a screen, action or transaction")).toBeInTheDocument();
  });

  it("touch-only with the sidebar's Jump to: keeps the row and says where to open it", () => {
    render(<ShortcutHelp open onOpenChange={() => {}} groups={SHORTCUT_GROUPS} mac lettersOn touchOnly jumpButton />);
    expect(screen.getByText("These need a keyboard. Without one, Jump to in the sidebar opens the same list.")).toBeInTheDocument();
    expect(screen.getByText("Jump to a screen, action or transaction")).toBeInTheDocument();
  });

  it("says Ctrl elsewhere, and notes when single keys are off", () => {
    render(<ShortcutHelp open onOpenChange={() => {}} groups={SHORTCUT_GROUPS} mac={false} lettersOn={false} />);
    expect(screen.getAllByText("Ctrl").length).toBeGreaterThan(0);
    expect(screen.getByText("Single-key shortcuts are off. Turn them on in Accounts › Keyboard shortcuts.")).toBeInTheDocument();
  });
});
