import { describe, expect, it } from "vitest";
import categories from "../../../test/fixtures/categories.json";
import connections from "../../../test/fixtures/connections.json";
import labels from "../../../test/fixtures/labels.json";
import fixture from "../../../test/fixtures/transactions.json";
import type { Account } from "@/data/transactions";
import type { Txn } from "@/data/txnFilter";
import { alwaysRuleText, capInline, categoryOptions, categoryUsage, lookups, metaLine, toRowModel } from "./rowModel";

const rows = fixture.items as Txn[];
const byId = (id: string) => rows.find((t) => t.id === id)!;
const lk = lookups(categories, labels, (connections as { accounts: Account[] }[]).flatMap((c) => c.accounts));

describe("row model", () => {
  it("one accessible sentence per row, in visual order", () => {
    expect(toRowModel(byId("txn-chipotle"), lk).accessibleName).toBe("Chipotle, Dining out, Needs review, $23.85");
    expect(toRowModel(byId("txn-target"), lk).accessibleName).toBe("Target, Household · Kids & school, Split · 2, Kids, $64.19");
    expect(toRowModel(byId("txn-cub"), lk).accessibleName).toBe("Cub Foods, Groceries, Pending, $86.42");
    expect(toRowModel(byId("txn-amazon"), lk)).toMatchObject({ category: "Uncategorized", uncategorized: true });
    expect(toRowModel({ ...byId("txn-costco"), note: "Bulk run\n\nfor the party" }, lk).accessibleName).toBe("Costco, Groceries, Bulk run for the party, $212.63");
  });

  it("review queue: a rule's or the bank's pick reads as Suggested, not as filed; a hand pick or none stays as is", () => {
    const chipotle = byId("txn-chipotle");
    const asQueue = (t: Txn) => toRowModel({ ...t, needsReview: false }, lk, { suggestion: true });
    expect(asQueue({ ...chipotle, categorySource: "plaid" })).toMatchObject({ suggestion: "Suggested: Dining out", accessibleName: "Chipotle, Suggested: Dining out, $23.85" });
    expect(asQueue({ ...chipotle, categorySource: "rule" }).suggestion).toBe("Suggested: Dining out");
    expect(asQueue({ ...chipotle, categorySource: "manual" })).toMatchObject({ suggestion: null, accessibleName: "Chipotle, Dining out, $23.85" });
    expect(asQueue(byId("txn-amazon")).suggestion).toBeNull();
    expect(asQueue(byId("txn-target")).suggestion).toBeNull();
    // Outside the queue (Transactions), the plain chip as before.
    expect(toRowModel({ ...chipotle, categorySource: "plaid" }, lk).suggestion).toBeNull();
  });

  it("detail line and rule text", () => {
    expect(metaLine("Fri, Nov 27", lk.accountName("acc-bcu-4417"), false)).toBe("Fri, Nov 27 · BCU Visa Signature ••4417 · Posted");
    expect(alwaysRuleText(byId("txn-chipotle"), "Dining out")).toBe("Always categorize Chipotle as Dining out");
    expect(alwaysRuleText(byId("txn-amazon"), null)).toBe("Always use the category I pick for Amazon");
    expect(alwaysRuleText(byId("txn-target"), "Household")).toBeNull();
  });
});

describe("category picker", () => {
  it("suggested first, then display order", () => {
    const o = categoryOptions(categories, "cat-dining", "cat-dining");
    expect(o.map((x) => x.name)).toEqual(["Dining out", "Groceries", "Gas & transit", "Household", "Kids & school", "Entertainment", "Shopping"]);
    expect(o[0]).toMatchObject({ selected: true, suggested: true });
  });

  it("inline: suggested, the 5 most used, and the current one", () => {
    const usage = categoryUsage(rows);
    const opts = categoryOptions(categories, "cat-shopping", "cat-dining");
    const inline = capInline(opts, usage, categories);
    // Dining (suggested), then by use: Groceries 2, Household 2, Gas 2, Kids 2, Entertainment 1 (ties by position); Shopping is current.
    expect(inline.map((x) => x.id)).toEqual(["cat-dining", "cat-groceries", "cat-gas", "cat-household", "cat-kids", "cat-entertainment", "cat-shopping"]);
    expect(capInline(categoryOptions(categories, null, null), new Map(), categories)).toHaveLength(5);
  });
});
