import { formatMoney } from "./money";

/**
 * Port of `:shared` `BulkDisplay` (display/BulkDisplay.kt): the bulk bar's words. Tested word for word against
 * test/golden/bulk.json.
 */
export const BULK = {
  max: 1000,
  setCategory: "Set category",
  labels: "Labels",
  markReviewed: "Mark reviewed",
  more: "More",
  clear: "Clear",
  needsReview: "Back to Needs review",
  exclude: "Leave out of budgets",
  include: "Count in budgets",
  addLabel: "Add a label",
  removeLabel: "Remove a label",
  toolbarLabel: "Selected transactions",
  nothingChanged: "Nothing to change. The list may have changed.",
  onlySplits: "Split purchases keep their splits. Open one to change it.",
} as const;

/** 1214 → "1,214". */
const grouped = (n: number): string => String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ",");

/** "Select Chipotle, $23.85". */
export const bulkSelectLabel = (merchant: string, amountCents: number): string => `Select ${merchant}, ${formatMoney(amountCents)}`;
/** "Select all 12 shown". */
export const bulkSelectShown = (shown: number): string => `Select all ${grouped(shown)} shown`;
/** "3 selected". */
export const bulkSelectedCount = (count: number): string => `${grouped(count)} selected`;
/** Up to three amounts ("$86.42 · $212.63 · $41.07"); null for none or more. */
export const bulkSelectedAmounts = (cents: readonly number[]): string | null =>
  cents.length === 0 || cents.length > 3 ? null : cents.map(formatMoney).join(" · ");
/**
 * Web-only: the bulk bar's line after the count. Up to three, each amount (`bulkSelectedAmounts`); from four on, where
 * a list of amounts would no longer fit, their total ("5 selected · $412.30"). Null for none.
 */
export function bulkSelectedDetail(cents: readonly number[]): string | null {
  if (cents.length <= 3) return bulkSelectedAmounts(cents);
  return formatMoney(cents.reduce((sum, c) => sum + c, 0));
}
/** "Select all 214 matching". */
export const bulkSelectAllMatching = (count: number): string => `Select all ${grouped(count)} matching`;
/** "All 214 matching selected". */
export const bulkAllMatchingSelected = (count: number): string => `All ${grouped(count)} matching selected`;
/** "1,214 match. Narrow the filters to change up to 1,000 at once." */
export const bulkTooManyMatching = (count: number): string =>
  `${grouped(count)} match. Narrow the filters to change up to ${grouped(BULK.max)} at once.`;

export const bulkFiled = (count: number, categoryName: string): string => `Filed ${grouped(count)} as ${categoryName}.`;
export const bulkLabelAdded = (count: number, labelName: string): string => `Added ${labelName} to ${grouped(count)}.`;
export const bulkLabelRemoved = (count: number, labelName: string): string => `Removed ${labelName} from ${grouped(count)}.`;
export const bulkMarkedReviewed = (count: number): string => `Marked ${grouped(count)} reviewed.`;
export const bulkMovedToNeedsReview = (count: number): string => `Moved ${grouped(count)} back to Needs review.`;
export const bulkExcluded = (count: number): string => `Left ${grouped(count)} out of budgets.`;
export const bulkIncluded = (count: number): string => `Counted ${grouped(count)} in budgets again.`;

/**
 * What a category or label change did, from the server's numbers (`resultMessage`): "Filed 2 as Groceries. 1 marked
 * reviewed. 1 split purchase kept its split." Undo only when something changed.
 */
export function bulkResultMessage(
  kind: "category" | "addLabel" | "removeLabel",
  name: string,
  r: { updated: number; reviewed: number; splitsKept: number },
): { text: string; canUndo: boolean } {
  if (r.updated <= 0) return { text: kind === "category" && r.splitsKept > 0 ? BULK.onlySplits : BULK.nothingChanged, canUndo: false };
  if (kind === "addLabel") return { text: bulkLabelAdded(r.updated, name), canUndo: true };
  if (kind === "removeLabel") return { text: bulkLabelRemoved(r.updated, name), canUndo: true };
  const parts = [bulkFiled(r.updated, name)];
  if (r.reviewed > 0) parts.push(`${grouped(r.reviewed)} marked reviewed.`);
  if (r.splitsKept === 1) parts.push("1 split purchase kept its split.");
  else if (r.splitsKept > 1) parts.push(`${grouped(r.splitsKept)} split purchases kept their splits.`);
  return { text: parts.join(" "), canUndo: true };
}

/** Set category's subtitle: "3 selected. Marks 1 reviewed. 1 split purchase keeps its split." */
export function bulkCategorySubtitle(selected: number, needReview: number, splits: number): string {
  const more: string[] = [];
  if (needReview > 0) more.push(`Marks ${grouped(needReview)} reviewed.`);
  if (splits === 1) more.push("1 split purchase keeps its split.");
  else if (splits > 1) more.push(`${grouped(splits)} split purchases keep their splits.`);
  return more.length ? `${bulkSelectedCount(selected)}. ${more.join(" ")}` : bulkSelectedCount(selected);
}
/** The same for "all matching": the unloaded rows aren't known. */
export const bulkCategorySubtitleAllMatching = (count: number): string =>
  `${bulkAllMatchingSelected(count)}. Marks them reviewed. Split purchases keep their splits.`;

/** "Put 3 back." / "Put 2 back. 1 couldn't be: it's gone or hidden now." */
export function bulkUndone(restored: number, skipped: number): string {
  const back = `Put ${grouped(restored)} back.`;
  if (skipped <= 0) return back;
  if (skipped === 1) return `${back} 1 couldn't be: it's gone or hidden now.`;
  return `${back} ${grouped(skipped)} couldn't be: they're gone or hidden now.`;
}
