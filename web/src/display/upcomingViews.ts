import {
  upcomingAccessibilityText,
  upcomingAmountText,
  upcomingCardEmptyText,
  upcomingSectionItems,
  upcomingSections,
  upcomingSectionTitle,
  upcomingSubtitle,
  upcomingTotalText,
  type UpcomingItemLike,
  type UpcomingListLike,
  type UpcomingSection,
} from "./upcomingWords";

/**
 * Port of `:shared` UpcomingViews.kt (design/upcoming-expenses/plan.md §3, §4, §2.6): which parts of Upcoming's card
 * and screen apply in each state. The server decides statuses, sections, card rows and totals; `upcomingWords` words
 * them; these only pick: the card is hidden unless it's the current month and something recurs, a stale list (its
 * `today` isn't this browser's date) shows no card rows and no totals, loading / error / staleError / empty for the
 * screen. Tested against `views` in test/golden/upcoming.json.
 */

/** What these read from a query: its data (kept across a failed refetch) and the last error. */
export interface UpcomingSource<L extends UpcomingListLike = UpcomingListLike> {
  value: L | null | undefined;
  /** `AppError.readMessage` of the last failed load, or null. */
  readError: string | null;
}

/** One series row (card and screen): merchant, "{date} · {cadence}", amount, and the one spoken sentence. */
export interface UpcomingRowModel {
  id: string;
  merchant: string;
  subtitle: string;
  amount: string;
  accessibilityText: string;
}

export const upcomingRow = (item: UpcomingItemLike, today: string, fresh: boolean, onCard: boolean): UpcomingRowModel => ({
  id: item.id,
  merchant: item.merchant,
  subtitle: upcomingSubtitle(item, today, fresh, onCard),
  amount: upcomingAmountText(item),
  accessibilityText: upcomingAccessibilityText(item, today, fresh),
});

/** The list was made for [localToday] (shared `UpcomingList.isFreshFor`). */
export const upcomingIsFresh = (list: Pick<UpcomingListLike, "today">, localToday: string): boolean => list.today === localToday;

/**
 * Overview › Upcoming. [rows] are the server's card rows; empty when the list is stale or failed to load.
 * [refetching]: a stale list is being refetched (no rows yet): one placeholder row, never an empty card.
 * [error]: the load error with "Try again" (nothing cached, or a stale list whose refetch failed).
 */
export interface UpcomingCardModel {
  total: string | null;
  rows: UpcomingRowModel[];
  emptyText: string | null;
  refetching: boolean;
  error: string | null;
}

const EMPTY_CARD: UpcomingCardModel = { total: null, rows: [], emptyText: null, refetching: false, error: null };

/**
 * The card, or null (no card): not the current month, still loading with nothing cached, or nothing is recurring. A
 * refresh that fails over a fresh list keeps the rows and says nothing (Overview's own banner covers sync errors).
 */
export function upcomingCard(source: UpcomingSource | null, localToday: string, isCurrentMonth: boolean): UpcomingCardModel | null {
  if (!isCurrentMonth || source === null) return null;
  const list = source.value;
  if (!list) return source.readError !== null ? { ...EMPTY_CARD, error: source.readError } : null;
  if (list.items.length === 0) return null;
  if (!upcomingIsFresh(list, localToday)) return { ...EMPTY_CARD, refetching: source.readError === null, error: source.readError };
  return {
    ...EMPTY_CARD,
    total: upcomingTotalText(list, true),
    rows: list.items.filter((i) => i.onCard).map((i) => upcomingRow(i, localToday, true, true)),
    emptyText: upcomingCardEmptyText(list),
  };
}

export interface UpcomingSectionModel {
  section: UpcomingSection;
  title: string;
  rows: UpcomingRowModel[];
}

/** The Upcoming screen's content. */
export interface UpcomingScreenModel {
  /** Nothing cached yet: skeleton rows. */
  loading: boolean;
  /** Nothing cached and the load failed: the full error with "Try again". */
  error: string | null;
  /** Cached rows shown and the last fetch failed (offline, or stale after midnight): the banner above them. */
  staleError: string | null;
  /** Loaded with no series at all: the empty state. */
  empty: boolean;
  /** Non-empty sections only, in the server's order; a stale list has absolute dates and no total. */
  sections: UpcomingSectionModel[];
  /** Merchants hidden with "Not recurring": "Bring back" restores them. */
  dismissed: { id: string; merchant: string }[];
}

export function upcomingScreen(source: UpcomingSource, localToday: string): UpcomingScreenModel {
  const list = source.value ?? null;
  const base: UpcomingScreenModel = {
    loading: list === null && source.readError === null,
    error: list === null ? source.readError : null,
    staleError: list !== null ? source.readError : null,
    empty: false,
    sections: [],
    dismissed: [],
  };
  if (list === null) return base;
  const fresh = upcomingIsFresh(list, localToday);
  return {
    ...base,
    empty: list.items.length === 0,
    sections: upcomingSections(list).map((s) => ({
      section: s,
      title: upcomingSectionTitle(s, list, fresh),
      rows: upcomingSectionItems(list, s).map((i) => upcomingRow(i, localToday, fresh, false)),
    })),
    dismissed: list.dismissed.map((d) => ({ id: d.id, merchant: d.merchant })),
  };
}
