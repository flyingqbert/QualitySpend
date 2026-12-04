import { ago } from "./dates";
import { formatMoney } from "./money";
import { accountDisplayName } from "./transactions";

/**
 * Ports of `:shared`'s Accounts words: `typeLabel`, `balanceDisplay` (AccountDisplay.kt), `setAsideBreakdown`
 * (SetAsideDisplay.kt, from the server's `breakdown`), `connectionSourceText` / `connectionDetail` (Formatters.kt) and
 * `AccountsDisplay`. Free to spend and its breakdown come from the server (gap 6); these only word them. Tested word for
 * word against test/golden/accounts.json.
 */

/** The wire `AccountDto` fields these read. */
export interface AccountLike {
  id: string;
  name: string;
  mask: string | null;
  type: string;
  subtype: string | null;
  balanceCents: number | null;
  availableCents: number | null;
  creditLimitCents: number | null;
  manualCreditLimitCents: number | null;
  inOverview: boolean;
  setAsideCents: number;
  spendableCents: number | null;
  freeToSpendCents: number | null;
  breakdown: readonly { kind: string; label: string; amountCents: number; goalId: string | null }[] | null;
}

const SPECIAL_TYPE_LABELS: Readonly<Record<string, string>> = {
  hsa: "HSA",
  ira: "IRA",
  roth: "Roth IRA",
  "401k": "401(k)",
  "403b": "403(b)",
  cd: "CD",
  "529": "529 plan",
  ebt: "EBT",
  paypal: "PayPal",
};

/** "Credit card", "Checking", "HSA", "Student loan": Plaid's subtype (or type), sentence case. */
export function typeLabel(a: { type: string; subtype: string | null }): string {
  const raw = (a.subtype ?? a.type).toLowerCase();
  const special = SPECIAL_TYPE_LABELS[raw];
  if (special) return special;
  const label = raw.charAt(0).toUpperCase() + raw.slice(1);
  return a.type === "loan" && a.subtype !== null && !raw.includes("loan") && raw !== "mortgage" && raw !== "home equity" ? `${label} loan` : label;
}

/** Cards and credit lines with a limit: the row shows what's left of it. */
const effectiveLimit = (a: AccountLike) => a.manualCreditLimitCents ?? a.creditLimitCents;
const isCreditLine = (a: AccountLike) => a.type === "credit" || (a.type === "loan" && effectiveLimit(a) !== null);
/** Cards and credit lines the bank gives a limit for: the settings panel offers a typed-in limit. */
export const canSetCreditLimit = (a: AccountLike): boolean => a.type === "credit" || (a.type === "loan" && a.creditLimitCents !== null);

/** Money with a true minus sign ("−$120.00"): a computed amount that can go below zero. */
export const formatSigned = (cents: number): string => (cents < 0 ? `−${formatMoney(-cents)}` : formatMoney(cents));

/** "$120.00 more set aside than in the account". */
export const overSetAsideText = (freeCents: number): string => `${formatMoney(Math.abs(freeCents))} more set aside than in the account`;

export interface AccountBalanceDisplay {
  id: string;
  title: string;
  typeLabel: string;
  /** "$412.38"; null when the bank hasn't reported a balance. */
  balanceText: string | null;
  /** "$4,587.62 available of $5,000.00", "Over limit by $12.00", "$434.07 free to spend", … */
  detailText: string | null;
  /** Credit line with a limit: share used, 0..1. */
  creditUsed: number | null;
  overLimit: boolean;
  accessibilityLabel: string;
  notInOverview: boolean;
  /** "Credit card", or "Credit card · Not in Overview". */
  typeLine: string;
  /** "$1,700.00 set aside", or null. */
  setAsideText: string | null;
  /** Free to spend below $0: warning style with icon and words. */
  freeOver: boolean;
}

