import { ago, daysLeftText } from "./dates";
import { formatMoney, formatMoneyShort, formatMoneyWhole } from "./money";
import { accountDisplayName } from "./transactions";
import { HIDDEN_AMOUNTS, type AmountVisibility } from "./hiddenAmounts";

/**
 * Ports of the `:shared` words Overview shows (display/BudgetDisplay.kt, GoalDisplay.kt, RetirementDisplay.kt,
 * Formatters.kt). Every number comes from the server (PLAN §1: `percent`, `status`, `leftCents`, `daysLeft`, goal
 * `derived`, the retirement `projection`); these only word them. Tested against test/golden/overview.json.
 */

/** The wire `BudgetMonthDto` fields the Spent card reads. */
export interface BudgetMonthLike {
  totalBudgetCents: number;
  totalSpentCents: number;
  uncategorizedCents: number;
  spentInBudgetedCents: number | null;
  leftCents: number | null;
  percent: number | null;
  daysLeft: number | null;
}

/** `BudgetMonthSummary`: the month header on Overview (and Budgets). */
export interface BudgetSummaryDisplay {
  /** "$2,219.36": everything spent this month. */
  totalSpentText: string;
  /** "total, incl. $34.99 uncategorized", or "total". */
  totalCaption: string;
  /** "2 days left", "Last day"; null for another month. */
  daysLeftText: string | null;
  /** False with no category budgeted (or an older server without the month's figures): the card is the total only. */
  hasBudgets: boolean;
  /** "$2,184.37" spent in budgeted categories. */
  spentText: string;
  /** "of $2,800 · 78%". */
  ofText: string;
  /** "$615.63 left" or "Over by $12.00". */
  leftText: string;
  over: boolean;
  /** Uncapped, e.g. 109. */
  percent: number;
}

/** "Over by $39.40" / "$157.82 left" for what's left (negative = over). */
const leftWords = (leftCents: number): string => (leftCents < 0 ? `Over by ${formatMoney(-leftCents)}` : `${formatMoney(leftCents)} left`);

/** `BudgetMonth.summary`, from the server's `spentInBudgetedCents`, `leftCents`, `percent` and `daysLeft`. */
export function budgetSummary(b: BudgetMonthLike): BudgetSummaryDisplay {
  const spent = b.spentInBudgetedCents ?? 0;
  const left = b.leftCents ?? 0;
  const percent = b.percent ?? 0;
  return {
    totalSpentText: formatMoney(b.totalSpentCents),
    totalCaption: b.uncategorizedCents === 0 ? "total" : `total, incl. ${formatMoney(b.uncategorizedCents)} uncategorized`,
    daysLeftText: b.daysLeft === null ? null : daysLeftText(b.daysLeft),
    hasBudgets: b.totalBudgetCents > 0 && b.spentInBudgetedCents !== null && b.leftCents !== null && b.percent !== null,
    spentText: formatMoney(spent),
    ofText: `of ${formatMoneyShort(b.totalBudgetCents)} · ${percent}%`,
    leftText: leftWords(left),
    over: left < 0,
    percent,
  };
}

/** A bar's fill (0–100) for the server's uncapped percent: a formatter for width, never a new number. */
export const barFill = (percent: number | null): number => Math.min(100, Math.max(0, percent ?? 0));

/** The wire `BudgetLineDto` fields a budget row reads. */
export interface BudgetLineLike {
  categoryId: string;
  categoryName: string;
  budgetCents: number | null;
  spentCents: number;
  remainingCents: number | null;
  status: string | null;
  percent: number | null;
}

/** `BudgetLineDisplay`: one budget row. */
export interface BudgetLineDisplay {
  name: string;
  /** "$389.40". */
  spentText: string;
  /** "of $350"; null without a budget (the row is the amount only). */
  ofText: string | null;
  /** "$157.82 left", "Over by $39.40", "No budget". */
  statusText: string;
  over: boolean;
  /** Uncapped; null without a budget. */
  percent: number | null;
  /** "Dining out, $389.40 of $350, over by $39.40, 111% of budget". */
  accessibilityText: string;
}

