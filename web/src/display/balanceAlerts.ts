import { formatMoney, formatMoneyShort, moneyPlain, parseMoney } from "./money";

/**
 * Port of `:shared`'s `BalanceAlertDisplay`, `BalanceAlertLevels` and `BalanceAlertInput`
 * (design/balance-alerts/custom-amounts.md §2.2, §3, §6): the account settings sheet's Near-limit / Low balance switch
 * and amount (or the no-limit helper line), the switch's pre-fill, the amount field's parse, and the save words. The web
 * has no notification settings (events.md §12), so there's never an "off for you" note. Tested word for word against
 * test/golden/balance-alerts.json.
 */

/** The wire `AccountDto` fields these read. */
export interface BalanceAlertAccountLike {
  name: string;
  mask: string | null;
  type: string;
  subtype: string | null;
  creditLimitCents: number | null;
  manualCreditLimitCents: number | null;
  creditAlertLeftCents: number | null;
  lowBalanceCents: number | null;
}

export type BalanceAlertKind = "nearLimit" | "lowBalance";

/**
 * `BalanceAlertSheetItem`: the switch ([on]; while on, the amount field [fieldLabel] / [fieldText], then the [help]
 * lines; [paused]: the amount isn't less than a lowered limit), or (a card with no limit) one helper line.
 */
export type BalanceAlertSheetItem =
  | {
      kind: BalanceAlertKind;
      type: "control";
      title: string;
      description: string;
      on: boolean;
      fieldLabel: string;
      fieldText: string;
      placeholder: string;
      paused: boolean;
      help: string[];
    }
  | { kind: BalanceAlertKind; type: "helper"; text: string };

/** `BalanceAlertInput.Result`. */
export type BalanceAlertParse = { cents: number } | { error: string };

const MIN_CENTS = 1;
const MAX_CENTS = 100_000_000;
/** E6's pre-fill ($500). */
export const LOW_DEFAULT_CENTS = 50_000;
const LOW_BALANCE_SUBTYPES = new Set(["checking", "savings", "money market", "cash management"]);

export const BALANCE_ALERT_WORDS = {
  nearLimitTitle: "Near-limit alert",
  lowBalanceTitle: "Low balance alert",
  noLimit: "Add a credit limit to get a near-limit alert.",
  nearLimitOffSubtitle: "Get an alert before this card reaches its limit.",
  lowBalanceOffSubtitle: "Get an alert when this account runs low.",
  nearLimitField: "Credit left at or below",
  lowBalanceField: "Balance below",
  nearLimitHelp: "Everyone in the family with Near credit limit on gets it.",
  lowBalanceHelp: "Everyone in the family with Low balance on gets it.",
  visibilityHelp: "Count in Overview doesn't change this; hidden accounts get no alerts.",
  saveFailed: "Couldn't save the alert",
  amountNotSaved: "Alert amount not saved.",
  limitNotSaved: "Credit limit not saved.",
  errorEmpty: "Enter an amount, or turn the alert off.",
  errorNotANumber: "Enter an amount like 500 or 500.50.",
  errorAmount: "Enter an amount from $0.01 to $1,000,000.",
} as const;

/** A switch or amount that didn't save (rolled back): "Couldn't save the alert. {AppError.message}". */
export const balanceAlertSaveFailed = (message: string) => `${BALANCE_ALERT_WORDS.saveFailed}. ${message}`;

const W = BALANCE_ALERT_WORDS;
const effectiveLimit = (a: BalanceAlertAccountLike) => a.manualCreditLimitCents ?? a.creditLimitCents;
const div = (a: number, b: number) => Math.trunc(a / b);

/**
 * `BalanceAlertLevels.defaultLeftCents`: 10% of the limit rounded half up to $10, at least $10, always under the limit
 * (limits of $10 or less: cents, at least 1¢); null when nothing fits.
 */
export function defaultLeftCents(limitCents: number): number | null {
  if (limitCents <= 1) return null;
  const tens = Math.max(div(limitCents + 5_000, 10_000) * 1_000, 1_000);
  const amount = Math.min(tens < limitCents ? tens : Math.max(div(limitCents + 5, 10), 1), MAX_CENTS);
  return amount < limitCents ? amount : null;
}

