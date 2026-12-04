import type { Rule } from "@/data/transactions";
import type { RuleDraft } from "@/data/rules";
import { ruleErrors, ruleNormalized, ruleProblems, ruleSaveValue, type RuleFieldWire, type RuleOpWire } from "@/display";

/** The add / edit rule editor (Android `RuleEditor`). */
export interface RuleEditorState {
  ruleId: string | null;
  field: RuleFieldWire;
  op: RuleOpWire;
  value: string;
  categoryId: string | null;
  labelIds: string[];
  enabled: boolean;
  applyToPast: boolean;
  valueError: string | null;
  thenError: string | null;
}

/** A new rule: Merchant contains …, on, applied to past transactions. */
export const NEW_RULE: RuleEditorState = {
  ruleId: null,
  field: "merchant",
  op: "contains",
  value: "",
  categoryId: null,
  labelIds: [],
  enabled: true,
  applyToPast: true,
  valueError: null,
  thenError: null,
};

/** Editing [r]: as saved, not re-applied to past transactions unless asked. */
export function editorFor(r: Rule): RuleEditorState {
  return { ...NEW_RULE, ruleId: r.id, field: r.field, op: r.op, value: r.value, categoryId: r.categoryId, labelIds: [...r.labelIds], enabled: r.enabled, applyToPast: false };
}

/**
 * Android `RulesViewModel.normalize`: shared `RuleDraft.normalized` (the operator stays valid, a new field clears the
 * value), and the errors the edit fixed are cleared.
 */
export function normalize(prev: RuleEditorState, next: RuleEditorState): RuleEditorState {
  const fieldChanged = prev.field !== next.field;
  return {
    ...ruleNormalized(next, prev.field),
    valueError: prev.value !== next.value || fieldChanged ? null : next.valueError,
    thenError: prev.categoryId !== next.categoryId || prev.labelIds.join() !== next.labelIds.join() ? null : next.thenError,
  };
}

/** What Save does: the editor with its errors, and the draft to send when it can be saved. */
export function validate(e: RuleEditorState): { editor: RuleEditorState; draft: RuleDraft | null } {
  const shape = { field: e.field, op: e.op, value: e.value, categoryId: e.categoryId, labelIds: e.labelIds };
  const problems = ruleProblems(shape);
  if (problems.length) {
    const errors = ruleErrors(problems);
    return { editor: { ...e, valueError: errors.value, thenError: errors.then }, draft: null };
  }
  return { editor: e, draft: { ...shape, value: ruleSaveValue(shape)!, enabled: e.enabled } };
}
