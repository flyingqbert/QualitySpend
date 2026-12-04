"use client";

import { useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import { fromCode } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { localNameProblem, type NameProblem } from "@/display";
import { setupKeys, type Category } from "./transactions";
import { txKeys } from "./txnCache";

type CategoryUpdate = components["schemas"]["UpdateCategoryRequest"];

/** Query keys (PLAN §7): `['categories', {archived}]`; the active list is the one pickers and Budgets read. */
export const categoryKeys = {
  all: ["categories"] as const,
  active: setupKeys.categories,
  withArchived: ["categories", { archived: true }] as const,
};

/** Display order: active by position, then archived by name (Android's `manageCategoriesUiState`). */
export function manageOrder(categories: readonly Category[]): { active: Category[]; archived: Category[] } {
  return {
    active: categories.filter((c) => !c.archived).sort((a, b) => a.position - b.position),
    archived: categories.filter((c) => c.archived).sort((a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase())),
  };
}

/** Every category, archived too (Manage categories; shared `CategoriesRepository.allCategories`). */
export function useAllCategories() {
  const api = useApi();
  return useQuery({
    queryKey: categoryKeys.withArchived,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/categories", { params: { query: { includeArchived: true } }, signal })),
  });
}

/** What a New / Edit category form saves (null budget = No budget, track only). */
export interface CategoryInput {
  name: string;
  monthlyBudgetCents: number | null;
  rollover: boolean;
}

/** One PATCH for an edit: only what changed (rename, budget or clear it, rollover). Null when nothing did. */
export function categoryUpdate(before: Category, input: CategoryInput): CategoryUpdate | null {
  const body: CategoryUpdate = {};
  if (input.name !== before.name) body.name = input.name;
  if (input.monthlyBudgetCents !== before.monthlyBudgetCents) {
    if (input.monthlyBudgetCents === null) body.clearBudget = true;
    else body.monthlyBudgetCents = input.monthlyBudgetCents;
  }
  if (input.rollover !== before.rollover) body.rollover = input.rollover;
  return Object.keys(body).length ? body : null;
}

/** [list] with [row] in place of the category of the same id (added at the end when it isn't there). */
function withRow(list: readonly Category[], row: Category): Category[] {
  return list.some((c) => c.id === row.id) ? list.map((c) => (c.id === row.id ? row : c)) : [...list, row];
}

/** Every cached category list (active and with archived). */
function eachList(qc: QueryClient, f: (list: Category[]) => Category[]) {
  qc.setQueriesData<Category[]>({ queryKey: categoryKeys.all }, (list) => (list ? f(list) : list));
}

function findCached(qc: QueryClient, id: string): Category | undefined {
  for (const [, list] of qc.getQueriesData<Category[]>({ queryKey: categoryKeys.all })) {
    const c = list?.find((x) => x.id === id);
    if (c) return c;
  }
  return undefined;
}

const writers = new WeakMap<QueryClient, CategoryWriter>();

/** The category writer for this query cache. */
export function useCategoryWriter(): CategoryWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w || w.api !== api) {
    w = new CategoryWriter(api, qc);
    writers.set(qc, w);
  }
  return w;
}

/**
 * Mirrors the shared `CategoriesRepository` writes for the web cache: names are checked locally first (blank,
 * "Uncategorized", a name already used: `duplicate_name`), then by the server. Edits, archive and reorder show at once
 * and go back if the server says no; writes go out one at a time, in order. Once they have all landed, categories,
 * transactions (lists, details, the review queue), budgets, Overview and Bills refetch (freshness map). Results are `ApiResult`s; the screen shows `error.message`.
 */
export class CategoryWriter {
  private chain: Promise<unknown> = Promise.resolve();
  private pending = 0;

  constructor(
    readonly api: Api,
    private readonly qc: QueryClient,
  ) {}

  private all(): Category[] {
    return this.qc.getQueryData<Category[]>(categoryKeys.withArchived) ?? this.qc.getQueryData<Category[]>(categoryKeys.active) ?? [];
  }

  /** Runs [send] after every earlier write. */
  private serial<T>(send: () => Promise<T>): Promise<T> {
    this.pending++;
    const next = this.chain.then(send, send).finally(() => this.pending--);
    this.chain = next.catch(() => undefined);
    return next;
  }