/** `BudgetLine.display()`, from the server's `status` and `percent`. */
export function budgetLineDisplay(l: BudgetLineLike): BudgetLineDisplay {
  const spent = formatMoney(l.spentCents);
  if (l.budgetCents === null || l.remainingCents === null || l.status === null || l.status === "no_budget") {
    return { name: l.categoryName, spentText: spent, ofText: null, statusText: "No budget", over: false, percent: null, accessibilityText: `${l.categoryName}, ${spent} spent, no budget` };
  }
  const over = l.status === "over";
  const of = formatMoneyShort(l.budgetCents);
  const left = l.remainingCents;
  const pct = l.percent ?? 0;
  const status = over ? `Over by ${formatMoney(Math.abs(left))}` : `${formatMoney(left)} left`;
  return {
    name: l.categoryName,
    spentText: spent,
    ofText: `of ${of}`,
    statusText: status,
    over,
    percent: pct,
    accessibilityText: `${l.categoryName}, ${spent} of ${of}, ${over ? `over by ${formatMoney(Math.abs(left))}` : `${formatMoney(left)} left`}, ${pct}% of budget`,
  };
}

/** `BudgetMonth.topCategories`: the categories with spending this month, most first (budgeted or not). */
export function topCategories<T extends { spentCents: number }>(lines: readonly T[], n = 4): T[] {
  return lines
    .filter((l) => l.spentCents > 0)
    .map((l, i) => [l, i] as const)
    .sort(([a, i], [b, j]) => b.spentCents - a.spentCents || i - j)
    .slice(0, n)
    .map(([l]) => l);
}

/** "$4,700 saved of $8,000" (`GoalsSummary.totalText`); null without goals. */
export function savingTotalText(s: { count: number; totalSavedCents: number; totalGoalCents: number }): string | null {
  return s.count === 0 ? null : `${formatMoneyShort(s.totalSavedCents)} saved of ${formatMoneyShort(s.totalGoalCents)}`;
}

/** The wire `SavingsGoalDto` fields a goal row reads. */
export interface GoalLike {
  name: string;
  goalCents: number;
  savedCents: number;
  status: string;
  paused: boolean;
  derived: { percent: number; statusText: string } | null;
}

/** A goal as a progress row (`SavingsGoal.display` + Android's `rowModel`), from the server's `derived`. */
export interface GoalRowDisplay {
  name: string;
  /** "$1,700". */
  savedText: string;
  /** "of $5,000". */
  ofText: string;
  /** "$200 on the 1st", "Goal reached", "Paused". */
  statusText: string;
  /** 0–100. */
  percent: number;
  /** Reached: the status shows with a check, in accent. */
  reached: boolean;
  /** "Pause saving" is on: a pause icon, the bar muted. */
  savingPaused: boolean;
  /** "Couch, $1,700 of $5,000 saved, 34%, $200 on the 1st". */
  accessibilityText: string;
  /** "Couch goal". */
  barLabel: string;
  /** "34% saved". */
  barState: string;
}

const lowerFirst = (s: string) => (s ? s[0]!.toLowerCase() + s.slice(1) : s);

export function goalRowDisplay(g: GoalLike): GoalRowDisplay {
  const saved = formatMoneyShort(g.savedCents);
  const goal = formatMoneyShort(g.goalCents);
  const pct = g.derived?.percent ?? 0;
  const status = g.derived?.statusText ?? "";
  return {
    name: g.name,
    savedText: saved,
    ofText: `of ${goal}`,
    statusText: status,
    percent: pct,
    reached: g.status === "reached",
    savingPaused: g.status === "active" && g.paused,
    accessibilityText: `${g.name}, ${saved} of ${goal} saved, ${pct}%, ${lowerFirst(status)}`,
    barLabel: `${g.name} goal`,
    barState: `${pct}% saved`,
  };
}

/** `RetirementDisplay.dollars`: whole dollars, rounded ("$12,751"); under 50¢ either way reads "$0". */
export const retirementDollars = formatMoneyWhole;

/** The wire `RetirementProjectionDto` fields the Overview card reads. */
export interface RetirementProjectionLike {
  balanceTodayCents: number;
  spendDownMonthly: { afterTaxCents: number };
  fullFromMonth: string | null;
}

/** `RetirementOverview`: the card above the account card. */
export interface RetirementOverviewDisplay {
  title: string;
  /** "$1,424,373.39". */
  balance: string;
  /** Bold "$12,826/mo", then [rest]. */
  monthly: string;
  /** "after tax starting in 2041". */
  rest: string;
  /** The card's one accessible sentence. */
  description: string;
}

/**
 * `RetirementDisplay.overview`, from the server's projection; null before anyone is added (the set-up card). Hidden
 * (Hide balances): "$••••" and "$••••/mo", spoken "hidden"; the real amounts are never worded.
 */
