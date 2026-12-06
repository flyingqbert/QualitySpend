/**
 * Port of `:shared` HiddenAmounts.kt (Hide balances, privacy mode): the mask, its spoken word, the per-device pref key
 * and the peek rules, so web behaves like Android and iOS. Constants are checked against test/golden/accounts.json.
 *
 * - The pref lives in localStorage under [HIDDEN_AMOUNTS.PREF_KEY], default off. Before it has been read (`null`,
 *   including SSR and first paint) amounts are **hidden**: map with [amountVisibility], never compute real strings first.
 * - Masked text is "$••••" (no sign, no cents, never sized to the amount) or "$••••/mo"; chart value-axis labels are "".
 *   Spoken text says "hidden" and never contains "•".
 * - Peek: one Eye button per group shows that group for [HIDDEN_AMOUNTS.PEEK_MILLIS]; one group at a time
 *   ([togglePeek]); everything masks again when the tab is hidden and whenever the pref changes.
 */

export type AmountVisibility = "shown" | "hidden";

export const HIDDEN_AMOUNTS = {
  /** The visual mask for one amount. */
  TEXT: "$••••",
  /** The visual mask for a monthly amount ("$12,751/mo"). */
  PER_MONTH: "$••••/mo",
  /** What screen readers say instead of a masked amount. */
  SPOKEN: "hidden",
  /** How long a peek shows real amounts. */
  PEEK_MILLIS: 5_000,
  /** The per-device preference key. */
  PREF_KEY: "hide_balances",
  /** Hide balances is off until turned on. */
  PREF_DEFAULT: false,
} as const;

/** Real only when the pref is known to be off, or it's on and this group is peeking. Null (not read yet) is hidden. */
export function amountVisibility(hideBalances: boolean | null, peeking = false): AmountVisibility {
  if (hideBalances === false) return "shown";
  if (hideBalances === true && peeking) return "shown";
  return "hidden";
}

/** The peeking group after tapping [group]'s Eye: the same group masks it, another replaces it. */
export function togglePeek<G>(peeking: G | null, group: G): G | null {
  return peeking === group ? null : group;
}

/** The amount's text, or the mask (the real text is never computed while hidden). */
export const maskText = (v: AmountVisibility, real: () => string): string => (v === "hidden" ? HIDDEN_AMOUNTS.TEXT : real());

/** The amount's spoken text, or "hidden". */
export const maskSpoken = (v: AmountVisibility, real: () => string): string => (v === "hidden" ? HIDDEN_AMOUNTS.SPOKEN : real());
