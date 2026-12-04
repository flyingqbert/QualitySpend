import { formatMoneyShort } from "./money";

/**
 * Manage categories' words (Android `strings_categories.xml` and `ManageCategoriesUiState`) and the shared
 * `CategoriesRepository` local name checks (`localNameClash`, `List<Category>.nameClash`).
 */

export interface CategoryLike {
  id: string;
  name: string;
  monthlyBudgetCents: number | null;
  rollover: boolean;
  archived: boolean;
}

/** `Category.caption()`: "$900 a month · Rolls over", "$350 a month", "No budget · track only". */
export function categoryCaption(c: Pick<CategoryLike, "monthlyBudgetCents" | "rollover">): string {
  if (c.monthlyBudgetCents === null) return "No budget · track only";
  const amount = formatMoneyShort(c.monthlyBudgetCents);
  return c.rollover ? `${amount} a month · Rolls over` : `${amount} a month`;
}

/** `List<Category>.nameClash`: the category (other than [exceptId]) already called [name], case-blind, trimmed. */
export function nameClash<T extends Pick<CategoryLike, "id" | "name">>(categories: readonly T[], name: string, exceptId: string | null = null): T | null {
  const n = name.trim().toLowerCase();
  return categories.find((c) => c.id !== exceptId && c.name.toLowerCase() === n) ?? null;
}

/** What the shared repository says before sending a name; null when it can go to the server. */
export type NameProblem = { kind: "validation"; message: string } | { kind: "duplicate_name"; message: string };

export function localNameProblem(categories: readonly Pick<CategoryLike, "id" | "name">[], name: string, exceptId: string | null = null): NameProblem | null {
  const n = name.trim();
  if (n === "") return { kind: "validation", message: "Give the category a name." };
  if (n.toLowerCase() === "uncategorized") return { kind: "validation", message: '"Uncategorized" is reserved.' };
  return nameClash(categories, n, exceptId) ? { kind: "duplicate_name", message: `You already have a category called ${n}.` } : null;
}

/** After a keyboard or drag move: "Groceries moved to position 3 of 7." */
export function categoryMovedText(name: string, position: number, of: number): string {
  return `${name} moved to position ${position} of ${of}.`;
}