export function retirementOverview(projection: RetirementProjectionLike | null, visibility: AmountVisibility): RetirementOverviewDisplay | null {
  if (!projection) return null;
  if (visibility === "hidden") {
    const year = projection.fullFromMonth?.slice(0, 4) ?? null;
    const starting = year ? ` starting in ${year}` : "";
    return {
      title: "Retirement savings today",
      balance: HIDDEN_AMOUNTS.TEXT,
      monthly: HIDDEN_AMOUNTS.PER_MONTH,
      rest: `after tax${starting}`,
      description: `Retirement savings today ${HIDDEN_AMOUNTS.SPOKEN}, income ${HIDDEN_AMOUNTS.SPOKEN} a month after tax${year ? `, starting in ${year}` : ""}. Open Retirement`,
    };
  }
  const balance = formatMoney(projection.balanceTodayCents);
  const monthly = retirementDollars(projection.spendDownMonthly.afterTaxCents);
  const year = projection.fullFromMonth?.slice(0, 4) ?? null;
  const starting = year ? ` starting in ${year}` : "";
  return {
    title: "Retirement savings today",
    balance,
    monthly: `${monthly}/mo`,
    rest: `after tax${starting}`,
    description: `Retirement savings today ${balance}. ${monthly} a month after tax${starting}. Open Retirement`,
  };
}

/** The wire `ConnectionDto` fields these read. */
export interface ConnectionLike {
  institutionName: string | null;
  status: string;
  lastSyncedAt: string | null;
  /** When Plaid last pulled the bank's transactions; null (or absent) until a sync has read it. */
  bankCheckedAt?: string | null;
  historyPending: boolean;
  accounts: readonly { name: string; mask?: string | null }[];
}

/** `connectionTitle`: one account goes by its own name, several by the bank's; "Bank account" as a last resort. */
export function connectionTitle(c: Pick<ConnectionLike, "institutionName" | "accounts">): string {
  if (c.accounts.length === 1) return accountDisplayName(c.accounts[0]!);
  const first = c.accounts[0];
  return c.institutionName ?? (first ? accountDisplayName(first) : "Bank account");
}

/** `connectionSyncDetail`: "updated 2 min ago" (Plaid's last check of the bank), else "synced 2 min ago", "syncing history…", "syncing paused"; null before the first sync. */
export function connectionSyncDetail(c: ConnectionLike, now: string | Date): string | null {
  if (c.status === "needs_reauth") return "syncing paused";
  if (c.historyPending) return "syncing history…";
  if (c.bankCheckedAt != null) return `updated ${ago(c.bankCheckedAt, now)}`;
  if (c.lastSyncedAt !== null) return `synced ${ago(c.lastSyncedAt, now)}`;
  return null;
}

/**
 * Port of `:shared` `OverviewDisplay`: Overview's sentences with a count, a name or a state. (Android words these from
 * its own pluralized resources, `strings_overview.xml`; a wording change edits both.)
 */
export const OVERVIEW_RECENT = "Recent transactions";
export const OVERVIEW_SYNC_UP_TO_DATE = "Up to date. No new transactions.";
/** Sync now found nothing, but the bank was asked to check (Plaid's transactions refresh). Shared wording, as is. */
export const OVERVIEW_SYNC_CHECKING_BANK = "Nothing new yet. Asked the bank to check again; sync again in a few minutes.";

/** "6 transactions need review", "1 transaction needs review". */
export const overviewReviewTitle = (count: number): string => (count === 1 ? "1 transaction needs review" : `${count} transactions need review`);
/** The review link's accessible name: "1 transaction needs review. Show it in Transactions". */
export const overviewReviewLinkA11y = (count: number): string => `${overviewReviewTitle(count)}. Show ${count === 1 ? "it" : "them"} in Transactions`;

/** Port of `SpentCardLink`: the Spent card's one link and where it goes. */
export interface SpentCardLink {
  label: string;
  accessibilityLabel: string;
  /** True: Transactions › Needs review for the month on screen. False: the recent transactions. */
  opensReview: boolean;
  reviewCount: number;
}

/**
 * Port of `OverviewDisplay.spentCardLink`. With purchases needing review in the month on screen (Overview's
 * `needsReviewCount`, Count-in-Overview accounts only): "3 transactions need review", opening Transactions › Needs
 * review for that month. Otherwise "Recent transactions", current month only. Null: no link.
 */