  /** Once every write has landed (a refetch between two moves would flash the older order). */
  private settled() {
    if (this.pending > 0) return;
    // Rows and filters show category names (a rename, archive or budget change shows there too).
    for (const key of [categoryKeys.all, txKeys.all, ["transaction"], txKeys.reviewQueue, ["budgets"], ["overview"], ["bills"]]) void this.qc.invalidateQueries({ queryKey: key });
  }

  /** `create`: not optimistic (the server picks the id and puts it last). */
  async create(input: CategoryInput): Promise<ApiResult<Category>> {
    const problem = localNameProblem(this.all(), input.name);
    if (problem) return { ok: false, error: nameError(problem) };
    const r = await this.serial(() =>
      call(this.api.POST("/v1/categories", { body: { name: input.name.trim(), monthlyBudgetCents: input.monthlyBudgetCents, rollover: input.rollover && input.monthlyBudgetCents !== null } })),
    );
    if (r.ok) eachList(this.qc, (list) => withRow(list, r.value));
    this.settled();
    return r;
  }

  /** Rename, budget and rollover in one PATCH (only what changed). Resolves to the category as saved. */
  async update(id: string, input: CategoryInput): Promise<ApiResult<Category>> {
    const before = findCached(this.qc, id);
    if (!before) return { ok: false, error: fromCode(404, "not_found", null) };
    const trimmed: CategoryInput = { ...input, name: input.name.trim(), rollover: input.rollover && input.monthlyBudgetCents !== null };
    if (trimmed.name !== before.name) {
      const problem = localNameProblem(this.all(), trimmed.name, id);
      if (problem) return { ok: false, error: nameError(problem) };
    }
    const body = categoryUpdate(before, trimmed);
    if (!body) return { ok: true, value: before };
    return this.patch(before, { ...before, ...trimmed }, body);
  }

  /** Archive (hidden from pickers and Budgets; past transactions keep it) or restore. */
  setArchived(id: string, archived: boolean): Promise<ApiResult<Category>> {
    const before = findCached(this.qc, id);
    if (!before) return Promise.resolve({ ok: false, error: fromCode(404, "not_found", null) });
    return this.patch(before, { ...before, archived }, { archived });
  }

  private async patch(before: Category, optimistic: Category, body: CategoryUpdate): Promise<ApiResult<Category>> {
    const id = before.id;
    eachList(this.qc, (list) => withRow(list, optimistic));
    await this.qc.cancelQueries({ queryKey: categoryKeys.all });
    eachList(this.qc, (list) => withRow(list, optimistic));
    const r = await this.serial(() => call(this.api.PATCH("/v1/categories/{id}", { params: { path: { id } }, body })));
    // Back to how it was, unless a newer write to it has changed it since.
    if (r.ok) eachList(this.qc, (list) => withRow(list, r.value));
    else eachList(this.qc, (list) => (list.some((c) => c.id === id && sameCategory(c, optimistic)) ? withRow(list, before) : list));
    this.settled();
    return r;
  }

  /**
   * The active categories in [activeIds] order (shared `reorder`, optimistic). The server wants every category once,
   * so the archived ones follow in their current order.
   */
  async reorder(activeIds: readonly string[]): Promise<ApiResult<null>> {
    const all = this.all();
    const { archived } = manageOrder(all);
    const ids = [...activeIds, ...archived.map((c) => c.id).filter((id) => !activeIds.includes(id))];
    const before = new Map(all.map((c) => [c.id, c.position]));
    const position = new Map(ids.map((id, i) => [id, i]));
    // At once (a second key press reads this order), and again after any refetch in flight is cancelled.
    const apply = () => eachList(this.qc, (list) => list.map((c) => ({ ...c, position: position.get(c.id) ?? c.position })));
    apply();
    await this.qc.cancelQueries({ queryKey: categoryKeys.all });
    apply();
    const r = await this.serial(() => call(this.api.POST("/v1/categories/reorder", { body: { ids } })));
    if (!r.ok) eachList(this.qc, (list) => list.map((c) => ({ ...c, position: before.get(c.id) ?? c.position })));
    this.settled();
    return r.ok ? { ok: true, value: null } : r;
  }
}

/** A name the shared repository refuses before sending, as the error the server would give (on the name field). */
const nameError = (p: NameProblem) => (p.kind === "validation" ? fromCode(400, "bad_request", p.message, "name") : fromCode(409, "duplicate_name", p.message, "name"));

const sameCategory = (a: Category, b: Category) =>
  a.name === b.name && a.monthlyBudgetCents === b.monthlyBudgetCents && a.rollover === b.rollover && a.archived === b.archived && a.position === b.position;
