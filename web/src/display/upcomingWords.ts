import { shortDate, weekdayDate } from "./dates";
import { formatMoney, formatMoneyWhole } from "./money";

/**
 * Port of `:shared` `UpcomingDisplay` (display/UpcomingDisplay.kt; design/upcoming-expenses/plan.md §5, §6): words
 * only. The server decides every status, section, date kind, card row and the total for the `today` it echoes; nothing
 * here recomputes them. Tested word for word against test/golden/upcoming.json.
 *
 * [fresh]: the list's `today` is this browser's date. A stale list never shows relative words ("Today", "Tomorrow", a
 * weekday for being near) or totals: rows read absolute dates ("Fri, Dec 11").
 */

/** The wire `UpcomingItemDto` fields the words read. Wire values this build doesn't know read as shared's defaults. */
export interface UpcomingItemLike {
  id: string;
  merchant: string;
  status: string;
  section: string;
  onCard: boolean;
  cadence: string | null;
  stepDays: number | null;
  expectedOn: string | null;
  earliest: string | null;
  latest: string | null;
  dateKind: string;
  dropAfter: string | null;
  usualCents: number;
  amountVaries: boolean;
  minCents: number | null;
  maxCents: number | null;
  recentCount: number;
  lastChargedOn: string;
  lastPending: boolean;
  source: string;
}

/** The wire `UpcomingListDto`. */
export interface UpcomingListLike<I extends UpcomingItemLike = UpcomingItemLike> {
  today: string;
  horizonDays: number;
  totalCents: number;
  totalApprox: boolean;
  items: I[];
  dismissed: { id: string; merchant: string }[];
}

export type UpcomingStatus = "upcoming" | "late" | "unknown";
export type UpcomingSection = "late" | "next30" | "later" | "unknown";
type DateKind = "single" | "range" | "around" | "by" | "unknown";

export const UPCOMING_SECTIONS: readonly UpcomingSection[] = ["late", "next30", "later", "unknown"];

/** Shared's lenient parsing: an unknown status reads as unknown, an unknown section as later, an unknown date kind as unknown. */
export const upcomingStatus = (s: string): UpcomingStatus => (s === "upcoming" || s === "late" ? s : "unknown");
export const upcomingSection = (s: string): UpcomingSection => ((UPCOMING_SECTIONS as readonly string[]).includes(s) ? (s as UpcomingSection) : "later");
const dateKind = (s: string): DateKind => (["single", "range", "around", "by"].includes(s) ? (s as DateKind) : "unknown");

export const UPCOMING = {
  TITLE: "Upcoming",
  SEE_ALL: "See all",
  SEE_ALL_LABEL: "See all upcoming charges",
  SHOW_DETAILS: "Show details",
  CARD_EMPTY: "Nothing due in the next 30 days.",
  LATE: "Late",
  LATER: "Later",
  DATE_UNKNOWN: "Date unknown",
  NOT_RECURRING: "Not recurring",
  NOT_RECURRING_SUBTITLE: "Stop showing it here and stop labeling new charges Recurring",
  NOT_RECURRING_LABEL: "Mark not recurring",
  BRING_BACK: "Bring back",
  UNDO: "Undo",
  TRY_AGAIN: "Try again",
  INFO_NOTE: "Found from charges that repeat. Label a purchase Recurring to add its merchant.",
  EMPTY_TITLE: "No recurring charges yet",
  EMPTY_BODY: "Subscriptions and bills show up here after they've been charged a few times. To add one now, label a purchase Recurring.",
  NEXT_CHARGE: "Next charge",
  USUALLY: "Usually",
  HOW_OFTEN: "How often",
  RECENT_CHARGES: "Recent charges",
  UNKNOWN_NOTE: "Not enough charges yet to tell when it repeats.",
} as const;

/** A date further than this from today, in another year, shows its year. */
const YEAR_AFTER_DAYS = 183;
/** Up to this many days ahead, a single date reads as its weekday. */
const WEEKDAY_DAYS = 6;