/** The field's text for an amount: "500", "300.50". */
export const alertAmountText = (cents: number) => moneyPlain(cents).replace(/\.00$/, "");

/** Cards, and credit lines with a limit, get the Near-limit switch (or its no-limit helper). */
export const hasNearLimit = (a: BalanceAlertAccountLike) => a.type === "credit" || (a.type === "loan" && effectiveLimit(a) !== null);
/** Checking, savings, money market and cash management get the Low balance switch. */
export const hasLowBalance = (a: BalanceAlertAccountLike) => a.type === "depository" && a.subtype !== null && LOW_BALANCE_SUBTYPES.has(a.subtype.toLowerCase());

/** What a card's amount must stay under: its effective limit (null for Low balance, or a card without one). */
function limitOf(a: BalanceAlertAccountLike, kind: BalanceAlertKind): number | null {
  if (kind !== "nearLimit") return null;
  const l = effectiveLimit(a);
  return l !== null && l > 0 ? l : null;
}

function defaultOf(a: BalanceAlertAccountLike, kind: BalanceAlertKind): number | null {
  if (kind === "lowBalance") return LOW_DEFAULT_CENTS;
  const l = limitOf(a, kind);
  return l === null ? null : defaultLeftCents(l);
}

/** `BalanceAlertDisplay.prefillCents`: the amount this sheet last held if it still fits, else the default. */
export function balanceAlertPrefill(a: BalanceAlertAccountLike, kind: BalanceAlertKind, remembered: number | null): number | null {
  const limit = limitOf(a, kind);
  if (kind === "nearLimit" && limit === null) return null;
  const fits = remembered !== null && remembered >= MIN_CENTS && remembered <= MAX_CENTS && (limit === null || remembered < limit);
  return fits ? remembered : defaultOf(a, kind);
}

/** `BalanceAlertDisplay.parse`: the amount field's text, checked against a card's limit. */
export function parseBalanceAlert(a: BalanceAlertAccountLike, kind: BalanceAlertKind, text: string): BalanceAlertParse {
  if (text.trim() === "") return { error: W.errorEmpty };
  const cents = parseMoney(text);
  if (cents === null) return { error: W.errorNotANumber };
  if (cents < MIN_CENTS || cents > MAX_CENTS) return { error: W.errorAmount };
  const limit = limitOf(a, kind);
  if (limit !== null && cents >= limit) return { error: `Enter an amount less than the ${formatMoney(limit)} limit.` };
  return { cents };
}

function control(
  kind: BalanceAlertKind,
  title: string,
  description: string,
  cents: number | null,
  fieldLabel: string,
  def: number | null,
  paused: boolean,
  help: string,
): BalanceAlertSheetItem {
  const on = cents !== null;
  return {
    kind,
    type: "control",
    title,
    description,
    on,
    fieldLabel,
    fieldText: cents === null ? "" : alertAmountText(cents),
    placeholder: def === null ? "" : alertAmountText(def),
    paused,
    help: on ? [help, W.visibilityHelp] : [],
  };
}

/** The sheet's balance alert item for [a], or null when it has none (loans without a limit, CDs, 529s…). */
export function balanceAlertSheetItem(a: BalanceAlertAccountLike): BalanceAlertSheetItem | null {
  if (hasNearLimit(a)) {
    const limit = limitOf(a, "nearLimit");
    if (limit === null) return { kind: "nearLimit", type: "helper", text: W.noLimit };
    const c = a.creditAlertLeftCents;
    const paused = c !== null && c >= limit;
    const description =
      c === null
        ? W.nearLimitOffSubtitle
        : paused
          ? `Paused: the amount isn't less than the ${formatMoney(limit)} limit.`
          : `When ${formatMoneyShort(c)} or less of credit is left.`;
    return control("nearLimit", W.nearLimitTitle, description, c, W.nearLimitField, defaultOf(a, "nearLimit"), paused, W.nearLimitHelp);
  }
  if (hasLowBalance(a)) {
    const c = a.lowBalanceCents;
    const description = c !== null ? `When a sync brings it below ${formatMoneyShort(c)}.` : W.lowBalanceOffSubtitle;
    return control("lowBalance", W.lowBalanceTitle, description, c, W.lowBalanceField, LOW_DEFAULT_CENTS, false, W.lowBalanceHelp);
  }
  return null;
}
