import { describe, expect, it } from "vitest";
import categories from "../../test/fixtures/categories.json";
import { budgetChanges, rollBackUnsaved, withEdits } from "./budgets";
import type { Category } from "./transactions";

const cats = categories as Category[];
const groceries = cats.find((c) => c.id === "cat-groceries")!;
const dining = cats.find((c) => c.id === "cat-dining")!;

describe("budgetChanges (Edit budgets' Save)", () => {
  it("sends only what changed, one PATCH body per category, in screen order", () => {
    const edits = [
      { id: "cat-groceries", monthlyBudgetCents: 95000, rollover: true },
      { id: "cat-dining", monthlyBudgetCents: 35000, rollover: true },
      { id: "cat-gas", monthlyBudgetCents: 25000, rollover: false },
      { id: "cat-household", monthlyBudgetCents: null, rollover: false },
    ];
    expect(budgetChanges(cats, edits)).toEqual([
      { id: "cat-groceries", body: { monthlyBudgetCents: 95000 } },
      { id: "cat-dining", body: { rollover: true } },
      { id: "cat-household", body: { clearBudget: true, rollover: false } },
    ]);
  });

  it("nothing changed: nothing to send; unknown ids are skipped", () => {
    expect(budgetChanges(cats, [{ id: "cat-groceries", monthlyBudgetCents: 90000, rollover: true }, { id: "nope", monthlyBudgetCents: 1, rollover: false }])).toEqual([]);
  });
});

describe("optimistic categories", () => {
  it("withEdits shows every edit at once and leaves the rest", () => {
    const next = withEdits(cats, [{ id: "cat-dining", monthlyBudgetCents: null, rollover: true }]);
    expect(next.find((c) => c.id === "cat-dining")).toEqual({ ...dining, monthlyBudgetCents: null, rollover: true });
    expect(next.find((c) => c.id === "cat-groceries")).toBe(groceries);
  });

  it("rollBackUnsaved keeps what the server saved and puts every other row back", () => {
    const edited = withEdits(cats, [
      { id: "cat-groceries", monthlyBudgetCents: 95000, rollover: true },
      { id: "cat-dining", monthlyBudgetCents: 1000, rollover: false },
    ]);
    const savedGroceries = { ...groceries, monthlyBudgetCents: 95000 };
    const back = rollBackUnsaved(edited, cats, new Map([["cat-groceries", savedGroceries]]));
    expect(back.find((c) => c.id === "cat-groceries")).toBe(savedGroceries);
    expect(back.find((c) => c.id === "cat-dining")).toEqual(dining);
  });
});