const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
const WEEKDAYS = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"];

const ymd = (iso: string) => {
  const [y, m, d] = iso.split("-").map(Number);
  return { year: y!, month: m!, day: d! };
};
const dayNumber = (iso: string) => {
  const d = ymd(iso);
  return Date.UTC(d.year, d.month - 1, d.day) / 86_400_000;
};
/** Days from [a] to [b] (kotlinx `daysUntil`). */
const daysUntil = (a: string, b: string) => dayNumber(b) - dayNumber(a);

// ---------- rows

/** The next date's words ("Tomorrow", "Dec 16–19", "Around Dec 22", "By Dec 19", "Date unknown"). */
export function upcomingDateText(item: UpcomingItemLike, today: string, fresh: boolean): string {
  const { expectedOn: expected, earliest, latest } = item;
  let text: string | null = null;
  switch (dateKind(item.dateKind)) {
    case "single":
      text = expected ? day(expected, today, fresh) : null;
      break;
    case "range":
      text = earliest && latest ? range(earliest, latest, today, fresh) : expected ? day(expected, today, fresh) : null;
      break;
    case "around":
      text = expected ? "Around " + (relative(expected, today, fresh)?.toLowerCase() ?? plain(expected, today)) : null;
      break;
    case "by": {
      const d = latest ?? expected;
      text = d ? by(d, today, fresh) : null;
      break;
    }
    case "unknown":
      text = null;
  }
  return text ?? UPCOMING.DATE_UNKNOWN;
}

/** "Weekly", "Every 2 weeks", "Every 28 days", "Monthly", "Every 3 months", "Yearly"; null without a cadence. */
export function upcomingCadenceText(item: Pick<UpcomingItemLike, "cadence" | "stepDays">): string | null {
  switch (item.cadence) {
    case "weekly":
      return "Weekly";
    case "biweekly":
      return "Every 2 weeks";
    case "monthly":
      return item.stepDays !== null ? `Every ${item.stepDays} days` : "Monthly";
    case "quarterly":
      return "Every 3 months";
    case "yearly":
      return "Yearly";
    default:
      return null;
  }
}

/** "$15.49", or "about $84" (whole dollars) when the amount varies. */
export const upcomingAmountText = (item: Pick<UpcomingItemLike, "usualCents" | "amountVaries">): string =>
  item.amountVaries ? "about " + formatMoneyWhole(item.usualCents) : formatMoney(item.usualCents);

const join = (parts: (string | null | undefined)[], sep: string) => parts.filter((p): p is string => p !== null && p !== undefined).join(sep);

/**
 * The row's second line. Upcoming: "{date} · {cadence}". Late: "Late · expected Dec 3" on Overview's card ([onCard]),
 * "Expected Dec 3 · Monthly" on the screen (under the Late header). Unknown: "Last charged Feb 9 · labeled Recurring".
 */
export function upcomingSubtitle(item: UpcomingItemLike, today: string, fresh: boolean, onCard: boolean): string {
  switch (upcomingStatus(item.status)) {
    case "late": {
      const d = item.expectedOn ?? item.latest;
      const expected = d ? plain(d, today) : null;
      if (expected === null) return join([UPCOMING.LATE, upcomingCadenceText(item)], " · ");
      if (onCard) return `Late · expected ${expected}`;
      return join([`Expected ${expected}`, upcomingCadenceText(item)], " · ");
    }
    case "unknown":
      return lastCharged(item, today);
    case "upcoming":
      return join([upcomingDateText(item, today, fresh), upcomingCadenceText(item)], " · ");
  }
}

/**
 * One screen-reader sentence per row: "Xcel Energy, about 84 dollars, expected between December 16 and 19, monthly",
 * "Spotify, late, expected December 3, $11.99, monthly", "Costco Membership, $65.00, date unknown, last charged February 9".
 */
