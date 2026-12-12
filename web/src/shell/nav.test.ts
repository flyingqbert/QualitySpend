import { describe, expect, it } from "vitest";
import { isActive, NAV_ITEMS } from "./nav";

describe("nav", () => {
  it("marks the current section", () => {
    expect(isActive("/", "/")).toBe(true);
    expect(isActive("/accounts/", "/")).toBe(false);
    expect(isActive("/year/", "/")).toBe(true);
    expect(isActive("/upcoming/", "/")).toBe(true);
    expect(isActive("/budgets/category/", "/budgets/")).toBe(true);
    expect(isActive("/accounts", "/accounts/")).toBe(true);
    expect(isActive("/accounts/", "/accounts/")).toBe(true);
    expect(isActive("/budgets/edit/", "/budgets/")).toBe(true);
    expect(isActive("/rulesx/", "/rules/")).toBe(false);
  });

  it("has Android's four phone tabs", () => {
    expect(NAV_ITEMS.filter((i) => i.tab).map((i) => i.label)).toEqual(["Overview", "Transactions", "Budgets", "Accounts"]);
  });
});
