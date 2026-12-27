import { formatMoneyShort } from "./money";
import { accountDisplayName } from "./transactions";

/**
 * Port of `:shared`'s `BalanceAlertDisplay` and `BalanceAlertLevels` (design/balance-alerts §3, §5, §6): the account
 * settings sheet's Near-limit / Low balance row (or the no-limit helper line), its level list, and the save-failed
 * words. The web has no notification settings (events.md §12), so the list never carries the "off for you" note.
 * Tested word for word against test/golden/balance-alerts.json.
 */

/** The wire `AccountDto` fields these read. */
export interface BalanceAlertAccountLike {
  name: string;
  mask: string | null;
  type: string;
  subtype: string | null;
  creditLimitCents: number | null;
  manualCreditLimitCents: number | null;
  creditAlertPercent: number | null;
  lowBalanceCents: number | null;
}

export type BalanceAlertKind = "nearLimit" | "lowBalance";

/** `BalanceAlertSheetItem`: a row that swaps the sheet to the level list, or (a card with no limit) one helper line. */
export type BalanceAlertSheetItem =
  | { kind: BalanceAlertKind; type: "row"; title: string; subtitle: string; trailing: string; accessibilityLabel: string; actionLabel: string }
  | { kind: BalanceAlertKind; type: "helper"; text: string };

/** One option of the level list: [value] is a percent (Near-limit) or cents (Low balance); null = Off. */
export interface BalanceAlertOption {
  value: number | null;
  label: string;
  selected: boolean;
}

export interface BalanceAlertList {
  kind: BalanceAlertKind;
  title: string;
  subtitle: string;
  /** The header's back (×) spoken: "Back to BCU Visa Signature ending in 4417 settings". */
  backLabel: string;
  options: BalanceAlertOption[];
  selectedIndex: number;
  help: string[];
}

/** `BalanceAlertLevels`: Off (null) first. */
export const CREDIT_ALERT_CHOICES: readonly (number | null)[] = [null, 50, 75, 80, 90, 95];
export const LOW_BALANCE_CHOICES: readonly (number | null)[] = [null, 5_000, 10_000, 25_000, 50_000, 100_000, 250_000];
const LOW_BALANCE_SUBTYPES = new Set(["checking", "savings", "money market", "cash management"]);

export const BALANCE_ALERT_WORDS = {
  nearLimitTitle: "Near-limit alert",
  lowBalanceTitle: "Low balance alert",
  off: "Off",
  change: "Change",
  noLimit: "Add a credit limit to get a near-limit alert.",
  nearLimitOffSubtitle: "Get an alert before this card reaches its limit.",
  lowBalanceOffSubtitle: "Get an alert when this account runs low.",
  nearLimitHelp: "Everyone in the family with Near credit limit on gets it.",
  lowBalanceHelp: "Everyone in the family with Low balance on gets it.",
  visibilityHelp: "Count in Overview doesn't change this; hidden accounts get no alerts.",
  saveFailed: "Couldn't save the alert",
} as const;

/** A level that didn't save (rolled back): "Couldn't save the alert. {AppError.message}". */
export const balanceAlertSaveFailed = (message: string) => `${BALANCE_ALERT_WORDS.saveFailed}. ${message}`;

const W = BALANCE_ALERT_WORDS;
const effectiveLimit = (a: BalanceAlertAccountLike) => a.manualCreditLimitCents ?? a.creditLimitCents;

/** "90%" / "Off". */
export const alertPercentText = (percent: number | null) => (percent === null ? W.off : `${percent}%`);
/** "Below $500" / "Below $300.50" / "Off". */
export const alertLowText = (cents: number | null) => (cents === null ? W.off : `Below ${formatMoneyShort(cents)}`);

/** Cards, and credit lines with a limit, get the Near-limit row (or its no-limit helper). */
export const hasNearLimit = (a: BalanceAlertAccountLike) => a.type === "credit" || (a.type === "loan" && effectiveLimit(a) !== null);
/** Checking, savings, money market and cash management get the Low balance row. */
export const hasLowBalance = (a: BalanceAlertAccountLike) => a.type === "depository" && a.subtype !== null && LOW_BALANCE_SUBTYPES.has(a.subtype.toLowerCase());

const row = (kind: BalanceAlertKind, title: string, subtitle: string, trailing: string): BalanceAlertSheetItem => ({
  kind,
  type: "row",
  title,
  subtitle,
  trailing,
  accessibilityLabel: `${title}, ${trailing}, ${subtitle}`,
  actionLabel: W.change,
});

/** The sheet's balance alert item for [a], or null when it has none (loans without a limit, CDs, 529s…). */
export function balanceAlertSheetItem(a: BalanceAlertAccountLike): BalanceAlertSheetItem | null {
  if (hasNearLimit(a)) {
    const limit = effectiveLimit(a);
    if (limit === null || limit <= 0) return { kind: "nearLimit", type: "helper", text: W.noLimit };
    const p = a.creditAlertPercent;
    return row("nearLimit", W.nearLimitTitle, p !== null ? `When this card passes ${p}% of its limit.` : W.nearLimitOffSubtitle, alertPercentText(p));
  }
  if (hasLowBalance(a)) {
    const c = a.lowBalanceCents;
    return row("lowBalance", W.lowBalanceTitle, c !== null ? `When a sync brings it below ${formatMoneyShort(c)}.` : W.lowBalanceOffSubtitle, alertLowText(c));
  }
  return null;
}

/** The level list the owner's sheet can open for [a]: its row's kind; null for a member, a helper line or no alert. */
export function balanceAlertListKind(a: BalanceAlertAccountLike | null, editable: boolean): BalanceAlertKind | null {
  if (a === null || !editable) return null;
  const item = balanceAlertSheetItem(a);
  return item?.type === "row" ? item.kind : null;
}

/** A pick of the level already saved: nothing to send (the list still goes back). */
export function balanceAlertIsNoChange(a: BalanceAlertAccountLike, kind: BalanceAlertKind, value: number | null): boolean {
  return (kind === "nearLimit" ? a.creditAlertPercent : a.lowBalanceCents) === value;
}

/** "BCU Visa Signature ending in 4417": the account as spoken (no "••"). */
const spokenName = (a: BalanceAlertAccountLike) => (a.mask ? `${a.name} ending in ${a.mask}` : a.name);

/**
 * The level list for [kind]: Off, then the choices, the current level checked. A level saved elsewhere that isn't a
 * choice (85%, $300.50) shows as an extra checked row in its place by value.
 */
export function balanceAlertList(a: BalanceAlertAccountLike, kind: BalanceAlertKind): BalanceAlertList {
  const near = kind === "nearLimit";
  const current = near ? a.creditAlertPercent : a.lowBalanceCents;
  const base = near ? CREDIT_ALERT_CHOICES : LOW_BALANCE_CHOICES;
  const choices = current !== null && !base.includes(current) ? [...base, current].sort((x, y) => (x ?? -1) - (y ?? -1)) : base;
  const options = choices.map((v) => ({
    value: v,
    label: v === null ? W.off : near ? `${v}% of the limit` : alertLowText(v),
    selected: v === current,
  }));
  return {
    kind,
    title: near ? W.nearLimitTitle : W.lowBalanceTitle,
    subtitle: accountDisplayName(a),
    backLabel: `Back to ${spokenName(a)} settings`,
    options,
    selectedIndex: Math.max(0, options.findIndex((o) => o.selected)),
    help: [near ? W.nearLimitHelp : W.lowBalanceHelp, W.visibilityHelp],
  };
}
