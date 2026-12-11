import type { components, operations } from "@/api/schema";
import { isUncategorized, UNCATEGORIZED_ID, type DateFilter } from "@/display";

export type Txn = components["schemas"]["TransactionDto"];
export type CategorySource = Txn["categorySource"];
export type SortKey = "date" | "amount" | "merchant";
export type SortOrder = "asc" | "desc";

export const CATEGORY_SOURCES: readonly CategorySource[] = ["plaid", "rule", "manual", "none"];

/**
 * What the Transactions filters say (PLAN §3: the URL holds them). Maps 1:1 to `GET /v1/transactions` query params;
 * the server does all the matching. Empty arrays / null / false mean "not filtered".
 */
export interface TxnFilter {
  /** Search: merchant, note or a label name. */
  q: string;
  /** One month (YYYY-MM); excludes from/to. */
  month: string | null;
  /** Inclusive dates (YYYY-MM-DD): a year or a custom range. */
  from: string | null;
  to: string | null;
  /** Category ids and/or `uncategorized`; a row matching any. */
  category: string[];
  account: string | null;
  label: string | null;
  review: boolean;
  pending: boolean;
  /** true: only card payments, transfers and income; false: only spending; null: both. */
  excluded: boolean | null;
  /** How the category was set; a row matching any. */
  source: CategorySource[];
  /**
   * Only what budgets count (`spending=true`): with a month and a category, the rows add up to that budget line. Set by
   * the screens that show a budget's purchases, never from the URL.
   */
  spending: boolean;
  sort: SortKey;
  /** null = the server's default for the sort (desc for date and amount, asc for merchant). */
  order: SortOrder | null;
}

export const EMPTY_FILTER: TxnFilter = {
  q: "",
  month: null,
  from: null,
  to: null,
  category: [],
  account: null,
  label: null,
  review: false,
  pending: false,
  excluded: null,
  source: [],
  spending: false,
  sort: "date",
  order: null,
};

const MONTH = /^\d{4}-\d{2}$/;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const SORTS: readonly SortKey[] = ["date", "amount", "merchant"];

const uniqSorted = (xs: string[]) => [...new Set(xs.filter(Boolean))].sort();

/** URL → filter. Unknown or malformed values are dropped, so a hand-edited link still opens. */
export function filterFromParams(p: URLSearchParams): TxnFilter {
  const month = p.get("month");
  const from = p.get("from");
  const to = p.get("to");
  const sort = p.get("sort") as SortKey | null;
  const order = p.get("order");
  const excluded = p.get("excluded");
  const validMonth = month && MONTH.test(month) ? month : null;
  return {
    q: p.get("q") ?? "",
    month: validMonth,
    from: !validMonth && from && DATE.test(from) ? from : null,
    to: !validMonth && to && DATE.test(to) ? to : null,
    category: uniqSorted(p.getAll("category")),
    account: p.get("account") || null,
    label: p.get("label") || null,
    review: p.get("review") === "1",
    pending: p.get("pending") === "1",
    excluded: excluded === "1" ? true : excluded === "0" ? false : null,
    source: uniqSorted(p.getAll("source")).filter((s): s is CategorySource => (CATEGORY_SOURCES as readonly string[]).includes(s)),
    spending: false,
    sort: sort && SORTS.includes(sort) ? sort : "date",
    order: order === "asc" || order === "desc" ? order : null,
  };
}

/** Filter (+ the open row) → URL, defaults left out, in a stable order. */
export function filterToParams(f: TxnFilter, tx: string | null = null): URLSearchParams {
  const p = new URLSearchParams();
  if (f.q.trim()) p.set("q", f.q.trim());
  if (f.month) p.set("month", f.month);
  if (!f.month && f.from) p.set("from", f.from);
  if (!f.month && f.to) p.set("to", f.to);
  for (const c of uniqSorted(f.category)) p.append("category", c);
  if (f.account) p.set("account", f.account);
  if (f.label) p.set("label", f.label);
  if (f.review) p.set("review", "1");
  if (f.pending) p.set("pending", "1");
  if (f.excluded !== null) p.set("excluded", f.excluded ? "1" : "0");
  for (const s of uniqSorted(f.source)) p.append("source", s);
  if (f.sort !== "date") p.set("sort", f.sort);
  if (f.order && f.order !== defaultOrder(f.sort)) p.set("order", f.order);
  if (tx) p.set("tx", tx);
  return p;
}

export const defaultOrder = (sort: SortKey): SortOrder => (sort === "merchant" ? "asc" : "desc");
export const effectiveOrder = (f: TxnFilter): SortOrder => f.order ?? defaultOrder(f.sort);

