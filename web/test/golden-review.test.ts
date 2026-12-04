/**
 * Golden parity for Review (PLAN §8): the TypeScript port of `:shared` `ReviewDisplay` equals what `:shared` produces
 * for the fixture queue (test/golden/review.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  REVIEW_CAUGHT_UP_BODY,
  REVIEW_CAUGHT_UP_TITLE,
  REVIEW_LAST_ONE,
  reviewConfirmLabel,
  reviewedAnnouncement,
  reviewNextLine,
  reviewPosition,
  reviewQueueCount,
  reviewSuggestion,
} from "@/display";
import golden from "./golden/review.json";
import fixture from "./fixtures/transactions.json";

describe("review words", () => {
  it("constants", () => {
    expect(REVIEW_CAUGHT_UP_TITLE).toBe(golden.caughtUpTitle);
    expect(REVIEW_CAUGHT_UP_BODY).toBe(golden.caughtUpBody);
    expect(REVIEW_LAST_ONE).toBe(golden.lastOne);
  });
  it("the fixture queue is the needs-review rows in server order", () => {
    expect(fixture.items.filter((t) => t.needsReview).map((t) => t.id)).toEqual(golden.queueIds);
  });
  it.each(golden.queueCounts)("$text", (c) => expect(reviewQueueCount(c.count)).toBe(c.text));
  it.each(golden.steps)("$id", (s) => {
    const i = golden.queueIds.indexOf(s.id);
    expect(reviewPosition(i, golden.queueIds.length)).toBe(s.position);
    expect(reviewNextLine(s.nextMerchant, s.nextAmountCents, s.remainingAfter)).toBe(s.nextLine);
    expect(reviewedAnnouncement(s.merchant, s.categoryName, s.nextMerchant, s.nextAmountCents, s.leftAfterNext)).toBe(s.announcement);
  });
  it.each(golden.suggestions)("$categoryName", (c) => {
    expect(reviewSuggestion(c.categoryName)).toBe(c.suggestion);
    expect(reviewConfirmLabel(c.categoryName)).toBe(c.confirm);
  });
});
