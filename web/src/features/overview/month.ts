import { recentMonths } from "@/display";

const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;
/** The first year the API answers for (`GET /v1/spending/years/{year}`). */
export const FIRST_YEAR = 1900;

/** "2026-11": a real month (01–12) the API can answer for. */
export const isMonth = (param: string | null): param is string => param !== null && MONTH.test(param) && Number(param.slice(0, 4)) >= FIRST_YEAR;

/**
 * Overview's `?month=`: any month that has started, as Year in review links to them; anything else (missing, `2026-13`,
 * `2026-1`, a month to come) falls back to this month.
 */
export function overviewMonth(param: string | null, thisMonth: string): string {
  return isMonth(param) && param <= thisMonth ? param : thisMonth;
}

/** Overview on [month]; this month is the plain page. */
export const overviewHref = (month: string, thisMonth: string): string => (month === thisMonth ? "/" : `/?month=${month}`);

/**
 * The month switcher's months, newest first: this month and the ones before it, [count] in all, or back through January
 * of [shown]'s year when that's further, so the arrows and the picker work on an older month too.
 */
export function monthOptions(today: string, count: number, shown: string): string[] {
  const through = (Number(today.slice(0, 4)) - Number(shown.slice(0, 4))) * 12 + Number(today.slice(5, 7));
  return recentMonths(today, Math.max(count, through));
}