/** The same filter, normalized (query keys: two filters that mean the same share a cache entry). */
export function normalizeFilter(f: TxnFilter): TxnFilter {
  return { ...filterFromParams(filterToParams(f)), spending: f.spending };
}

type ListQuery = NonNullable<operations["getTransactions"]["parameters"]["query"]>;

/** `GET /v1/transactions` (and `/summary`, which ignores sort, limit and cursor) query params. */
export function toQuery(f: TxnFilter): ListQuery {
  const q: ListQuery = {};
  if (f.q.trim()) q.search = f.q.trim();
  if (f.month) q.month = f.month;
  else {
    if (f.from) q.from = f.from;
    if (f.to) q.to = f.to;
  }
  if (f.category.length) q.category = f.category;
  if (f.account) q.accountId = f.account;
  if (f.label) q.labelId = f.label;
  if (f.review) q.needsReview = true;
  if (f.pending) q.pending = true;
  if (f.excluded !== null) q.excluded = f.excluded;
  if (f.source.length) q.categorySource = f.source;
  if (f.spending) q.spending = true;
  if (f.sort !== "date") q.sort = f.sort;
  if (f.order) q.order = f.order;
  return q;
}

export type BulkFilter = components["schemas"]["TransactionFilterDto"];

/** The list's filters as a bulk body ("Select all N matching"): the same meaning as [toQuery], without sort. */
export function toBulkFilter(f: TxnFilter): BulkFilter {
  const q = toQuery(f);
  return {
    month: q.month ?? null,
    from: q.from ?? null,
    to: q.to ?? null,
    category: q.category ?? [],
    accountId: q.accountId ?? null,
    labelId: q.labelId ?? null,
    needsReview: q.needsReview ?? null,
    pending: q.pending ?? null,
    excluded: q.excluded ?? null,
    categorySource: q.categorySource ?? [],
    search: q.search ?? null,
    overview: false,
    spending: f.spending,
  };
}

/** The Date filter as the shared `DateFilter` (for its label); a whole calendar year reads as the year. */
export function dateFilterOf(f: TxnFilter): DateFilter | null {
  if (f.month) return { kind: "month", month: f.month };
  if (f.from && f.to) {
    const y = f.from.slice(0, 4);
    if (f.from === `${y}-01-01` && f.to === `${y}-12-31`) return { kind: "year", year: Number(y) };
    return { kind: "range", from: f.from, to: f.to };
  }
  return null;
}

export function withDateFilter(f: TxnFilter, d: DateFilter | null): TxnFilter {
  if (!d) return { ...f, month: null, from: null, to: null };
  switch (d.kind) {
    case "month":
      return { ...f, month: d.month, from: null, to: null };
    case "year":
      return { ...f, month: null, from: `${d.year}-01-01`, to: `${d.year}-12-31` };
    case "range":
      return { ...f, month: null, from: d.from, to: d.to };
  }
}

/** Anything besides sort narrows the list ("Clear filters" shows). */
export function isNarrowed(f: TxnFilter): boolean {
  return (
    f.q.trim() !== "" ||
    f.month !== null ||
    f.from !== null ||
    f.to !== null ||
    f.category.length > 0 ||
    f.account !== null ||
    f.label !== null ||
    f.review ||
    f.pending ||
    f.excluded !== null ||
    f.source.length > 0
  );
}

/**
 * Whether a row still belongs in a list with this filter after an edit (PLAN §7 "Membership"): only the fields an
 * edit can change and the client can check exactly. Search, dates and sort are left to the server (the row stays in
 * place until the list refetches).
 */
export function stillMatches(t: Txn, f: TxnFilter): boolean {
  if (f.review && !t.needsReview) return false;
  if (f.pending && !t.pending) return false;
  if (f.excluded !== null && t.excluded !== f.excluded) return false;
  if (f.spending && (t.excluded || t.paidFromGoal !== null)) return false;
  if (f.account && t.accountId !== f.account) return false;
  if (f.label && !t.labelIds.includes(f.label)) return false;
  if (f.source.length && !f.source.includes(t.categorySource)) return false;
  if (f.category.length) {
    // Same as the server: a split matches each of its lines; Uncategorized is no category, not split, not excluded.
    const cats = t.splits.length ? t.splits.map((s) => s.categoryId) : t.categoryId ? [t.categoryId] : isUncategorized(t) ? [UNCATEGORIZED_ID] : [];
    if (!cats.some((c) => f.category.includes(c))) return false;
  }
  return true;
}
