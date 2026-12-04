import { monthShort } from "./dates";
import { formatMoney } from "./money";
import { formatSigned } from "./accounts";

/**
 * Ports of `:shared` BillsDisplay.kt for Budgets › Bills. The totals, Left and the chart's average / high / low are the
 * server's (`BillMonthDto`, `BillHistoryDto`), worded here; what's worked out here is only the chart's bar heights.
 * Tested against test/golden/bills.json.
 */

/** The wire `BillCardDto` fields the card reads. */
export interface BillCardLike {
  name: string;
  amountCents: number | null;
  payee: string | null;
  paid: boolean;
  source: "entry" | "manual" | "label" | "carried" | null;
}

/** `BillCard.subtitle`: "From last month" (carried withholding), "Not posted yet" (typed while paying), else the payee when it isn't just the card's name. */
export function billSubtitle(c: BillCardLike): string | null {
  if (c.source === "carried") return "From last month";
  if (c.source === "manual") return "Not posted yet";
  return c.payee !== null && c.payee.toLowerCase() !== c.name.toLowerCase() ? c.payee : null;
}

/** `BillCard.amountText`: "$169.02", "$0.00", or "—" for a month without an amount. */
export const billAmountText = (c: Pick<BillCardLike, "amountCents">): string => (c.amountCents === null ? "—" : formatMoney(c.amountCents));

/** `BillCard.accessibilityText`: "Phone, AT&T, $162.55, paid". */
export function billAccessibilityText(c: BillCardLike): string {
  return [c.name, billSubtitle(c), c.amountCents === null ? "no amount this month" : formatMoney(c.amountCents), c.paid && c.amountCents !== null ? "paid" : null]
    .filter((p): p is string => p !== null)
    .join(", ");
}

/** The card's amount is muted: $0 or nothing that month (Android's `quiet`). */
export const billQuiet = (c: Pick<BillCardLike, "amountCents">): boolean => c.amountCents === null || c.amountCents === 0;

/** The wire `BillMonthDto` figures the screen words. */
export interface BillMonthLike {
  balanceBeforeCents: number | null;
  billsTotalCents: number | null;
  withholdingTotalCents: number | null;
  leftCents: number | null;
}

export interface BillTotalsDisplay {
  /** "$2,615.60" (null from an older server without the figure). */
  billsTotalText: string | null;
  withholdingTotalText: string | null;
  /** The month's math, only with a balance: "$4,600.00", and Left "$484.40" / "−$457.10". */
  balanceBeforeText: string | null;
  leftText: string | null;
  leftNegative: boolean;
}

/** The server's totals as sent (`BillMonth.billsTotal` / `withholdingTotal` / `left`; Left with a true minus). */
export function billTotals(m: BillMonthLike): BillTotalsDisplay {
  return {
    billsTotalText: m.billsTotalCents === null ? null : formatMoney(m.billsTotalCents),
    withholdingTotalText: m.withholdingTotalCents === null ? null : formatMoney(m.withholdingTotalCents),
    balanceBeforeText: m.balanceBeforeCents === null ? null : formatMoney(m.balanceBeforeCents),
    leftText: m.leftCents === null ? null : formatSigned(m.leftCents),
    leftNegative: m.leftCents !== null && m.leftCents < 0,
  };
}

/** The wire `BillPointDto`. */
export interface BillPointLike {
  month: string;
  amountCents: number | null;
  payee: string | null;
}

/** `BillHistory.stats()`: the server's average / high / low, or "—" for each without a month above $0. */
export function billStats(h: { averageCents: number | null; highCents: number | null; lowCents: number | null }): { average: string; high: string; low: string } {
  if (h.averageCents === null || h.highCents === null || h.lowCents === null) return { average: "—", high: "—", low: "—" };
  return { average: formatMoney(h.averageCents), high: formatMoney(h.highCents), low: formatMoney(h.lowCents) };
}

/** `BillPoint.caption()`: "Aug 2026 · $455.00 · City Power", or "Aug 2026 · no amount". */
export function billPointCaption(p: BillPointLike): string {
  return [monthShort(p.month), p.amountCents === null ? "no amount" : formatMoney(p.amountCents), p.payee].filter((x): x is string => x !== null).join(" · ");
}

/** `payeeChanges()`: the month index where the payee changed (between months that both name one) → "Verizon → AT&T". */
export function billPayeeChanges(points: readonly BillPointLike[]): Map<number, string> {
  const out = new Map<number, string>();
  let last: string | null = null;
  points.forEach((p, i) => {
    if (p.payee === null) return;
    if (last !== null && p.payee.toLowerCase() !== last.toLowerCase()) out.set(i, `${last} → ${p.payee}`);
    last = p.payee;
  });
  return out;
}

/**
 * Each bar's height as a share of the tallest month (0..1; null = no amount that month, drawn as a dashed stub). A
 * month with an amount never draws below 1.5%, so $0 still shows (Android's `coerceIn(0.015f, 1f)`).
 */
export function billBarHeights(points: readonly Pick<BillPointLike, "amountCents">[]): (number | null)[] {
  const max = Math.max(1, ...points.map((p) => p.amountCents ?? 0));
  return points.map((p) => (p.amountCents === null ? null : Math.min(1, Math.max(0.015, p.amountCents / max))));
}

/** The month letter under a bar ("D", "J", …). */
export function billMonthLetter(month: string): string {
  return monthShort(month).charAt(0);
}
