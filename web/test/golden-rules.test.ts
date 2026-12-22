/**
 * Golden parity for the Rules screen (PLAN §10 P4a): src/display/rules.ts equals `:shared` `RuleDraft.problems()`, the
 * value Android's editor saves, and `Rule.conditionText(accounts)` (test/golden/rules.json, from RulesGolden.kt).
 */
import { describe, expect, it } from "vitest";
import { filterRuleRows, RULES_SEARCH_MIN, RULE_FIELDS, ruleConditionText, ruleNormalized, ruleOperators, ruleProblems, ruleSaveValue, type RuleDraftLike, type RuleFieldWire, type RuleLike } from "@/display";
import connections from "./fixtures/connections.json";
import golden from "./golden/rules.json";

const accounts: { id: string; name: string; mask: string | null }[] = connections.flatMap((c) => c.accounts.map((a) => ({ id: a.id, name: a.name, mask: a.mask })));

describe.each(golden.drafts)("draft $field $op '$value'", (c) => {
  const draft = c as RuleDraftLike;
  it("problems", () => expect(ruleProblems(draft)).toEqual(c.problems));
  it("saved value", () => expect(ruleSaveValue(draft)).toBe(c.saveValue));
});

describe("operators per field", () => {
  it("equal RuleField.operators(), for every field", () => {
    expect(Object.keys(golden.operators)).toEqual(RULE_FIELDS.map((f) => f.wire));
    for (const f of RULE_FIELDS) expect(ruleOperators(f.wire)).toEqual(golden.operators[f.wire]);
  });
});

describe.each(golden.normalize)("normalize: $name", (c) => {
  it("equals RuleDraft.normalized", () => {
    const n = ruleNormalized(c as RuleLike, c.previousField as RuleFieldWire | null);
    expect({ op: n.op, value: n.value }).toEqual({ op: c.normalizedOp, value: c.normalizedValue });
  });
});

describe.each(golden.conditions)("condition $field $op '$value'", (c) => {
  it("text", () => expect(ruleConditionText(c as RuleLike, accounts)).toBe(c.text));
});

describe("Rules search", () => {
  it("shows from the same number of rules", () => expect(RULES_SEARCH_MIN).toBe(golden.searchMin));
  it.each(golden.filter.queries)("'$query' keeps the same rows as filterRuleRows", (c) => {
    expect(filterRuleRows(golden.filter.rows, c.query).map((r) => r.id)).toEqual(c.ids);
  });
});

describe("an account with no mask", () => {
  it("doesn't match a blank value", () => {
    expect(ruleConditionText({ field: "account", op: "is", value: "" }, [{ id: "a", name: "Cash", mask: null }])).toBe("Account is “”");
  });
});