export function upcomingAccessibilityText(item: UpcomingItemLike, today: string, fresh: boolean): string {
  const cadence = upcomingCadenceText(item)?.toLowerCase() ?? null;
  const amount = spokenAmount(item);
  switch (upcomingStatus(item.status)) {
    case "late": {
      const d = item.expectedOn ?? item.latest;
      return join([item.merchant, "late", d ? "expected " + spokenPlain(d, today) : null, amount, cadence], ", ");
    }
    case "unknown":
      return join([item.merchant, amount, "date unknown", "last charged " + spokenPlain(item.lastChargedOn, today)], ", ");
    case "upcoming":
      return join([item.merchant, amount, spokenDate(item, today, fresh), cadence], ", ");
  }
}

// ---------- card and screen

/** "About $2,356" / "$1,612.49" for the total; null when stale or nothing is counted. */
function totalAmount(list: Pick<UpcomingListLike, "totalCents" | "totalApprox">, about: string): string | null {
  if (list.totalCents === 0) return null;
  return list.totalApprox ? about + formatMoneyWhole(list.totalCents) : formatMoney(list.totalCents);
}

/** "About $2,356 in the next 30 days" / "$1,612.49 in the next 30 days"; null when stale or nothing is counted. */
export function upcomingTotalText(list: Pick<UpcomingListLike, "totalCents" | "totalApprox" | "horizonDays">, fresh: boolean): string | null {
  const amount = fresh ? totalAmount(list, "About ") : null;
  return amount === null ? null : `${amount} in the next ${list.horizonDays} days`;
}

/** "Nothing due in the next 30 days." when the server put nothing in Next 30 days (the card's only line then). */
export const upcomingCardEmptyText = (list: Pick<UpcomingListLike, "items">): string | null =>
  list.items.some((i) => upcomingSection(i.section) === "next30") ? null : UPCOMING.CARD_EMPTY;

/** "Late", "Next 30 days · about $2,356" (no total when stale), "Later", "Date unknown". */
export function upcomingSectionTitle(section: UpcomingSection, list: Pick<UpcomingListLike, "totalCents" | "totalApprox" | "horizonDays">, fresh: boolean): string {
  switch (section) {
    case "late":
      return UPCOMING.LATE;
    case "next30":
      return join([`Next ${list.horizonDays} days`, fresh ? totalAmount(list, "about ") : null], " · ");
    case "later":
      return UPCOMING.LATER;
    case "unknown":
      return UPCOMING.DATE_UNKNOWN;
  }
}

/** One section's rows, in the server's order. */
export const upcomingSectionItems = <I extends UpcomingItemLike>(list: Pick<UpcomingListLike<I>, "items">, section: UpcomingSection): I[] =>
  list.items.filter((i) => upcomingSection(i.section) === section);

/** The screen's sections in order, leaving out empty ones. */
export const upcomingSections = (list: Pick<UpcomingListLike, "items">): UpcomingSection[] => UPCOMING_SECTIONS.filter((s) => upcomingSectionItems(list, s).length > 0);

/** "Xcel Energy won't show as upcoming." (the toast after Not recurring, with Undo). */
export const upcomingDismissedMessage = (merchant: string): string => `${merchant} won't show as upcoming.`;

/** "Xcel Energy is back in Upcoming." (after Bring back). */
export const upcomingRestoredMessage = (merchant: string): string => `${merchant} is back in Upcoming.`;

// ---------- series sheet

/** The series sheet's summary. Notes are null when they don't apply; [accessibilityText] reads the whole card. */
export interface UpcomingSheetModel {
  title: string;
  nextCharge: string;
  usually: string;
  /** Null without a cadence: leave the row out. */
  howOften: string | null;
  /** "Between $71.40 and $97.12 over the last 6 charges." (amount varies). */
  rangeNote: string | null;
  /** "Expected Dec 3, no charge yet. It leaves this list if nothing comes by Jan 2." */
  lateNote: string | null;
  /** "Not enough charges yet to tell when it repeats." */
  unknownNote: string | null;
  /** "Charged Dec 11 · pending" (the newest charge hasn't posted). */
  pendingNote: string | null;
  accessibilityText: string;
}

