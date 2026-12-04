import { formatMoney } from "./money";

/**
 * Port of `:shared` `ReviewDisplay` (display/ReviewDisplay.kt): the review queue's header, position, "Next: …" line and
 * the sentence announced after an item is reviewed. Tested word for word against test/golden/review.json.
 */
export const REVIEW_CAUGHT_UP_TITLE = "All caught up";
export const REVIEW_CAUGHT_UP_BODY = "Nothing left to review. New transactions show up here.";
export const REVIEW_LAST_ONE = "This is the last one to review";

/** "6 to review"; "Nothing to review". */
export const reviewQueueCount = (count: number): string => (count <= 0 ? "Nothing to review" : `${count} to review`);

/** "1 of 6". */
export const reviewPosition = (index: number, count: number): string => `${index + 1} of ${count}`;

/** "Suggested: Dining out". */
export const reviewSuggestion = (categoryName: string): string => `Suggested: ${categoryName}`;

/** "Confirm Dining out". */
export const reviewConfirmLabel = (categoryName: string): string => `Confirm ${categoryName}`;

/** "Next: Amazon, $34.99 · 5 more to review", or [REVIEW_LAST_ONE]. */
export function reviewNextLine(nextMerchant: string | null, nextAmountCents: number | null, remainingAfter: number): string {
  if (nextMerchant === null || nextAmountCents === null || remainingAfter <= 0) return REVIEW_LAST_ONE;
  return `Next: ${nextMerchant}, ${formatMoney(nextAmountCents)} · ${remainingAfter} more to review`;
}

/** "Filed Chipotle as Dining out. Next: Amazon, $34.99. 4 left." (null category: "Marked Target reviewed."). */
export function reviewedAnnouncement(
  merchant: string,
  categoryName: string | null,
  nextMerchant: string | null,
  nextAmountCents: number | null,
  leftAfterNext: number,
): string {
  const done = categoryName !== null ? `Filed ${merchant} as ${categoryName}.` : `Marked ${merchant} reviewed.`;
  const next =
    nextMerchant === null || nextAmountCents === null
      ? `${REVIEW_CAUGHT_UP_TITLE}.`
      : `Next: ${nextMerchant}, ${formatMoney(nextAmountCents)}. ${leftAfterNext <= 0 ? "Last one." : `${leftAfterNext} left.`}`;
  return `${done} ${next}`;
}
