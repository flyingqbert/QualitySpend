import { formatMoney, formatMoneyShort, moneyPlain, parseMoney } from "./money";
import { ACCOUNTS_LIMIT_INVALID } from "./accounts";

/**
 * Port of `:shared`'s `BalanceAlertDisplay`, `BalanceAlertLevels` and `BalanceAlertInput`
 * (design/balance-alerts/custom-amounts.md §2.2, §3, §6): the account settings sheet's Near-limit / Low balance switch
 * and amount (or the no-limit helper line), the switch's pre-fill, the amount field's parse, the save words, and (port of
 * `AccountSettingsFields`) what Enter, blur or the panel closing does with the amount and credit limit fields. The web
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

/** `BalanceAlertDisplay.savedCents`: the alert's saved amount (null = off). */
export const balanceAlertSavedCents = (a: BalanceAlertAccountLike, kind: BalanceAlertKind) =>
  kind === "nearLimit" ? a.creditAlertLeftCents : a.lowBalanceCents;

/** "Alert amount not saved. {error}": bad amount text when the panel closed (Accounts' toast). */
export const balanceAlertAmountNotSaved = (error: string) => `${W.amountNotSaved} ${error}`;
/** "Credit limit not saved. {error}": bad limit text when the panel closed. */
export const balanceAlertLimitNotSaved = (error: string) => `${W.limitNotSaved} ${error}`;

/**
 * `FieldCommit`: what Enter, blur or the panel closing does with a typed field (custom-amounts.md §3.3). `unchanged`:
 * nothing to send; `save`: send [cents] (the credit limit's null removes it); `invalid`: [error] under the field, nothing
 * sent (closing drops the text and Accounts says [closedMessage]).
 */
export type FieldCommit = { type: "unchanged" } | { type: "save"; cents: number | null } | { type: "invalid"; error: string; closedMessage: string };

const UNCHANGED: FieldCommit = { type: "unchanged" };

/**
 * `AccountSettingsFields.alert`: the alert amount [text] for [a] (null = the field shows the saved amount). An alert
 * that's off (or a card without a limit) has no field, so nothing is sent: a typed amount never turns an alert on.
 */
export function alertFieldCommit(a: BalanceAlertAccountLike, text: string | null): FieldCommit {
  if (text === null) return UNCHANGED;
  const item = balanceAlertSheetItem(a);
  if (item?.type !== "control") return UNCHANGED;
  const saved = balanceAlertSavedCents(a, item.kind);
  if (saved === null) return UNCHANGED;
  const r = parseBalanceAlert(a, item.kind, text);
  if ("error" in r) return { type: "invalid", error: r.error, closedMessage: balanceAlertAmountNotSaved(r.error) };
  return r.cents === saved ? UNCHANGED : { type: "save", cents: r.cents };
}

/** `parseCreditLimitCents`: a typed-in credit limit in cents, more than $0, else null. */
export function parseCreditLimitCents(text: string): number | null {
  const cents = parseMoney(text.trim());
  return cents !== null && cents > 0 ? cents : null;
}

/** `AccountSettingsFields.limit`: the credit limit field's [text] for [a]: cleared removes a saved limit; else more than $0. */
export function limitFieldCommit(a: BalanceAlertAccountLike, text: string): FieldCommit {
  const saved = a.manualCreditLimitCents;
  if (text.trim() === "") return saved === null ? UNCHANGED : { type: "save", cents: null };
  const cents = parseCreditLimitCents(text);
  if (cents === null) return { type: "invalid", error: ACCOUNTS_LIMIT_INVALID, closedMessage: balanceAlertLimitNotSaved(ACCOUNTS_LIMIT_INVALID) };
  return cents === saved ? UNCHANGED : { type: "save", cents };
}

/** `accountWithManualLimit`: [a] with a typed-in limit of [cents], so an amount closing with it is checked against it. */
export const withManualLimit = <A extends BalanceAlertAccountLike>(a: A, cents: number | null): A => ({ ...a, manualCreditLimitCents: cents });

/** One save the panel closing makes (the queue's `limit` / `alertAmount` saves). */
export type ClosingSave = { type: "limit"; cents: number | null } | { type: "alertAmount"; kind: BalanceAlertKind; cents: number };

/**
 * The panel closing with typed text (shared `saveClosingFields`, custom-amounts.md §3.3): [limitText] / [alertText] are
 * the typed fields (null: untouched); [item] the open panel's alert item (null: none, or a member's read-only panel).
 * The limit's save comes first and the amount is checked against it (`accountWithManualLimit`); bad text is dropped and
 * its `closedMessage` returned in [notSaved]. Queue [saves] in this order. Golden: `closeCommits`.
 */
export function closingSaves(
  a: BalanceAlertAccountLike,
  limitText: string | null,
  alertText: string | null,
  item: BalanceAlertSheetItem | null,
): { saves: ClosingSave[]; notSaved: string[] } {
  // `Account.canSetCreditLimit` (display/accounts' canSetCreditLimit): cards, and credit lines the bank gives a limit.
  const takesLimit = a.type === "credit" || (a.type === "loan" && a.creditLimitCents !== null);
  const limit = limitText !== null && takesLimit ? limitFieldCommit(a, limitText) : null;
  const checked = limit?.type === "save" ? withManualLimit(a, limit.cents) : a;
  const alert = item?.type === "control" && alertText !== null ? alertFieldCommit(checked, alertText) : null;
  const checkedItem = balanceAlertSheetItem(checked);
  const saves: ClosingSave[] = [];
  if (limit?.type === "save") saves.push({ type: "limit", cents: limit.cents });
  if (alert?.type === "save" && alert.cents !== null && checkedItem?.type === "control") saves.push({ type: "alertAmount", kind: checkedItem.kind, cents: alert.cents });
  const notSaved = [limit, alert].flatMap((c) => (c?.type === "invalid" ? [c.closedMessage] : []));
  return { saves, notSaved };
}
