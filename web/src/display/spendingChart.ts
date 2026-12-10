import { formatMoney } from "./money";
import { monthTitle } from "./dates";

/**
 * Port of `:shared` `SpendingChartDisplay` and `SpendingGraph`: the graph on Overview's Spent card. The server sends the
 * running totals; this words them and takes the daily differences. Tested against test/golden/overview.json.
 */

/** Which graph; the ids are what's stored under [SPENDING_GRAPH_KEY]. */
export type SpendingGraph = "total" | "daily" | "none";
export const SPENDING_GRAPH_KEY = "spending_graph";
export const SPENDING_GRAPH_DEFAULT: SpendingGraph = "total";
export const SPENDING_GRAPHS: readonly { id: SpendingGraph; title: string; subtitle: string }[] = [
  { id: "total", title: "Running total", subtitle: "This month against last month" },
  { id: "daily", title: "Daily", subtitle: "What you spent each day" },
  { id: "none", title: "No graph", subtitle: "Just the total and your budget" },
];

export const SPENDING_CHART = {
  settingsA11y: "Choose the spending graph",
  sheetTitle: "Graph",
  dailyKey: "Per day",
} as const;

/** The wire `SpendingDaysDto`. */
export interface SpendingDaysLike {
  totalsCents: readonly number[];
  previousTotalsCents: readonly number[];
}

/** `SpendingChartModel`: amounts in cents, index 0 = the 1st. */
export interface SpendingChartDisplay {
  monthLabel: string;
  previousLabel: string | null;
  /** The longer of the two months. */
  days: number;
  dayTicks: number[];
  totals: readonly number[];
  previousTotals: readonly number[];
  daily: number[];
  totalHeadline: string | null;
  dailyHeadline: string | null;
  totalDescription: string;
  dailyDescription: string;
  /** "Dec 9: $812.00 · Nov 9: $905.12" for a day from 1; a month without it is left out. */
  totalAt: (day: number) => string;
  /** "Dec 9: $70.00". */
  dailyAt: (day: number) => string;
}

const compared = (diff: number, to: string): string =>
  diff === 0 ? `Same as ${to}` : diff < 0 ? `${formatMoney(-diff)} less than ${to}` : `${formatMoney(diff)} more than ${to}`;

const name = (month: string): string => monthTitle(month).split(" ")[0]!;

/** The month before "2026-12", and how many days [month] has. */
function around(month: string): { before: string; days: number } {
  const [y, m] = month.split("-").map(Number) as [number, number];
  const before = m === 1 ? `${y - 1}-12` : `${y}-${String(m - 1).padStart(2, "0")}`;
  return { before, days: new Date(Date.UTC(y, m, 0)).getUTCDate() };
}

/** The graph for [month] ("2026-12"), or null with nothing to draw (nothing spent yet, or an older server). */
export function spendingChart(d: SpendingDaysLike | null | undefined, month: string, isCurrentMonth: boolean): SpendingChartDisplay | null {
  const totals = d?.totalsCents ?? [];
  if (!d || totals.every((t) => t === 0)) return null;
  const previous = d.previousTotalsCents;
  const { before, days } = around(month);
  const label = name(month).slice(0, 3);
  const previousLabel = previous.length > 0 ? name(before).slice(0, 3) : null;
  const daily = totals.map((t, i) => t - (totals[i - 1] ?? 0));
  const span = Math.max(days, totals.length, previous.length);
  const end = totals.at(-1)!;

  let totalHeadline: string | null = null;
  if (previous.length > 0) {
    // A shorter last month compares with its last day (the 31st against Nov 30); a finished month, end to end.
    const then = isCurrentMonth ? previous[Math.min(totals.length, previous.length) - 1]! : previous.at(-1)!;
    totalHeadline = compared(end - then, isCurrentMonth ? "this time last month" : name(before));
  }
  const most = Math.max(...daily);
  const dailyHeadline = most > 0 ? `Biggest day: ${formatMoney(most)} on ${label} ${daily.indexOf(most) + 1}` : null;
  const on = (l: string | null, values: readonly number[], day: number) => {
    const v = values[day - 1];
    return v === undefined ? null : `${l} ${day}: ${formatMoney(v)}`;
  };
  const say = (first: string, headline: string | null) => (headline ? `${first}. ${headline}` : first);
  return {
    monthLabel: label,
    previousLabel,
    days: span,
    dayTicks: [1, 8, 15, 22, span],
    totals,
    previousTotals: previous,
    daily,
    totalHeadline,
    dailyHeadline,
    totalDescription: say(`Running total for ${name(month)}, ${formatMoney(end)}`, totalHeadline),
    dailyDescription: say(`Spending per day in ${name(month)}`, dailyHeadline),
    totalAt: (day) => [on(label, totals, day), on(previousLabel, previous, day)].filter((t) => t !== null).join(" · "),
    dailyAt: (day) => on(label, daily, day) ?? "",
  };
}
