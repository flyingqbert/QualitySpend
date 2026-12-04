"use client";

import { useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import { fromCode } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { setupKeys, type Rule } from "./transactions";
import { SerialWriter } from "./serialWriter";
import { txKeys } from "./txnCache";

export type RuleRequest = components["schemas"]["RuleRequest"];
export type RuleSaved = components["schemas"]["RuleWithResult"];
export type ApplyResult = components["schemas"]["ApplyRuleResult"];

/** What the editor saves (shared `RuleDraft`): the value already trimmed / normalized (`ruleSaveValue`). */
export type RuleDraft = Pick<Rule, "field" | "op" | "value" | "categoryId" | "labelIds" | "enabled">;

/** Query key (PLAN §7): `['rules']`. */
export const ruleKeys = { all: setupKeys.rules };

const byPosition = (list: readonly Rule[]) => [...list].sort((a, b) => a.position - b.position);

/** The rules, in the order they run (first match wins). */
export function useRules() {
  const api = useApi();
  return useQuery({
    queryKey: ruleKeys.all,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/rules", { signal })),
    select: byPosition,
  });
}

const writers = new WeakMap<QueryClient, RuleWriter>();

/** The rule writer for this query cache. */
export function useRuleWriter(): RuleWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w || w.api !== api) {
    w = new RuleWriter(api, qc);
    writers.set(qc, w);
  }
  return w;
}

const draftOf = (r: Rule): RuleDraft => ({ field: r.field, op: r.op, value: r.value, categoryId: r.categoryId, labelIds: r.labelIds, enabled: r.enabled });

const sameRule = (a: Rule, b: Rule) =>
  a.field === b.field && a.op === b.op && a.value === b.value && a.categoryId === b.categoryId && a.enabled === b.enabled && a.position === b.position && a.labelIds.join() === b.labelIds.join();

/**
 * Mirrors the shared `RulesRepository` for the web cache. Edits, on/off, delete and reorder show at once and go back
 * if the server says no (only when no newer write has changed that rule since); writes go out one at a time, in order.
 * Once they have all landed the rules refetch, and Overview and Budgets too (freshness map). A rule applied to past
 * transactions, or Run all rules, also refetches every cached transaction list, detail and the review queue: rule-filed
 * rows skip Needs review, so they leave Review. Results are `ApiResult`s; the screen shows `error.message`.
 */
export class RuleWriter {
  private pastChanged = false;
  /** Once every write has landed (a refetch between two moves would flash the older order). */
  private readonly writes = new SerialWriter(() => {
    const keys: readonly (readonly unknown[])[] = this.pastChanged
      ? [ruleKeys.all, txKeys.all, ["transaction"], txKeys.reviewQueue, ["overview"], ["budgets"], ["bills"]]
      : [ruleKeys.all, ["overview"], ["budgets"]];
    this.pastChanged = false;
    for (const key of keys) void this.qc.invalidateQueries({ queryKey: key });
  });

  constructor(
    readonly api: Api,
    private readonly qc: QueryClient,
  ) {}

  private list(): Rule[] {
    return this.qc.getQueryData<Rule[]>(ruleKeys.all) ?? [];
  }

  private set(f: (list: Rule[]) => Rule[]) {
    this.qc.setQueryData<Rule[]>(ruleKeys.all, (list) => (list ? f(list) : list));
  }

  /** Shows [optimistic] at once, again after any refetch in flight is cancelled (it would bring the old one back). */
  private async show(apply: () => void) {
    apply();
    await this.qc.cancelQueries({ queryKey: ruleKeys.all });
    apply();
  }

  /** `create`: not optimistic (the server picks the id and puts it last). */
  async create(draft: RuleDraft, applyToPast: boolean): Promise<ApiResult<RuleSaved>> {
    const r = await this.writes.run(() => call(this.api.POST("/v1/rules", { body: { ...draft, applyToPast } })));
    if (r.ok) {
      this.set((list) => byPosition([...list.filter((x) => x.id !== r.value.rule.id), r.value.rule]));
      if (applyToPast) this.pastChanged = true;
    }
    this.writes.settled();
    return r;
  }

  /** Saves an edit (one PUT with the whole rule); [applyToPast] also re-files matching past transactions. */
  async update(id: string, draft: RuleDraft, applyToPast: boolean): Promise<ApiResult<RuleSaved>> {
    const before = this.list().find((x) => x.id === id);
    if (!before) return { ok: false, error: fromCode(404, "not_found", null) };
    const optimistic: Rule = { ...before, ...draft };
    const replace = (row: Rule) => this.set((list) => list.map((x) => (x.id === id ? row : x)));
    await this.show(() => replace(optimistic));
    const r = await this.writes.run(() => call(this.api.PUT("/v1/rules/{id}", { params: { path: { id } }, body: { ...draft, applyToPast } })));
    if (r.ok) {
      replace(r.value.rule);
      if (applyToPast) this.pastChanged = true;
    } else {
      // Back to how it was, unless a newer write to it has changed it since.
      this.set((list) => list.map((x) => (x.id === id && sameRule(x, optimistic) ? before : x)));
    }
    this.writes.settled();
    return r;
  }

  /** The on/off switch (shared `setEnabled`: the rule as it is, with [enabled]). */
  setEnabled(id: string, enabled: boolean): Promise<ApiResult<RuleSaved>> {
    const rule = this.list().find((x) => x.id === id);
    if (!rule) return Promise.resolve({ ok: false, error: fromCode(404, "not_found", null) });
    return this.update(id, { ...draftOf(rule), enabled }, false);
  }

  /** Delete (optimistic: the row goes at once and comes back where it was if the server says no). */
  async delete(id: string): Promise<ApiResult<null>> {
    const before = this.list().find((x) => x.id === id);
    if (!before) return { ok: false, error: fromCode(404, "not_found", null) };
    await this.show(() => this.set((list) => list.filter((x) => x.id !== id)));
    const r = await this.writes.run(() => call(this.api.DELETE("/v1/rules/{id}", { params: { path: { id } } })));
    if (!r.ok) this.set((list) => (list.some((x) => x.id === id) ? list : byPosition([...list, before])));
    this.writes.settled();
    return r.ok ? { ok: true, value: null } : r;
  }

  /** The rules in [ids] order (shared `reorder`, optimistic). */
  async reorder(ids: readonly string[]): Promise<ApiResult<null>> {
    const before = new Map(this.list().map((x) => [x.id, x.position]));
    const position = new Map(ids.map((id, i) => [id, i]));
    await this.show(() => this.set((list) => byPosition(list.map((x) => ({ ...x, position: position.get(x.id) ?? x.position })))));
    const r = await this.writes.run(() => call(this.api.POST("/v1/rules/reorder", { body: { ids: [...ids] } })));
    if (!r.ok) this.set((list) => byPosition(list.map((x) => ({ ...x, position: before.get(x.id) ?? x.position }))));
    this.writes.settled();
    return r.ok ? { ok: true, value: null } : r;
  }

  /** Run all rules: re-files every transaction not categorized by hand; the ones a rule files leave Needs review. */
  async applyAll(): Promise<ApiResult<ApplyResult>> {
    const r = await this.writes.run(() => call(this.api.POST("/v1/rules/apply")));
    if (r.ok) this.pastChanged = true;
    this.writes.settled();
    return r;
  }
}
