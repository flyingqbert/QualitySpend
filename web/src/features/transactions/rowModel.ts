import type { Account, Category, Label } from "@/data/transactions";
import type { Txn } from "@/data/txnFilter";
import {
  accountDisplayName,
  categoryRowPart,
  formatMoney,
  isSplit,
  isUncategorized,
  paidFromText,
  reviewSuggestion,
  suggestedCategoryId,
  UNCATEGORIZED_NAME,
} from "@/display";
import type { TransactionRowModel } from "@/ui";

/** Name lookups for a list's rows (categories, labels and accounts from their own queries). */
export interface Lookups {
  categoryName: (id: string | null) => string;
  labelName: (id: string) => string | undefined;
  accountName: (id: string) => string | undefined;
}

export function lookups(categories: readonly Category[] | undefined, labels: readonly Label[] | undefined, accounts: readonly Account[] | undefined): Lookups {
  const cats = new Map((categories ?? []).map((c) => [c.id, c.name]));
  const labs = new Map((labels ?? []).map((l) => [l.id, l.name]));
  const accs = new Map((accounts ?? []).map((a) => [a.id, accountDisplayName(a)]));
  return {
    // Like `CategoriesRepository.nameOf`: "Uncategorized" for none or an unknown id.
    categoryName: (id) => (id ? (cats.get(id) ?? UNCATEGORIZED_NAME) : UNCATEGORIZED_NAME),
    labelName: (id) => labs.get(id),
    accountName: (id) => accs.get(id),
  };
}

/**
 * Android's `Transaction.toRowModel`: what a row shows, plus its one accessible sentence. [opts.suggestion] (the review
 * queue): a rule's or the bank's pick reads "Suggested: Dining out" in the neutral Suggested chip, not as filed.
 * [opts.inCategory] (one category's purchases, `toCategoryRowModel`): a split shows only its part there.
 */
export function toRowModel(t: Txn, lk: Lookups, opts: { suggestion?: boolean; inCategory?: string } = {}): TransactionRowModel {
  const split = isSplit(t);
  const suggestedId = opts.suggestion && !split ? suggestedCategoryId(t) : null;
  const part = opts.inCategory ? categoryRowPart(t, opts.inCategory, lk.categoryName) : null;
  const m: Omit<TransactionRowModel, "accessibleName"> = {
    id: t.id,
    merchant: t.merchant,
    amount: part?.amount ?? formatMoney(t.amountCents),
    category: lk.categoryName(t.categoryId),
    suggestion: suggestedId !== null ? reviewSuggestion(lk.categoryName(suggestedId)) : null,
    uncategorized: isUncategorized(t),
    pending: t.pending,
    needsReview: t.needsReview,
    splitCategories: part ? part.partOf : split ? t.splits.map((s) => lk.categoryName(s.categoryId)).join(" · ") : null,
    splitCount: t.splits.length,
    labels: t.labelIds.flatMap((id) => lk.labelName(id) ?? []),
    paidFrom: t.paidFromGoal ? paidFromText(t.paidFromGoal) : null,
    note: t.note,
  };
  return { ...m, accessibleName: accessibleName(m) };
}

/**
 * The row's TalkBack sentence, in visual order: "Chipotle, Dining out, Needs review, $23.85";
 * "Target, Household · Kids & school, Split · 2, Kids, $64.19".
 */
export function accessibleName(m: Omit<TransactionRowModel, "accessibleName">): string {
  const note = m.note?.split("\n").map((l) => l.trim()).filter(Boolean).join(" ");
  return [
    m.merchant,
    m.splitCategories,
    m.splitCount >= 2 ? `Split · ${m.splitCount}` : (m.suggestion ?? m.category),
    m.pending ? "Pending" : null,
    m.needsReview ? "Needs review" : null,
    m.paidFrom,
    ...m.labels,
    note || null,
    m.amount,
  ]
    .filter(Boolean)
    .join(", ");
}

export interface CategoryOption {
  /** null = Uncategorized. */
  id: string | null;
  name: string;
  selected: boolean;
  suggested: boolean;
}

/** Android's `categoryOptions`: active categories, the suggested one first, then the person's order. */
export function categoryOptions(categories: readonly Category[], selectedId: string | null, suggestedId: string | null): CategoryOption[] {
  const active = categories.filter((c) => !c.archived).sort((a, b) => a.position - b.position);
  const ordered = [...active.filter((c) => c.id === suggestedId), ...active.filter((c) => c.id !== suggestedId)];
  return ordered.map((c) => ({ id: c.id, name: c.name, selected: c.id === selectedId, suggested: c.id === suggestedId }));
}

/** How many inline categories besides the suggested one (Android's INLINE_MOST_USED). */
export const INLINE_MOST_USED = 5;

/**
 * Android's `capInline`: the suggested category, the [INLINE_MOST_USED] most-used others and the current one, in the
 * picker's order. "More categories…" opens the rest.
 */
export function capInline(options: CategoryOption[], usage: ReadonlyMap<string, number>, categories: readonly Category[]): CategoryOption[] {
  const position = new Map(categories.map((c) => [c.id, c.position]));
  const mostUsed = new Set(
    options
      .filter((o) => !o.suggested && o.id !== null)
      .sort((a, b) => (usage.get(b.id!) ?? 0) - (usage.get(a.id!) ?? 0) || (position.get(a.id!) ?? Infinity) - (position.get(b.id!) ?? Infinity))
      .slice(0, INLINE_MOST_USED)
      .map((o) => o.id),
  );
  return options.filter((o) => o.suggested || o.selected || mostUsed.has(o.id));
}

/** Android's `categoryUsage`: category id → rows (or split lines) filed there. */
export function categoryUsage(rows: readonly Txn[]): Map<string, number> {
  const out = new Map<string, number>();
  for (const t of rows) {
    const ids = t.splits.length ? t.splits.map((s) => s.categoryId) : t.categoryId ? [t.categoryId] : [];
    for (const id of ids) out.set(id, (out.get(id) ?? 0) + 1);
  }
  return out;
}

/** The detail header line: "Fri, Nov 27 · BCU Visa Signature ••4417 · Posted". */
export function metaLine(dateText: string, account: string | undefined, pending: boolean): string {
  return [dateText, account, pending ? "Pending" : "Posted"].filter(Boolean).join(" · ");
}

/** Where the category came from (Android's `detail_source_*`); null when picked by hand. */
export function categorySourceText(t: Txn): string | null {
  switch (t.categorySource) {
    case "plaid":
      return "Suggested from bank data";
    case "rule":
      return "Set by a rule";
    case "none":
      return "Not categorized yet";
    default:
      return null;
  }
}

/** The "Always categorize" checkbox text (null for split rows, where it isn't offered). */
export function alwaysRuleText(t: Txn, categoryName: string | null): string | null {
  if (isSplit(t)) return null;
  return categoryName ? `Always categorize ${t.merchant} as ${categoryName}` : `Always use the category I pick for ${t.merchant}`;
}

export { suggestedCategoryId };