export function overviewSpentCardLink(needsReviewCount: number, isCurrentMonth: boolean): SpentCardLink | null {
  if (needsReviewCount > 0) {
    return { label: overviewReviewTitle(needsReviewCount), accessibilityLabel: overviewReviewLinkA11y(needsReviewCount), opensReview: true, reviewCount: needsReviewCount };
  }
  if (isCurrentMonth) return { label: OVERVIEW_RECENT, accessibilityLabel: OVERVIEW_RECENT, opensReview: false, reviewCount: 0 };
  return null;
}
/** "Checking ••0000 needs re-auth". */
export const overviewReauthTitle = (name: string): string => `${name} needs re-auth`;
/** "Fix connection for Checking ••0000". */
export const overviewFixA11y = (name: string): string => `Fix connection for ${name}`;
/** "Manage BCU Visa Signature ••4417 connection". */
export const overviewManageConnection = (name: string): string => `Manage ${name} connection`;
/** "Spent in November". */
export const overviewSpentIn = (monthName: string): string => `Spent in ${monthName}`;
/** "November budget". */
export const overviewBudgetBarLabel = (monthName: string): string => `${monthName} budget`;
/** "78% of budget used, $615.63 left". */
export const overviewBudgetBarState = (percent: number, leftText: string): string => `${percent}% of budget used, ${leftText}`;
/**
 * Sync now's result: "Up to date. No new transactions.", "1 new transaction.", "3 new transactions."; nothing new
 * while the bank is being checked ([refreshing]) → `OVERVIEW_SYNC_CHECKING_BANK`.
 */
export const overviewSyncResult = (added: number, refreshing = false): string =>
  added === 0 ? (refreshing ? OVERVIEW_SYNC_CHECKING_BANK : OVERVIEW_SYNC_UP_TO_DATE) : added === 1 ? "1 new transaction." : `${added} new transactions.`;

/** "BCU", "BCU and Checking", "BCU, Checking and Savings". */
const nameList = (names: readonly string[]): string =>
  names.length <= 1 ? (names[0] ?? "") : `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;

/**
 * Port of `OverviewDisplay.syncOutcome`: Sync now's toast across every bank. Every bank synced: `overviewSyncResult`;
 * some failed: "Synced 3 new from BCU, but Checking failed: …" / "Nothing new from BCU, but …"; all failed: the first
 * failure's readMessage; nothing synced and every bank needs re-auth: "BCU needs reconnecting" / "2 banks need reconnecting".
 */
export function overviewSyncOutcomeText(
  added: number,
  syncedNames: readonly string[],
  failedNames: readonly string[],
  firstReadMessage: string | null,
  reauthNames: readonly string[],
  refreshing = false,
): string {
  if (failedNames.length > 0) {
    const failed = `${nameList(failedNames)} failed: ${firstReadMessage ?? ""}`;
    if (syncedNames.length === 0) return firstReadMessage ?? "";
    const from = nameList(syncedNames);
    return added === 0 ? `Nothing new from ${from}, but ${failed}` : `Synced ${added} new from ${from}, but ${failed}`;
  }
  if (syncedNames.length === 0 && reauthNames.length > 0) {
    return reauthNames.length === 1 ? `${reauthNames[0]} needs reconnecting` : `${reauthNames.length} banks need reconnecting`;
  }
  return overviewSyncResult(added, refreshing);
}

type Named = Pick<ConnectionLike, "institutionName" | "accounts">;

/** Sync now's toast from what `syncConnections` did: names each bank by `connectionTitle`, then `overviewSyncOutcomeText`. */
export function overviewSyncOutcome(o: {
  totals: { added: number; refreshing?: boolean };
  synced: readonly Named[];
  failed: readonly { connection: Named; error: { readMessage: string } }[];
  reauth: readonly Named[];
}): string {
  return overviewSyncOutcomeText(
    o.totals.added,
    o.synced.map(connectionTitle),
    o.failed.map((f) => connectionTitle(f.connection)),
    o.failed[0]?.error.readMessage ?? null,
    o.reauth.map(connectionTitle),
    o.totals.refreshing ?? false,
  );
}

/** The body under "Couldn't load this" (not a repeat of the title); `readMessage` stays the banner/toast wording. */
export function overviewLoadErrorBody(error: { kind: string; readMessage: string }): string {
  if (error.kind === "offline") return "Check your connection and try again.";
  if (error.kind === "server" || error.kind === "plaid") return "Something went wrong on our end.";
  return error.readMessage;
}
