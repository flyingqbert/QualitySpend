import { formatMoney, moneyPlain, parseMoney } from "./money";

/**
 * The split editor's live balance (PLAN §10 P3: the split-balance helper, the one place outside the formatters where the
 * web adds money up). Ports `:shared` `splitBalance` / `splitAutoAmount` (display/BudgetDisplay.kt) and the Split
 * screen's line math (Android `SplitViewModel`). The server still checks the sum (`split_mismatch`) when it saves.
 * Tested against test/golden/split.json.
 */

/** `SplitBalance`: what the lines add up to, what's left of the total (below 0 = over), and its words. */
export interface SplitBalance {
  allocatedCents: number;
  remainingCents: number;
  fullyAllocated: boolean;
  /** "Fully allocated", "$0.99 left to assign", "$1.00 over". */
  text: string;
}

export function splitBalance(totalCents: number, lineCents: readonly number[]): SplitBalance {
  const allocatedCents = lineCents.reduce((s, c) => s + c, 0);
  const remainingCents = totalCents - allocatedCents;
  const text =
    remainingCents === 0 ? "Fully allocated" : remainingCents < 0 ? `${formatMoney(-remainingCents)} over` : `${formatMoney(remainingCents)} left to assign`;
  return { allocatedCents, remainingCents, fullyAllocated: remainingCents === 0, text };
}

/** `splitAutoAmount`: what the auto line (or a new line) gets, whatever [otherLineCents] leave of the total, never below 0. */
export function splitAutoAmount(totalCents: number, otherLineCents: readonly number[]): number {
  const rest = splitBalance(totalCents, otherLineCents).remainingCents;
  return rest < 0 ? 0 : rest;
}

/** A line's typed amount in cents for the balance: anything that isn't an amount counts as $0 (Android's `?: Money.ZERO`). */
export const typedLineCents = (amountText: string): number => parseMoney(amountText) ?? 0;

/** The balance over typed lines. */
export function typedSplitBalance(totalCents: number, amountTexts: readonly string[]): SplitBalance {
  return splitBalance(totalCents, amountTexts.map(typedLineCents));
}

/** The auto line's text ("25.99") given the other lines as typed. */
export function autoLineText(totalCents: number, otherAmountTexts: readonly string[]): string {
  return moneyPlain(splitAutoAmount(totalCents, otherAmountTexts.map(typedLineCents)));
}

/** A line's amount as saved: an amount of $0 or more (null otherwise, which Save marks as an error). */
export function lineAmountCents(amountText: string): number | null {
  const cents = parseMoney(amountText);
  return cents === null || cents < 0 ? null : cents;
}

/** The repository's local check before sending (shared `TransactionsRepository.setSplits` → `SplitMismatch`). */
export function splitMismatchText(totalCents: number, lineCents: readonly number[]): string | null {
  const b = splitBalance(totalCents, lineCents);
  return b.fullyAllocated ? null : `Split lines add up to ${formatMoney(b.allocatedCents)} but the transaction is ${formatMoney(totalCents)}`;
}

/** "Household $38.20 / Kids & school $25.99" (the saved toast). */
export function splitSummary(lines: readonly { name: string; amountCents: number }[]): string {
  return lines.map((l) => `${l.name} ${formatMoney(l.amountCents)}`).join(" / ");
}

/** "$64.19 of $64.19": the balance row's right side. */
export function splitOfTotal(allocatedCents: number, totalCents: number): { allocated: string; rest: string } {
  return { allocated: formatMoney(allocatedCents), rest: ` of ${formatMoney(totalCents)}` };
}

/** "Divide $64.19 across categories" (the detail's Split transaction row). */
export function splitCaption(totalCents: number): string {
  return `Divide ${formatMoney(totalCents)} across categories`;
}
