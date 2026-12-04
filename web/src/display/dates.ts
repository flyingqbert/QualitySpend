/**
 * Port of `:shared` Formatters (shared/.../display/Formatters.kt): en-US date and time text, identical on Android, iOS
 * and web. Dates are ISO `YYYY-MM-DD`, months `YYYY-MM`, instants ISO-8601. Tested against test/golden/display.json.
 */

const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
const WEEKDAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

interface Ymd {
  year: number;
  month: number; // 1-12
  day: number;
}

function parseDate(iso: string): Ymd {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  if (!m) throw new Error(`Not an ISO date: ${iso}`);
  return { year: Number(m[1]), month: Number(m[2]), day: Number(m[3]) };
}

function parseMonth(ym: string): { year: number; month: number } {
  const m = /^(\d{4})-(\d{2})$/.exec(ym);
  if (!m) throw new Error(`Not a YYYY-MM month: ${ym}`);
  return { year: Number(m[1]), month: Number(m[2]) };
}

const monthName = (month: number) => MONTHS[month - 1]!;
const monthAbbr = (month: number) => monthName(month).slice(0, 3);
const dayNumber = (d: Ymd) => Date.UTC(d.year, d.month - 1, d.day) / 86_400_000;
const weekday = (d: Ymd) => WEEKDAYS[new Date(Date.UTC(d.year, d.month - 1, d.day)).getUTCDay()]!;

/** "November 2026". */
export function monthTitle(ym: string): string {
  const { year, month } = parseMonth(ym);
  return `${monthName(month)} ${year}`;
}

/** "Nov 2026". */
export function monthShort(ym: string): string {
  const { year, month } = parseMonth(ym);
  return `${monthAbbr(month)} ${year}`;
}

/** "Nov 27". */
export function shortDate(iso: string): string {
  const d = parseDate(iso);
  return `${monthAbbr(d.month)} ${d.day}`;
}

/** "Fri, Nov 27". */
export function weekdayDate(iso: string): string {
  return `${weekday(parseDate(iso))}, ${shortDate(iso)}`;
}

/** "Nov 3 – Nov 18, 2026"; "Dec 20, 2025 – Jan 4, 2026" across years; "Nov 3, 2026" for one day. */
export function dateRange(from: string, to: string): string {
  const f = parseDate(from);
  const t = parseDate(to);
  if (from === to) return `${shortDate(from)}, ${f.year}`;
  if (f.year === t.year) return `${shortDate(from)} – ${shortDate(to)}, ${t.year}`;
  return `${shortDate(from)}, ${f.year} – ${shortDate(to)}, ${t.year}`;
}

/** Transaction list group header: "Today · Sat, Nov 28", "Yesterday · Fri, Nov 27", "Tue, Nov 24"; the year when it differs. */
export function dayHeader(iso: string, today: string): string {
  const d = parseDate(iso);
  const t = parseDate(today);
  const base = weekdayDate(iso) + (d.year !== t.year ? `, ${d.year}` : "");
  const diff = dayNumber(t) - dayNumber(d);
  if (diff === 0) return `Today · ${base}`;
  if (diff === 1) return `Yesterday · ${base}`;
  return base;
}

/** "2 days left", "1 day left", "Last day" (for the server's `daysLeft`). */
export function daysLeftText(left: number): string {
  if (left === 0) return "Last day";
  if (left === 1) return "1 day left";
  return `${left} days left`;
}

/** "just now", "2 min ago", "3 hours ago", "yesterday", then the date when known ("Nov 27"), else "5 days ago". */
export function ago(then: string | Date, now: string | Date, thenDate?: string): string {
  const ms = new Date(now).getTime() - new Date(then).getTime();
  const minutes = Math.trunc(ms / 60_000);
  const hours = Math.trunc(ms / 3_600_000);
  if (minutes < 1) return "just now";
  if (minutes < 60) return `${minutes} min ago`;
  if (hours === 1) return "1 hour ago";
  if (hours < 24) return `${hours} hours ago`;
  if (hours < 48) return "yesterday";
  if (thenDate) return shortDate(thenDate);
  return `${Math.trunc(ms / 86_400_000)} days ago`;
}

/** "3 transactions", "1 transaction". */
export function count(n: number, one: string, many: string = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}