/** Port of `Account.balanceDisplay()` with the server's set-aside total. */
export function balanceDisplay(a: AccountLike): AccountBalanceDisplay {
  const title = accountDisplayName(a);
  const type = typeLabel(a);
  const balance = a.balanceCents;
  const setAside = a.setAsideCents;
  // The server's Free to spend as sent (gap 6); only words here.
  const free = setAside > 0 ? a.freeToSpendCents : null;
  let over = false;
  let used: number | null = null;
  let detail: string | null;
  if (balance === null) {
    detail = "Balance not reported yet";
  } else if (isCreditLine(a)) {
    const limit = effectiveLimit(a);
    // Some banks (BCU) send "available" as 0 with no limit: that's "not reported", not $0 left.
    const reported = a.availableCents === 0 && a.creditLimitCents === null ? null : a.availableCents;
    const left = a.manualCreditLimitCents !== null ? a.manualCreditLimitCents - balance : (reported ?? (limit !== null ? limit - balance : null));
    if (limit !== null && limit > 0) used = Math.min(1, Math.max(0, balance / limit));
    if (left === null) detail = null;
    else if (left < 0) {
      over = true;
      used = 1;
      detail = `Over limit by ${formatMoney(-left)}`;
    } else if (limit !== null) detail = `${formatMoney(left)} available of ${formatMoney(limit)}`;
    else detail = `${formatMoney(left)} available`;
  } else if (free !== null) {
    detail = `${formatSigned(free)} free to spend`;
  } else if (a.type === "depository") {
    detail = a.availableCents !== null && a.availableCents !== balance ? `${formatMoney(a.availableCents)} available` : null;
  } else {
    detail = null;
  }
  const amount = balance === null ? null : formatMoney(balance);
  const owed = a.type === "credit" || a.type === "loan";
  const spoken = [
    title,
    type.toLowerCase(),
    amount === null ? null : owed ? `${amount} owed` : `balance ${amount}`,
    setAside > 0 ? `${formatMoney(setAside)} set aside` : null,
    free !== null && free < 0 ? overSetAsideText(free) : detail,
    a.inOverview ? null : "not counted in Overview",
  ].filter((s): s is string => s !== null);
  return {
    id: a.id,
    title,
    typeLabel: type,
    balanceText: amount,
    detailText: detail,
    creditUsed: used,
    overLimit: over,
    accessibilityLabel: spoken.join(", "),
    notInOverview: !a.inOverview,
    typeLine: a.inOverview ? type : accountsNotInOverview(type),
    setAsideText: setAside > 0 ? `${formatMoney(setAside)} set aside` : null,
    freeOver: free !== null && free < 0,
  };
}

export type BreakdownLineKind = "balance" | "subtraction" | "adjustment";

export interface SetAsideBreakdown {
  lines: { label: string; amountText: string; kind: BreakdownLineKind }[];
  freeLabel: string;
  /** "$434.07", "−$120.00", or "Not reported yet". */
  freeText: string;
  over: boolean;
  overText: string | null;
  accessibilityText: string;
}

type Amount = { role: string; label: string; cents: number };
const ROLES = ["balance", "available", "pending", "adjustment", "goal", "set_aside"];

/**
 * Port of `Account.setAsideBreakdown` over the server's `breakdown` and `freeToSpendCents`, as sent: Balance − Pending −
 * each goal = Free to spend. Null when the server sent no breakdown (nothing set aside) or a line kind this port
 * doesn't know. Nothing is summed or recomputed here (Android keeps a local fallback for goal edits it hasn't synced).
 */
export function setAsideBreakdown(a: AccountLike): SetAsideBreakdown | null {
  const server = a.breakdown;
  if (!server || server.length === 0 || !server.every((l) => ROLES.includes(l.kind))) return null;
  return formatBreakdown(a, server.map((l) => ({ role: l.kind, label: l.label, cents: l.amountCents })));
}

