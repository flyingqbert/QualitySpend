const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;

/**
 * Overview's `?month=`: a real month (01–12) that the month picker offers; anything else (missing, `2026-13`,
 * `2026-1`, a month outside the picker's range) falls back to this month.
 */
export function overviewMonth(param: string | null, options: readonly string[], thisMonth: string): string {
  return param !== null && MONTH.test(param) && options.includes(param) ? param : thisMonth;
}
