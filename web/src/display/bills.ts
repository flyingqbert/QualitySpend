import { monthShort } from "./dates";
import { formatMoney, parseMoney } from "./money";
import { GOAL_MAX_CENTS, plainShort } from "./goals";
import { formatSigned } from "./accounts";

/**
 * Ports of `:shared` BillsDisplay.kt for Budgets › Bills. The totals, Left and the chart's average / high / low are the
 * server's (`BillMonthDto`, `BillHistoryDto`), worded here; what's worked out here is only the chart's bar heights.
 * Tested against test/golden/bills.json.
 */

export type BillKind = "bill" | "withholding";

/** The wire `BillCardDto` fields the card reads. */
export interface BillCardLike {
  name: string;
  kind: BillKind;
  amountCents: number | null;
  payee: string | null;
  paid: boolean;
  source: "entry" | "manual" | "label" | "carried" | null;
  labelId: string | null;
}

/**
 * `BillCard.subtitle`: "From last month" (carried withholding), "Not posted yet" (typed while paying), "No label yet" or
 * "Nothing posted" (a bill without an amount), else the payee when it isn't just the card's name.
 */
export function billSubtitle(c: BillCardLike): string | null {
  if (c.source === "carried") return "From last month";
  if (c.source === "manual") return "Not posted yet";
  if (c.amountCents === null && c.kind === "bill") return c.labelId === null ? "No label yet" : "Nothing posted";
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
  /** The older card the month comes from, when it has another name. */
  cardName: string | null;
}

/** `BillHistory.stats()`: the server's average / high / low, or "—" for each without a month above $0. */
export function billStats(h: { averageCents: number | null; highCents: number | null; lowCents: number | null }): { average: string; high: string; low: string } {
  if (h.averageCents === null || h.highCents === null || h.lowCents === null) return { average: "—", high: "—", low: "—" };
  return { average: formatMoney(h.averageCents), high: formatMoney(h.highCents), low: formatMoney(h.lowCents) };
}

/** `BillPoint.caption()`: "Aug 2026 · $455.00 · City Power", with "Cable card" last for an older card's month, or "Aug 2026 · no amount". */
export function billPointCaption(p: BillPointLike): string {
  return [monthShort(p.month), p.amountCents === null ? "no amount" : formatMoney(p.amountCents), p.payee, p.cardName === null ? null : `${p.cardName} card`]
    .filter((x): x is string => x !== null)
    .join(" · ");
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

/** What the bill sheet's amount field starts with: the card's amount ("835.19", "1700"), blank without one or once posted. */
export function billAmountDraft(c: Pick<BillCardLike, "amountCents" | "source">): string {
  if (c.amountCents === null || c.source === "label") return "";
  return plainShort(c.amountCents);
}

/** The typed amount as cents ($0 allowed: nothing held back this month), or null for "Enter an amount, like 835.19" (Android `saveAmount`). */
export function billAmountCents(text: string): number | null {
  const c = parseMoney(text);
  return c !== null && c >= 0 && c <= GOAL_MAX_CENTS ? c : null;
}

/**
 * The amount field shows (Android `BillSheetState.editable`): withholding, or a bill being paid until its labeled
 * transaction posts, never in a locked past month. Remove amount only for a bill amount typed in this month.
 */
export function billEditing(c: Pick<BillCardLike, "source">, locked: boolean): { editable: boolean; removable: boolean } {
  const editable = !locked && c.source !== "label";
  return { editable, removable: editable && c.source === "manual" };
}

interface BillMonthCards<C extends BillCardLike & { typeId: string }> extends BillMonthLike {
  cards: C[];
}

/**
 * The month as it will be once [typeId]'s amount is [cents] (null: removed), for showing a save before the server
 * answers: the card, its section's total and Left move by the difference. The server's month replaces it.
 */
export function billMonthWithAmount<C extends BillCardLike & { typeId: string }, M extends BillMonthCards<C>>(m: M, typeId: string, cents: number | null): M {
  const card = m.cards.find((c) => c.typeId === typeId);
  if (!card) return m;
  const diff = (cents ?? 0) - (card.amountCents ?? 0);
  const bill = card.kind === "bill";
  const source: BillCardLike["source"] = cents === null ? null : bill ? "manual" : "entry";
  return {
    ...m,
    cards: m.cards.map((c) => (c.typeId === typeId ? { ...c, amountCents: cents, source, paid: false } : c)),
    billsTotalCents: bill && m.billsTotalCents !== null ? m.billsTotalCents + diff : m.billsTotalCents,
    withholdingTotalCents: !bill && m.withholdingTotalCents !== null ? m.withholdingTotalCents + diff : m.withholdingTotalCents,
    leftCents: m.leftCents === null ? null : m.leftCents - diff,
  };
}

/** The month with these cards instead (one added, removed or put back), for showing a change before the server answers: the totals and Left follow. */
export function billMonthWithCards<C extends BillCardLike & { typeId: string }, M extends BillMonthCards<C>>(m: M, cards: C[]): M {
  const total = (kind: BillKind) => cards.reduce((sum, c) => (c.kind === kind ? sum + (c.amountCents ?? 0) : sum), 0);
  const totals = { billsTotalCents: total("bill"), withholdingTotalCents: total("withholding") };
  return { ...m, cards, ...totals, leftCents: m.balanceBeforeCents === null ? null : m.balanceBeforeCents - totals.billsTotalCents - totals.withholdingTotalCents };
}

/** What "Balance before" starts with: the month's balance ("5005.75"), blank without one. */
export const billBalanceDraft = (m: Pick<BillMonthLike, "balanceBeforeCents">): string => (m.balanceBeforeCents === null ? "" : plainShort(m.balanceBeforeCents));

/**
 * The typed "Balance before" (Android `saveBalance`): blank clears it (null); a balance can be negative but not $0 or
 * too large ("invalid": "Enter an amount, like 835.19").
 */
export function billBalanceCents(text: string): number | null | "invalid" {
  if (text.trim() === "") return null;
  const c = parseMoney(text);
  return c !== null && c !== 0 && Math.abs(c) <= GOAL_MAX_CENTS ? c : "invalid";
}

/** The month with [cents] as its balance (null: none), for showing a save before the server answers: Left follows (none without a balance). */
export function billMonthWithBalance<M extends BillMonthLike>(m: M, cents: number | null): M {
  return { ...m, balanceBeforeCents: cents, leftCents: cents === null ? null : cents - (m.billsTotalCents ?? 0) - (m.withholdingTotalCents ?? 0) };
}