export function upcomingSheetModel(item: UpcomingItemLike, today: string, fresh: boolean): UpcomingSheetModel {
  const status = upcomingStatus(item.status);
  const next = status === "late" ? UPCOMING.LATE : status === "unknown" ? UPCOMING.DATE_UNKNOWN : upcomingDateText(item, today, fresh);
  const range =
    item.amountVaries && item.minCents !== null && item.maxCents !== null
      ? `Between ${formatMoney(item.minCents)} and ${formatMoney(item.maxCents)} over the last ${item.recentCount} charges.`
      : null;
  const expected = item.expectedOn ?? item.latest;
  const late =
    status === "late"
      ? join([expected ? `Expected ${plain(expected, today)}, no charge yet.` : "No charge yet.", item.dropAfter ? `It leaves this list if nothing comes by ${plain(item.dropAfter, today)}.` : null], " ")
      : null;
  const unknown = status === "unknown" ? UPCOMING.UNKNOWN_NOTE : null;
  const pending = item.lastPending ? `Charged ${plain(item.lastChargedOn, today)} · pending` : null;
  const howOften = upcomingCadenceText(item);
  const spokenNext = status === "late" ? "late" : status === "unknown" ? "date unknown" : spokenDate(item, today, fresh).replace(/^expected /, "");
  const spokenLate =
    status === "late"
      ? join(
          [
            expected ? `Expected ${spokenPlain(expected, today)}, no charge yet.` : "No charge yet.",
            item.dropAfter ? `It leaves this list if nothing comes by ${spokenPlain(item.dropAfter, today)}.` : null,
          ],
          " ",
        )
      : null;
  const spoken = join(
    [
      `${UPCOMING.NEXT_CHARGE}, ${spokenNext}.`,
      `${UPCOMING.USUALLY}, ${spokenAmount(item)}.`,
      howOften ? `${UPCOMING.HOW_OFTEN}, ${howOften.toLowerCase()}.` : null,
      range,
      spokenLate,
      unknown,
      item.lastPending ? `Charged ${spokenPlain(item.lastChargedOn, today)}, pending.` : null,
    ],
    " ",
  );
  return { title: item.merchant, nextCharge: next, usually: upcomingAmountText(item), howOften, rangeNote: range, lateNote: late, unknownNote: unknown, pendingNote: pending, accessibilityText: spoken };
}

// ---------- date words

const lastCharged = (item: UpcomingItemLike, today: string) =>
  `Last charged ${plain(item.lastChargedOn, today)}` + (item.source === "labeled" ? " · labeled Recurring" : "");

const needsYear = (d: string, today: string) => ymd(d).year !== ymd(today).year && Math.abs(daysUntil(today, d)) >= YEAR_AFTER_DAYS;

/** "Dec 14", or "Mar 2, 2028" far off in another year. */
const plain = (d: string, today: string) => shortDate(d) + (needsYear(d, today) ? `, ${ymd(d).year}` : "");

/** "Today" / "Tomorrow" on a fresh list; null otherwise. */
function relative(d: string, today: string, fresh: boolean): string | null {
  if (!fresh) return null;
  const n = daysUntil(today, d);
  return n === 0 ? "Today" : n === 1 ? "Tomorrow" : null;
}

/** A single date: "Today", "Tomorrow", "Mon, Dec 14" (within 6 days), "Dec 14"; stale: always "Fri, Dec 11". */
function day(d: string, today: string, fresh: boolean): string {
  const rel = relative(d, today, fresh);
  if (rel) return rel;
  const n = daysUntil(today, d);
  const near = n >= 2 && n <= WEEKDAY_DAYS;
  return !fresh || near ? weekdayDate(d) + (needsYear(d, today) ? `, ${ymd(d).year}` : "") : plain(d, today);
}