function formatBreakdown(a: AccountLike, amounts: readonly Amount[]): SetAsideBreakdown {
  const lines = amounts.map((x) => {
    if (x.role === "balance" || x.role === "available") return { label: x.label, amountText: formatMoney(x.cents), kind: "balance" as const };
    if (x.role === "adjustment") return { label: x.label, amountText: `+${formatMoney(x.cents)}`, kind: "adjustment" as const };
    return { label: x.label, amountText: `(${formatMoney(x.cents)})`, kind: "subtraction" as const };
  });
  const spoken = amounts.map((x) => {
    switch (x.role) {
      case "balance":
        return `Balance ${formatMoney(x.cents)}`;
      case "available":
        return `Available ${formatMoney(x.cents)}`;
      case "pending":
        return `pending ${formatMoney(x.cents)}`;
      case "adjustment":
        return `bank adjustment plus ${formatMoney(x.cents)}`;
      default:
        return `${x.label} ${formatMoney(x.cents)} set aside`;
    }
  });
  const free = a.freeToSpendCents;
  const over = free !== null && free < 0;
  spoken.push(`free to spend ${free === null ? "not reported yet" : formatSigned(free)}`);
  if (over) spoken.push(overSetAsideText(free));
  return {
    lines,
    freeLabel: FREE_TO_SPEND,
    freeText: free === null ? "Not reported yet" : formatSigned(free),
    over,
    overText: over ? overSetAsideText(free) : null,
    accessibilityText: spoken.join(", "),
  };
}

export const FREE_TO_SPEND = "Free to spend";

/** The wire `ConnectionDto` fields the card reads. */
export interface ConnectionCardLike {
  institutionName: string | null;
  status: string;
  lastSyncedAt: string | null;
  historyPending: boolean;
  accounts: readonly { name: string; mask?: string | null }[];
}

/** "Baxter Credit Union · via Plaid", "via Plaid · 2 accounts" when the title is already the bank's name. */
export function connectionSourceText(c: ConnectionCardLike): string {
  const titledByBank = c.accounts.length > 1 && c.institutionName !== null;
  const source = titledByBank ? "via Plaid" : `${c.institutionName ?? "Bank"} · via Plaid`;
  return source + (c.accounts.length > 1 ? ` · ${c.accounts.length} accounts` : "");
}

/** The card's detail line: "Last synced 2 min ago · updates arrive automatically", the history note, or the re-auth one. */
export function connectionDetail(c: ConnectionCardLike, now: string | Date): string {
  if (c.status === "needs_reauth") return "Syncing is paused. Fix opens Plaid to sign in again; every device resumes.";
  if (c.historyPending) return "Syncing your history. This can take a few minutes.";
  return c.lastSyncedAt !== null ? `Last synced ${ago(c.lastSyncedAt, now)} · updates arrive automatically` : "Updates arrive automatically";
}

// ---------- AccountsDisplay ----------

export const ACCOUNTS_FIXED = "Connection fixed. Syncing resumes on every device.";
export const ACCOUNTS_SYNC_FIX = "Fix the bank connection to sync again.";
export const ACCOUNTS_LIMIT_INVALID = "Enter a limit like 5,000";
export const ACCOUNTS_LAST_ACCOUNT_LOCKED = "On. Can't turn off: at least one account must stay in QualitySpend";

export const accountsLinked = (institutionName: string | null): string =>
  `Linked ${institutionName ?? "your bank"}. Transactions appear here and on your other devices within a few minutes.`;
export const accountsActiveSummary = (active: number, total: number): string => `${active} of ${total} ${total === 1 ? "account" : "accounts"} active`;
export const accountsManageLabel = (active: number, total: number): string => `Manage Plaid accounts, ${active} of ${total} active`;
export const accountsSyncLabel = (title: string): string => `Sync now: check ${title} for new transactions`;
export const accountsFixLabel = (title: string): string => `Fix connection for ${title}`;
export const accountsShowLabel = (title: string): string => `Show ${title} in QualitySpend`;
export const accountsNotInOverview = (type: string): string => `${type} · Not in Overview`;
export const accountsCreditUsedLabel = (title: string): string => `${title} credit used`;
export const accountsCreditLimitHelp = (bankLimit: string | null): string =>
  bankLimit !== null
    ? `Your bank reports ${bankLimit}. Enter a different limit to use yours instead.`
    : "Your bank doesn't report a limit. Enter it to see how much credit is left.";
