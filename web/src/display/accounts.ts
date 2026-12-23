import { ago } from "./dates";
import { formatMoney } from "./money";
import { accountDisplayName } from "./transactions";
import { connectionTitle } from "./overview";
import { HIDDEN_AMOUNTS, maskSpoken, maskText, type AmountVisibility } from "./hiddenAmounts";

/**
 * Ports of `:shared`'s Accounts words: `typeLabel`, `balanceDisplay` (AccountDisplay.kt), `setAsideBreakdown`
 * (SetAsideDisplay.kt, from the server's `breakdown`), `connectionSourceText` / `connectionDetail` (Formatters.kt) and
 * `AccountsDisplay`, including the connected banks summary (`sortConnections`, `banksTitle`, `banksAttention`,
 * `banksSummary`, `BANKS_EXPANDED_KEY`) and `bankLogo`. Free to spend and its breakdown come from the server (gap 6); these only word them. Tested word for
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

/** "$120.00 more set aside than in the account"; hidden: "More set aside than in the account" (the warning stays). */
export const overSetAsideText = (freeCents: number, visibility: AmountVisibility): string =>
  visibility === "hidden" ? "More set aside than in the account" : `${formatMoney(Math.abs(freeCents))} more set aside than in the account`;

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

/**
 * Port of `Account.balanceDisplay()` with the server's set-aside total. [visibility] "hidden" (Hide balances) masks
 * every amount ("$••••", spoken "hidden") but keeps the words, the credit-used bar and the over-limit / below-$0 warnings.
 */
