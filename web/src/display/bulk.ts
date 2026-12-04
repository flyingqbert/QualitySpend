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
} as const;

/** 1214 → "1,214". */
const grouped = (n: number): string => String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ",");

/** "Select Chipotle, $23.85". */
export const bulkSelectLabel = (merchant: string, amountCents: number): string => `Select ${merchant}, ${formatMoney(amountCents)}`;
/** "Select all 12 shown". */
export const bulkSelectShown = (shown: number): string => `Select all ${shown} shown`;
/** "3 selected". */
export const bulkSelectedCount = (count: number): string => `${count} selected`;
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

/** "Put 3 back." / "Put 2 back. 1 couldn't be: it's gone or hidden now." */
export function bulkUndone(restored: number, skipped: number): string {
  const back = `Put ${grouped(restored)} back.`;
  if (skipped <= 0) return back;
  if (skipped === 1) return `${back} 1 couldn't be: it's gone or hidden now.`;
  return `${back} ${grouped(skipped)} couldn't be: they're gone or hidden now.`;
}
