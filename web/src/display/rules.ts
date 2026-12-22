import { formatMoneyShort, moneyPlain, parseMoney } from "./money";
import { accountDisplayName } from "./transactions";

/**
 * The Rules screen's words and checks: ports of `:shared` `RuleField` / `RuleOp` labels, `Rule.conditionText(accounts)`
 * (model/Models.kt) and `RuleDraft.problems()` (display/RuleFormDisplay.kt), plus Android `RulesViewModel`'s operator
 * lists, saved value and messages (`strings_rules.xml`). Tested against test/golden/rules.json.
 */

export type RuleFieldWire = "merchant" | "amount" | "account" | "plaid_category";
export type RuleOpWire = "contains" | "is" | "starts_with" | "gt" | "lt";

/** `RuleField.entries` in order, with their labels. */
export const RULE_FIELDS: readonly { wire: RuleFieldWire; label: string }[] = [
  { wire: "merchant", label: "Merchant" },
  { wire: "amount", label: "Amount" },
  { wire: "account", label: "Account" },
  { wire: "plaid_category", label: "Bank category" },
];

const OP_LABELS: Record<RuleOpWire, string> = { contains: "contains", is: "is", starts_with: "starts with", gt: "is more than", lt: "is less than" };

export const ruleFieldLabel = (f: RuleFieldWire): string => RULE_FIELDS.find((x) => x.wire === f)!.label;
export const ruleOpLabel = (op: RuleOpWire): string => OP_LABELS[op];

/** `RuleField.operators()`: the operators that make sense for each field (amount gets more/less than). */
export function ruleOperators(field: RuleFieldWire): RuleOpWire[] {
  switch (field) {
    case "merchant":
    case "plaid_category":
      return ["contains", "is", "starts_with"];
    case "amount":
      return ["gt", "lt", "is"];
    case "account":
      return ["is"];
  }
}

/**
 * `RuleDraft.normalized(previousField)`: after an edit, the operator stays valid for the field (else its first), and a
 * new field clears the value. [previousField] null: the editor was just opened.
 */
export function ruleNormalized<T extends RuleLike>(d: T, previousField: RuleFieldWire | null): T {
  const ops = ruleOperators(d.field);
  return { ...d, op: ops.includes(d.op) ? d.op : ops[0]!, value: previousField !== null && previousField !== d.field ? "" : d.value };
}

/** The fields of a rule (or a draft) these helpers read: the wire `RuleDto` / `RuleRequest`. */
export interface RuleLike {
  field: RuleFieldWire;
  op: RuleOpWire;
  value: string;
}

export interface AccountLike {
  id: string;
  name: string;
  mask?: string | null;
}

/**
 * `Rule.conditionText(accounts)`: `Merchant contains “Holiday”`, `Amount is more than $50`, and an account rule names
 * the account it matches (by id, mask or name): `Account is BCU Visa Signature ••4417`.
 */
export function ruleConditionText(r: RuleLike, accounts: readonly AccountLike[] = []): string {
  if (r.field === "account" && r.op === "is") {
    const v = r.value.toLowerCase();
    const match = accounts.find((a) => a.id === r.value || (a.mask != null && a.mask.toLowerCase() === v) || a.name.toLowerCase() === v);
    if (match) return `${ruleFieldLabel(r.field)} is ${accountDisplayName(match)}`;
  }
  const cents = r.field === "amount" ? parseMoney(r.value) : null;
  const value = r.field === "amount" ? (cents === null ? r.value : formatMoneyShort(cents)) : `“${r.value}”`;
  return `${ruleFieldLabel(r.field)} ${ruleOpLabel(r.op)} ${value}`;
}

/** `RuleProblem`: why Save is refused. */
export type RuleProblem = "value" | "amount" | "then";

export interface RuleDraftLike extends RuleLike {
  categoryId: string | null;
  labelIds: readonly string[];
}

/**
 * `RuleDraft.problems()`: at most one of `value` (blank) / `amount` (an amount rule whose value isn't a dollar amount
 * of $0 or more), then `then` (no category and no label). Empty when the rule can be saved. The value is trimmed.
 */
export function ruleProblems(d: RuleDraftLike): RuleProblem[] {
  const out: RuleProblem[] = [];
  const v = d.value.trim();
  if (v === "") out.push("value");
  else if (d.field === "amount") {
    const cents = parseMoney(v);
    if (cents === null || cents < 0) out.push("amount");
  }
  if (d.categoryId === null && d.labelIds.length === 0) out.push("then");
  return out;
}