export function balanceDisplay(a: AccountLike, visibility: AmountVisibility): AccountBalanceDisplay {
  const v = visibility;
  const hidden = v === "hidden";
  const title = accountDisplayName(a);
  const type = typeLabel(a);
  const balance = a.balanceCents;
  const setAside = a.setAsideCents;
  // The server's Free to spend as sent (gap 6); only words here.
  const free = setAside > 0 ? a.freeToSpendCents : null;
  let over = false;
  let used: number | null = null;
  let detail: string | null;
  let spokenDetail: string | null = null;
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
      spokenDetail = `over limit by ${maskSpoken(v, () => formatMoney(-left))}`;
      detail = `Over limit by ${maskText(v, () => formatMoney(-left))}`;
    } else if (limit !== null) detail = `${maskText(v, () => formatMoney(left))} available of ${maskText(v, () => formatMoney(limit))}`;
    else detail = `${maskText(v, () => formatMoney(left))} available`;
  } else if (free !== null) {
    detail = `${maskText(v, () => formatSigned(free))} free to spend`;
  } else if (a.type === "depository") {
    const avail = a.availableCents;
    detail = avail !== null && avail !== balance ? `${maskText(v, () => formatMoney(avail))} available` : null;
  } else {
    detail = null;
  }
  const amount = balance === null ? null : maskText(v, () => formatMoney(balance));
  const spokenAmount = balance === null ? null : maskSpoken(v, () => formatMoney(balance));
  const owed = a.type === "credit" || a.type === "loan";
  let spokenTail: string | null;
  if (free !== null && free < 0) spokenTail = hidden ? overSetAsideText(free, v).toLowerCase() : overSetAsideText(free, v);
  // Hidden: "available hidden", "free to spend hidden" (the words first, so it reads as a sentence).
  else if (hidden && detail !== null && balance !== null) spokenTail = spokenDetail ?? (free !== null ? `free to spend ${HIDDEN_AMOUNTS.SPOKEN}` : `available ${HIDDEN_AMOUNTS.SPOKEN}`);
  else spokenTail = detail;
  const spoken = [
    title,
    type.toLowerCase(),
    spokenAmount === null ? null : owed && !hidden ? `${spokenAmount} owed` : `balance ${spokenAmount}`,
    setAside > 0 ? `${maskSpoken(v, () => formatMoney(setAside))} set aside` : null,
    spokenTail,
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
    setAsideText: setAside > 0 ? `${maskText(v, () => formatMoney(setAside))} set aside` : null,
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
export function setAsideBreakdown(a: AccountLike, visibility: AmountVisibility): SetAsideBreakdown | null {
  const server = a.breakdown;
  if (!server || server.length === 0 || !server.every((l) => ROLES.includes(l.kind))) return null;
  return formatBreakdown(a, server.map((l) => ({ role: l.kind, label: l.label, cents: l.amountCents })), visibility);
}

/** Hidden: every line's amount is "$••••" (no parentheses or sign), spoken "hidden"; the over warning keeps its words. */
function formatBreakdown(a: AccountLike, amounts: readonly Amount[], v: AmountVisibility): SetAsideBreakdown {
  const hidden = v === "hidden";
  const lines = amounts.map((x) => {
    if (x.role === "balance" || x.role === "available") return { label: x.label, amountText: maskText(v, () => formatMoney(x.cents)), kind: "balance" as const };
    if (x.role === "adjustment") return { label: x.label, amountText: maskText(v, () => `+${formatMoney(x.cents)}`), kind: "adjustment" as const };
    return { label: x.label, amountText: maskText(v, () => `(${formatMoney(x.cents)})`), kind: "subtraction" as const };
  });
  const spoken = amounts.map((x) => {
    const amount = maskSpoken(v, () => formatMoney(x.cents));
    switch (x.role) {
      case "balance":
        return `Balance ${amount}`;
      case "available":
        return `Available ${amount}`;
      case "pending":
        return `pending ${amount}`;
      case "adjustment":
        return hidden ? `bank adjustment ${amount}` : `bank adjustment plus ${amount}`;
      default:
        return `${x.label} ${amount} set aside`;
    }
  });
  const free = a.freeToSpendCents;
  const over = free !== null && free < 0;
  spoken.push(`free to spend ${free === null ? "not reported yet" : maskSpoken(v, () => formatSigned(free))}`);
  if (over) spoken.push(hidden ? overSetAsideText(free, v).toLowerCase() : overSetAsideText(free, v));
  return {
    lines,
    freeLabel: FREE_TO_SPEND,
    freeText: free === null ? "Not reported yet" : maskText(v, () => formatSigned(free)),
    over,
    overText: over ? overSetAsideText(free, v) : null,
    accessibilityText: spoken.join(", "),
  };
}

export const FREE_TO_SPEND = "Free to spend";

/** The wire `ConnectionDto` fields the card reads. */
export interface ConnectionCardLike {
  institutionName: string | null;
  status: string;
  lastSyncedAt: string | null;
  /** When Plaid last pulled the bank's transactions; null (or absent) until a sync has read it. */
  bankCheckedAt?: string | null;
  historyPending: boolean;
  accounts: readonly { name: string; mask?: string | null }[];
}

/** "Baxter Credit Union · via Plaid", "via Plaid · 2 accounts" when the title is already the bank's name. */
export function connectionSourceText(c: ConnectionCardLike): string {
  const titledByBank = c.accounts.length > 1 && c.institutionName !== null;
  const source = titledByBank ? "via Plaid" : `${c.institutionName ?? "Bank"} · via Plaid`;
  return source + (c.accounts.length > 1 ? ` · ${c.accounts.length} accounts` : "");
}

/**
 * The card's detail line: "Bank checked 13 hours ago · updates arrive automatically" (when Plaid last pulled from the
 * bank), "Last synced 2 min ago · …" until the server has read that, the history note, or the re-auth one.
 */
export function connectionDetail(c: ConnectionCardLike, now: string | Date): string {
  if (c.status === "needs_reauth") return "Syncing is paused. Fix opens Plaid to sign in again; every device resumes.";
  if (c.historyPending) return "Syncing your history. This can take a few minutes.";
  if (c.bankCheckedAt != null) return `Bank checked ${ago(c.bankCheckedAt, now)} · updates arrive automatically`;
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
/** The banks card's button that syncs every Connected bank in one tap. */
export const ACCOUNTS_SYNC_ALL = "Sync all banks";
export const ACCOUNTS_SYNC_ALL_LOADING = "Syncing all banks…";
export const accountsSyncLabel = (title: string): string => `Sync now: check ${title} for new transactions`;
export const accountsFixLabel = (title: string): string => `Fix connection for ${title}`;
export const accountsShowLabel = (title: string): string => `Show ${title} in QualitySpend`;
export const accountsNotInOverview = (type: string): string => `${type} · Not in Overview`;
export const accountsCreditUsedLabel = (title: string): string => `${title} credit used`;
export const accountsCreditLimitHelp = (bankLimit: string | null): string =>
  bankLimit !== null
    ? `Your bank reports ${bankLimit}. Enter a different limit to use yours instead.`
    : "Your bank doesn't report a limit. Enter it to see how much credit is left.";

/** `AccountGroup` (AccountDisplay.kt): "Accounts in QualitySpend" groups in screen order; `key` is stored per device. */
export const ACCOUNT_GROUPS = [
  { key: "cards_loans", title: "Cards and loans" },
  { key: "checking_savings", title: "Checking and savings" },
  { key: "529_plans", title: "529 plans" },
  { key: "retirement", title: "Retirement" },
  { key: "other", title: "Other" },
] as const;
export type AccountGroupKey = (typeof ACCOUNT_GROUPS)[number]["key"];

/** `AccountsDisplay.COLLAPSED_GROUPS_PREF_KEY`: the collapsed groups' keys (none stored = every group open). */
export const ACCOUNTS_COLLAPSED_GROUPS_KEY = "accounts_collapsed_groups";

const BANK_SUBTYPES = new Set(["checking", "savings", "money market", "cd", "cash management"]);

/** `RETIREMENT_ACCOUNT_SUBTYPES` (AccountDisplay.kt): Plaid investment subtypes that are retirement accounts. */
const RETIREMENT_SUBTYPES = new Set([
  "401a", "401k", "403b", "457b", "roth 401k", "thrift savings plan", "profit sharing plan", "ira", "roth", "sep ira",
  "simple ira", "sarsep", "keogh", "pension", "retirement",
]);

/** `Account.group`: cards and loans; plain bank accounts; 529 plans; retirement accounts; everything else (HSA, brokerage). */
export function accountGroup(a: { type: string; subtype: string | null }): AccountGroupKey {
  const sub = a.subtype?.toLowerCase() ?? null;
  if (a.type === "credit" || a.type === "loan") return "cards_loans";
  if (a.type === "depository" && (sub === null || BANK_SUBTYPES.has(sub))) return "checking_savings";
  if (sub === "529") return "529_plans";
  if ((a.type === "investment" || a.type === "brokerage") && sub !== null && RETIREMENT_SUBTYPES.has(sub)) return "retirement";
  return "other";
}

/**
 * `AccountsDisplay.versionText`: Accounts' last line. [appVersion] is the build's "0.1.0+02754a6" (version + commit):
 * "Version 0.1.0 (02754a6)"; with no commit, "Version 0.1.0".
 */
export function accountsVersionText(appVersion: string): string {
  const [name, build] = appVersion.split("+");
  return build ? `Version ${name} (${build})` : `Version ${name}`;
}

/** `AccountsDisplay.groupCount`: "1 account", "2 accounts". */
export const accountsGroupCount = (n: number): string => `${n} ${n === 1 ? "account" : "accounts"}`;

export interface AccountGroupSection<T> {
  key: AccountGroupKey;
  title: string;
  countText: string;
  items: T[];
}

/** `accountGroups`: grouped in screen order, empty groups left out, rows in incoming order; null when all in one group. */
export function accountGroups<T>(items: readonly T[], account: (t: T) => { type: string; subtype: string | null }): AccountGroupSection<T>[] | null {
  const by = new Map<AccountGroupKey, T[]>();
  for (const t of items) {
    const k = accountGroup(account(t));
    by.set(k, [...(by.get(k) ?? []), t]);
  }
  if (by.size <= 1) return null;
  return ACCOUNT_GROUPS.flatMap((g) => {
    const list = by.get(g.key);
    return list ? [{ key: g.key, title: g.title, countText: accountsGroupCount(list.length), items: list }] : [];
  });
}

// ---------- Connected banks summary (design/connected-banks/plan.md) ----------

/** `AccountsDisplay.sortConnections`: the banks needing re-auth first, then the server's order (a stable sort). */
export function sortConnections<T extends { status: string }>(list: readonly T[]): T[] {
  return [...list].sort((a, b) => Number(b.status === "needs_reauth") - Number(a.status === "needs_reauth"));
}

/** The summary header's title: "2 banks connected", "3 banks connected". */
export const banksTitle = (n: number): string => `${n} ${n === 1 ? "bank" : "banks"} connected`;

/** The summary's status when [k] of [n] banks need re-auth: "1 of 3 needs attention", "2 of 3 need attention". */
export const banksAttention = (k: number, n: number): string => `${k} of ${n} ${k === 1 ? "needs" : "need"} attention`;

/** The summary's status when no bank needs re-auth. */
export const BANKS_CONNECTED = "Connected";

/** `BanksExpandedStore.PREF_KEY`: a JSON array of the `BanksScreen` ids whose summary is open (none stored = collapsed). */
export const BANKS_EXPANDED_KEY = "banks_expanded";
/** `BanksScreen` ids. */
export const BANKS_SCREENS = ["overview", "accounts"] as const;
export type BanksScreen = (typeof BANKS_SCREENS)[number];

export type BanksTone = "connected" | "attention";

/** A re-auth bank shown under the collapsed summary, with its Fix's accessible name and its logo. */
export interface PinnedBank {
  id: string;
  title: string;
  fixLabel: string;
  logo: BankLogo | null;
}

// ---------- Bank logos (design/bank-logos/plan.md §2.2, §7) ----------

/** Port of `BankLogoModel`: [url] relative to the API base (versioned), [tile] the opaque plate (`#RRGGBB`), [hairline] = no brand color. */
export interface BankLogo {
  url: string;
  tile: string;
  hairline: boolean;
}

/** The wire `ConnectionDto` logo fields. */
export interface BankLogoLike {
  logoUrl?: string | null;
  brandColor?: string | null;
}

const BRAND_COLOR = /^#[0-9A-Fa-f]{6}$/;

/**
 * Port of `AccountsDisplay.bankLogo`, the one tint rule: null without a logo (the generic bank icon); else the logo on
 * a plate of the brand color at 12% over white, the same in light and dark (each channel `round(255 + 0.12 × (c − 255))`).
 * No (or malformed) brand color: a white plate with a hairline; a near-white plate (every channel ≥ 0xF8) gets one too.
 */
export function bankLogo(c: BankLogoLike): BankLogo | null {
  const url = c.logoUrl ?? null;
  if (url === null) return null;
  const color = c.brandColor ?? null;
  if (color === null || !BRAND_COLOR.test(color)) return { url, tile: "#FFFFFF", hairline: true };
  const rgb = parseInt(color.slice(1), 16);
  // 255 − 0.12·d rounded; 12·d/100 is never exactly x.5, so integer half-up rounding is exact (as in :shared).
  const tint = (shift: number) => 255 - Math.floor((12 * (255 - ((rgb >> shift) & 0xff)) + 50) / 100);
  const channels = [16, 8, 0].map(tint);
  // A near-white plate (every channel ≥ 0xF8) would vanish on a white surface: it gets the hairline too.
  return { url, tile: "#" + channels.map((c) => c.toString(16).toUpperCase().padStart(2, "0")).join(""), hairline: channels.every((c) => c >= 0xf8) };
}

/** Port of `BanksSummary`: everything the connected banks summary says. */
export interface BanksSummary {
  /** "3 banks connected". */
  title: string;
  tone: BanksTone;
  /** "Connected" or "1 of 3 needs attention". */
  status: string;
  /** "updated 3 hours ago", "synced 3 hours ago", "syncing…", "syncing history…", "not synced yet", or null (every bank needs re-auth). */
  detail: string | null;
  /** The header's name: "3 banks connected. Connected, synced 3 hours ago". */
  accessibilityLabel: string;
  /** Banks needing re-auth, in `sortConnections` order. */
  pinned: PinnedBank[];
  /** Owners get Fix; members don't. */
  showFix: boolean;
  /** 0 for an owner; for a member, how many banks the owner-fixes note covers (1 = "it", more = "them"). */
  ownerNoteCount: number;
  /** Show `ACCOUNTS_SYNC_ALL` under the header: at least one bank is Connected. */
  showSyncAll: boolean;
}

/**
 * Port of `AccountsDisplay.banksSummary`: null for 0 or 1 connection. [connections] in any order (sorted here).
 * [syncing]: Accounts passes "any bank syncing", Overview always false. Detail, first match wins: syncing; then among
 * Connected banks only: history pending, never synced, every bank's Plaid check known → the oldest ("updated …"), else the oldest sync; no Connected bank → null.
 */
export function banksSummary(
  connections: readonly (ConnectionCardLike & BankLogoLike & { id: string })[],
  canManageBanks: boolean,
  syncing: boolean,
  now: string | Date,
): BanksSummary | null {
  const list = sortConnections(connections);
  const n = list.length;
  if (n < 2) return null;
  const reauth = list.filter((c) => c.status === "needs_reauth");
  const connected = list.filter((c) => c.status !== "needs_reauth");
  const k = reauth.length;
  const title = banksTitle(n);
  const status = k > 0 ? banksAttention(k, n) : BANKS_CONNECTED;
  let detail: string | null;
  if (syncing) detail = "syncing…";
  else if (connected.length === 0) detail = null;
  else if (connected.some((c) => c.historyPending)) detail = "syncing history…";
  else if (connected.some((c) => c.lastSyncedAt === null)) detail = "not synced yet";
  else if (connected.every((c) => c.bankCheckedAt != null)) {
    const oldest = connected.reduce((a, c) => (new Date(c.bankCheckedAt!).getTime() < new Date(a).getTime() ? c.bankCheckedAt! : a), connected[0]!.bankCheckedAt!);
    detail = `updated ${ago(oldest, now)}`;
  } else {
    const oldest = connected.reduce((a, c) => (new Date(c.lastSyncedAt!).getTime() < new Date(a).getTime() ? c.lastSyncedAt! : a), connected[0]!.lastSyncedAt!);
    detail = `synced ${ago(oldest, now)}`;
  }
  const pinned = reauth.map((c) => {
    const t = connectionTitle(c);
    return { id: c.id, title: t, fixLabel: accountsFixLabel(t), logo: bankLogo(c) };
  });
  return {
    title,
    tone: k > 0 ? "attention" : "connected",
    status,
    detail,
    accessibilityLabel: `${title}. ${status}` + (detail !== null ? `, ${detail}` : ""),
    pinned,
    showFix: canManageBanks,
    ownerNoteCount: canManageBanks ? 0 : pinned.length,
    showSyncAll: connected.length > 0,
  };
}
