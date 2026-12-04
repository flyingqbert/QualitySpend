import { describe, expect, it } from "vitest";
import { filterCommands, paletteCommands, score, transactionsHref, type PaletteCommand } from "./commands";

const all = paletteCommands({
  goals: [
    { id: "g-couch", name: "Couch", detail: "$1,700 of $5,000" },
    { id: "g-trip", name: "Summer trip", detail: "$3,000 of $3,000" },
  ],
  theme: "dark",
  lettersOn: true,
});
const titles = (cs: PaletteCommand[]) => cs.map((c) => c.title);

describe("palette commands", () => {
  it("lists the screens, the actions (one Add money per goal) and the themes", () => {
    expect(titles(all.filter((c) => c.group === "go"))).toEqual([
      "Overview",
      "Review",
      "Transactions",
      "Budgets",
      "Saving goals",
      "Bills",
      "Edit budgets",
      "Rules",
      "Retirement",
      "Accounts",
      "Manage categories",
    ]);
    expect(titles(all.filter((c) => c.group === "actions"))).toEqual(["Sync now", "Run all rules", "Add rule", "Add money to Couch", "Add money to Summer trip", "Keyboard shortcuts"]);
    expect(all.filter((c) => c.group === "appearance").map((c) => [c.title, !!c.current])).toEqual([
      ["Match the system theme", false],
      ["Light theme", false],
      ["Dark theme", true],
    ]);
    expect(all.find((c) => c.id === "add-money:g-couch")?.action).toEqual({ kind: "addMoney", goalId: "g-couch", goalName: "Couch" });
  });

  it("shows the ? hint only with Keyboard shortcuts on", () => {
    expect(all.find((c) => c.id === "help")?.hint).toBe("?");
    expect(paletteCommands({ goals: [], theme: "system", lettersOn: false }).find((c) => c.id === "help")?.hint).toBeUndefined();
  });

  it("an empty query lists everything in order", () => {
    expect(filterCommands(all, "  ")).toEqual(all);
  });

  it("ranks a title that starts with the words first, then word starts, then keywords", () => {
    expect(titles(filterCommands(all, "rules"))).toEqual(["Rules", "Run all rules"]);
    expect(titles(filterCommands(all, "rule"))).toEqual(["Rules", "Run all rules", "Add rule"]);
    expect(titles(filterCommands(all, "add money"))).toEqual(["Add money to Couch", "Add money to Summer trip"]);
    expect(titles(filterCommands(all, "couch"))).toEqual(["Add money to Couch"]);
    expect(titles(filterCommands(all, "dark"))).toEqual(["Dark theme"]);
  });

  it("finds commands by their other words, and every typed word must match", () => {
    expect(titles(filterCommands(all, "refresh"))).toEqual(["Sync now"]);
    expect(titles(filterCommands(all, "plaid"))).toEqual(["Accounts"]);
    expect(titles(filterCommands(all, "goals"))).toEqual(["Saving goals", "Add money to Couch", "Add money to Summer trip"]);
    expect(filterCommands(all, "rules banana")).toEqual([]);
    expect(score(all[0]!, "zzz")).toBe(0);
  });

  it("opens Transactions with the search (and the row)", () => {
    expect(transactionsHref("chip")).toBe("/transactions/?q=chip");
    expect(transactionsHref("caribou coffee", "txn-cub")).toBe("/transactions/?q=caribou+coffee&tx=txn-cub");
  });
});

describe("short words", () => {
  it("two letters match word starts only; three also match inside words", () => {
    expect(titles(filterCommands(all, "co"))).toEqual(["Add money to Couch"]);
    expect(titles(filterCommands(all, "cou"))).toEqual(["Add money to Couch", "Accounts"]);
  });
});
