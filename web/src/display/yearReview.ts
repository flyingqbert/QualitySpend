import { monthTitle } from "./dates";
import { formatMoney, formatMoneyWhole } from "./money";

/**
 * Port of `:shared` `YearReviewDisplay` (display/YearReviewDisplay.kt): a calendar year's months and what each one spent.
 * The total is the server's, never the sum of the cards (a purchase dated in a month that hasn't started counts in it).
 * Tested against test/golden/year-review.json.
 */

export const YEAR_REVIEW = { title: "Year in review", backLabel: "Back to Overview", loadingLabel: "Loading year" } as const;

const SO_FAR = "so far";

/** The wire `SpendingYearDto` fields the page reads. */
export interface SpendingYearLike {
  year: number;
  months: readonly { month: string; totalSpentCents: number }[];
  totalSpentCents: number;
}

/** `YearMonthCard`: one month's card. */
export interface YearMonthCard {
  /** "2026-11". */
  month: string;
  /** "November". */
  name: string;
  /** "$2,219", whole dollars; null for a month that hasn't started. */
  amount: string | null;
  /** "so far" for the current month. */
  note: string | null;
  /** False for a month that hasn't started: nothing to open. */
  canOpen: boolean;
  /** "November 2026, $2,219.36 spent so far". */
  accessibilityText: string;
}

/** `YearReviewModel`. */
export interface YearReview {
  /** "Spent in 2026 so far" / "Spent in 2025". */
  heading: string;
  /** "$29,174.36", exact. */
  total: string;
  /** "No spending in 2024." when every month is zero. */
  emptyText: string | null;
  months: YearMonthCard[];
}

/** `YearReviewDisplay.model`. */
export function yearReview(y: SpendingYearLike, today: string): YearReview {
  return {
    heading: `Spent in ${y.year}${y.year === Number(today.slice(0, 4)) ? ` ${SO_FAR}` : ""}`,
    total: formatMoney(y.totalSpentCents),
    emptyText: y.months.every((m) => m.totalSpentCents === 0) ? `No spending in ${y.year}.` : null,
    months: y.months.map((m) => card(m, today.slice(0, 7))),
  };
}

function card(m: { month: string; totalSpentCents: number }, thisMonth: string): YearMonthCard {
  const title = monthTitle(m.month);
  const name = title.split(" ")[0]!;
  if (m.month > thisMonth) return { month: m.month, name, amount: null, note: null, canOpen: false, accessibilityText: `${title}, not started yet` };
  const note = m.month === thisMonth ? SO_FAR : null;
  return {
    month: m.month,
    name,
    amount: formatMoneyWhole(m.totalSpentCents),
    note,
    canOpen: true,
    accessibilityText: `${title}, ${formatMoney(m.totalSpentCents)} spent${note ? ` ${note}` : ""}`,
  };
}

/** `YearSwitcherModel`: the years the arrows go to (null = that arrow is off) and their labels. */
export interface YearSwitcherDisplay {
  title: string;
  previousYear: number | null;
  nextYear: number | null;
  previousLabel: string;
  nextLabel: string;
}

/**
 * `YearReviewDisplay.switcher`: no further forward than this year, no further back than [firstYear], the first one with
 * spending (null = not known yet, so there's no going back).
 */
export function yearSwitcher(year: number, firstYear: number | null, today: string): YearSwitcherDisplay {
  const previous = firstYear !== null && year - 1 >= firstYear ? year - 1 : null;
  const next = year + 1 <= Number(today.slice(0, 4)) ? year + 1 : null;
  return {
    title: String(year),
    previousYear: previous,
    nextYear: next,
    previousLabel: previous === null ? "Previous year" : `Previous year, ${previous}`,
    nextLabel: next === null ? "Next year" : `Next year, ${next}`,
  };
}