/** `RuleDraft.saveValue()`: the value Save sends, trimmed, an amount as "50.00". Null when Save is refused. */
export function ruleSaveValue(d: RuleDraftLike): string | null {
  if (ruleProblems(d).length) return null;
  const v = d.value.trim();
  return d.field === "amount" ? moneyPlain(parseMoney(v)!) : v;
}

/** The editor's error lines for [problems] (Android `RuleEditor.errors()`). */
export function ruleErrors(problems: readonly RuleProblem[]): { value: string | null; then: string | null } {
  return {
    value: problems.includes("value") ? RULE_WORDS.errorValue : problems.includes("amount") ? RULE_WORDS.errorAmount : null,
    then: problems.includes("then") ? RULE_WORDS.errorThen : null,
  };
}

/** Android `strings_rules.xml`. */
export const RULE_WORDS = {
  noCategory: "No category",
  errorValue: "Enter what to match.",
  errorAmount: "Enter an amount like 50 or 49.99.",
  errorThen: "Choose a category or at least one label.",
  errorDuplicate: "You already have a rule for this. Edit that one instead.",
  turnedOn: "Rule turned on.",
  turnedOff: "Rule turned off.",
  saved: "Rule saved.",
  deleted: "Rule deleted.",
} as const;

/** What a row's "Then" says: the category, else its labels, else "No category" (Android `RuleRow`'s target). */
export function ruleTarget(categoryName: string | null, labelNames: readonly string[]): string {
  return categoryName ?? (labelNames.length ? labelNames.join(", ") : RULE_WORDS.noCategory);
}

/** The row's (and its switch's) name: "Rule 1: Merchant contains “Holiday” to Gas & transit". */
export function ruleRowA11y(number: number, condition: string, target: string): string {
  return `Rule ${number}: ${condition} to ${target}`;
}

/** `RULES_SEARCH_MIN`: the Rules search box shows once there are this many rules. */
export const RULES_SEARCH_MIN = 6;

/** `showsRuleSearch`: [RULES_SEARCH_MIN] rules or more, or a search is already typed. */
export function showsRuleSearch(ruleCount: number, query: string): boolean {
  return ruleCount >= RULES_SEARCH_MIN || query.trim() !== "";
}

/** The fields of a row a Rules search reads (`RuleRowModel`). */
export interface RuleRowSearchable {
  condition: string;
  categoryName: string | null;
  labels: readonly string[];
}

const ruleSearchKey = (s: string): string => s.toLowerCase().replace(/["“”]/g, " ").replace(/\s+/g, " ").trim();

/**
 * `filterRuleRows`: rows where every word of [query] appears in the condition, category or label names, ignoring case
 * and quote marks; a blank query keeps every row. Rows keep their run number.
 */
export function filterRuleRows<T extends RuleRowSearchable>(rows: readonly T[], query: string): T[] {
  const words = ruleSearchKey(query).split(" ").filter(Boolean);
  if (words.length === 0) return [...rows];
  return rows.filter((r) => {
    const text = ruleSearchKey([r.condition, r.categoryName, ...r.labels].filter((x): x is string => x !== null).join(" "));
    return words.every((w) => text.includes(w));
  });
}

/** "Showing 2 of 8 rules" (Android `rules_search_count`). */
export function ruleSearchCountText(shown: number, total: number): string {
  return `Showing ${shown} of ${total} rules`;
}

/** "No rule’s text, category or labels contain “Netflix”." (Android `rules_search_none_body`). */
export function ruleSearchNoneText(query: string): string {
  return `No rule’s text, category or labels contain “${query.trim()}”.`;
}

/** "Rule moved to position 1 of 3." */
export function ruleMovedText(position: number, of: number): string {
  return `Rule moved to position ${position} of ${of}.`;
}

/** After Save: "Rule saved." or, when it was applied to past transactions, "Rule saved. 3 past transactions updated." */
export function ruleSavedText(appliedUpdated: number | null): string {
  if (appliedUpdated === null) return RULE_WORDS.saved;
  return `Rule saved. ${appliedUpdated} past ${appliedUpdated === 1 ? "transaction" : "transactions"} updated.`;
}

/** After Run all rules: "Rules ran. 4 transactions updated." */
export function rulesRanText(updated: number): string {
  return `Rules ran. ${updated} ${updated === 1 ? "transaction" : "transactions"} updated.`;
}

/** The delete confirmation's body (the rule's value, or "…" when blank). */
export function ruleDeleteBody(value: string): string {
  return `${value.trim() === "" ? "…" : value} will stop being filed automatically. Transactions it already filed keep their category.`;
}