/** "Dec 16–19", "Dec 30–Jan 2", "Tomorrow–Dec 19", "Mar 2–5, 2028", "Dec 30, 2027–Jan 2, 2028". */
function range(a: string, b: string, today: string, fresh: boolean): string {
  if (fresh && daysUntil(today, a) === 1) return "Tomorrow–" + plain(b, today);
  const A = ymd(a);
  const B = ymd(b);
  const sameMonth = A.month === B.month && A.year === B.year;
  if (!needsYear(a, today) && !needsYear(b, today)) return shortDate(a) + "–" + (sameMonth ? `${B.day}` : shortDate(b));
  if (A.year === B.year) return shortDate(a) + "–" + (A.month === B.month ? `${B.day}` : shortDate(b)) + `, ${B.year}`;
  return `${shortDate(a)}, ${A.year}–${shortDate(b)}, ${B.year}`;
}

/** "By Dec 19", "By tomorrow", or "Today" when the range ends today. */
function by(latest: string, today: string, fresh: boolean): string {
  const rel = relative(latest, today, fresh);
  return rel === "Today" ? "Today" : rel === "Tomorrow" ? "By tomorrow" : "By " + plain(latest, today);
}

// ---------- spoken

const spokenAmount = (item: Pick<UpcomingItemLike, "usualCents" | "amountVaries">) =>
  item.amountVaries ? "about " + formatMoneyWhole(item.usualCents).replace(/^\$/, "") + " dollars" : formatMoney(item.usualCents);

/** "December 14", or "March 2, 2028" far off in another year. */
const spokenPlain = (d: string, today: string) => {
  const p = ymd(d);
  return `${MONTHS[p.month - 1]} ${p.day}` + (needsYear(d, today) ? `, ${p.year}` : "");
};

const spokenWeekday = (d: string) => {
  const p = ymd(d);
  return WEEKDAYS[new Date(Date.UTC(p.year, p.month - 1, p.day)).getUTCDay()]!;
};

function spokenDay(d: string, today: string, fresh: boolean): string {
  const rel = relative(d, today, fresh);
  if (rel) return rel.toLowerCase();
  const n = daysUntil(today, d);
  const near = n >= 2 && n <= WEEKDAY_DAYS;
  return !fresh || near ? spokenWeekday(d) + ", " + spokenPlain(d, today) : spokenPlain(d, today);
}

/** "expected between December 16 and 19", "expected tomorrow", "expected around December 22", "expected by December 19". */
function spokenDate(item: UpcomingItemLike, today: string, fresh: boolean): string {
  const { expectedOn: expected, earliest, latest } = item;
  let words: string | null = null;
  switch (dateKind(item.dateKind)) {
    case "single":
      words = expected ? spokenDay(expected, today, fresh) : null;
      break;
    case "range":
      if (earliest && latest) {
        const E = ymd(earliest);
        const L = ymd(latest);
        if (fresh && daysUntil(today, earliest) === 1) words = "between tomorrow and " + spokenPlain(latest, today);
        else if (E.month === L.month && E.year === L.year) words = `between ${MONTHS[E.month - 1]} ${E.day} and ${L.day}` + (needsYear(latest, today) ? `, ${L.year}` : "");
        else words = `between ${spokenPlain(earliest, today)} and ${spokenPlain(latest, today)}`;
      } else words = expected ? spokenDay(expected, today, fresh) : null;
      break;
    case "around":
      words = expected ? "around " + (relative(expected, today, fresh)?.toLowerCase() ?? spokenPlain(expected, today)) : null;
      break;
    case "by": {
      const d = latest ?? expected;
      if (d) {
        const rel = relative(d, today, fresh);
        words = rel === "Today" ? "today" : rel === "Tomorrow" ? "by tomorrow" : "by " + spokenPlain(d, today);
      }
      break;
    }
    case "unknown":
      words = null;
  }
  return words !== null ? `expected ${words}` : "date unknown";
}
