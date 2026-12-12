/**
 * Golden parity for Upcoming (design/upcoming-expenses/plan.md §8, §9): `upcomingWords.ts` says what shared
 * `UpcomingDisplay` says, and `upcomingViews.ts` picks what shared `UpcomingViews.kt` picks, for the same wire items
 * (test/golden/upcoming.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  UPCOMING,
  upcomingAccessibilityText,
  upcomingAmountText,
  upcomingCadenceText,
  upcomingCard,
  upcomingCardEmptyText,
  upcomingDateText,
  upcomingDismissedMessage,
  upcomingRestoredMessage,
  upcomingScreen,
  upcomingSections,
  upcomingSectionTitle,
  upcomingSheetModel,
  upcomingSubtitle,
  upcomingTotalText,
  type UpcomingItemLike,
  type UpcomingListLike,
} from "@/display";
import { OFFLINE } from "@/api/errors";
import golden from "./golden/upcoming.json";
import fixture from "./fixtures/upcoming.json";

type Row = (typeof golden.cases)[number];

function expectRow(c: Row, today: string) {
  const item = c.item as UpcomingItemLike;
  expect(upcomingDateText(item, today, true)).toBe(c.dateText);
  expect(upcomingDateText(item, today, false)).toBe(c.dateTextStale);
  expect(upcomingCadenceText(item)).toBe(c.cadenceText);
  expect(upcomingAmountText(item)).toBe(c.amountText);
  expect(upcomingSubtitle(item, today, true, true)).toBe(c.cardSubtitle);
  expect(upcomingSubtitle(item, today, true, false)).toBe(c.screenSubtitle);
  expect(upcomingSubtitle(item, today, false, false)).toBe(c.screenSubtitleStale);
  expect(upcomingAccessibilityText(item, today, true)).toBe(c.accessibilityText);
  expect(upcomingAccessibilityText(item, today, false)).toBe(c.accessibilityTextStale);
  expect(upcomingSheetModel(item, today, true)).toEqual(c.sheet);
}

describe("Upcoming words", () => {
  it("constants", () => expect({ ...UPCOMING }).toEqual(golden.constants));
  it("toasts", () => {
    expect(upcomingDismissedMessage("Xcel Energy")).toBe(golden.dismissedMessage);
    expect(upcomingRestoredMessage("Xcel Energy")).toBe(golden.restoredMessage);
  });
  it("the fixture is the sample list", () => {
    expect(fixture.today).toBe(golden.sample.today);
    expect(fixture.items).toEqual(golden.sample.items.map((r) => r.item));
  });
  it.each(golden.sample.items)("sample: $item.merchant", (c) => expectRow(c as Row, golden.sample.today));
  it.each(golden.cases)("$item.merchant $item.dateKind $item.expectedOn: $dateText", (c) => expectRow(c, golden.casesToday));

  it("sample totals, sections and card line", () => {
    const list = fixture as UpcomingListLike;
    expect(upcomingTotalText(list, true)).toBe(golden.sample.totalText);
    expect(upcomingTotalText(list, false)).toBe(golden.sample.totalTextStale);
    expect(upcomingCardEmptyText(list)).toBe(golden.sample.cardEmptyText);
    expect(upcomingSections(list).map((s) => ({ section: s, title: upcomingSectionTitle(s, list, true), titleStale: upcomingSectionTitle(s, list, false) }))).toEqual(
      golden.sample.sections,
    );
  });
  it.each(golden.totals)("total $totalCents approx $totalApprox", (c) => {
    const list = { totalCents: c.totalCents, totalApprox: c.totalApprox, horizonDays: 30 };
    expect(upcomingTotalText(list, true)).toBe(c.totalText);
    expect(upcomingTotalText(list, false)).toBe(c.totalTextStale);
    expect(upcomingSectionTitle("next30", list, true)).toBe(c.next30Title);
    expect(upcomingSectionTitle("next30", list, false)).toBe(c.next30TitleStale);
  });
});

describe("Upcoming views", () => {
  const v = golden.views;
  const lists = v.lists as Record<string, UpcomingListLike>;
  it("the error is offline, and the sample list is the fixture", () => {
    expect(v.errorKind).toBe(OFFLINE.kind);
    expect(lists.sample).toEqual(fixture);
  });
  const source = (c: { list: string | null; error: boolean }) => ({ value: c.list ? lists[c.list] : null, readError: c.error ? OFFLINE.readMessage : null });

  it.each(v.cards)("card: $name", (c) => {
    // Shared's "loading, nothing cached" is no source at all (Overview before the first answer).
    const s = c.list === null && !c.error ? null : source(c);
    expect(upcomingCard(s, c.localToday, c.currentMonth)).toEqual(c.card);
  });
  it("card: loading with an empty source is hidden too", () => expect(upcomingCard({ value: undefined, readError: null }, "2026-11-28", true)).toBeNull());
  it.each(v.screens)("screen: $name", (c) => expect(upcomingScreen(source(c), c.localToday)).toEqual(c.screen));
});
