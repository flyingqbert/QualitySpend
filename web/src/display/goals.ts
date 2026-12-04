import { shortDate } from "./dates";
import { formatMoney, formatMoneyShort, moneyPlain, parseMoney } from "./money";
import { goalRowDisplay } from "./overview";
import { accountDisplayName } from "./transactions";

/**
 * Ports of the `:shared` goal words and the goal editor's input rules (display/GoalDisplay.kt, GoalFormDisplay.kt,
 * GoalsRepositoryImpl `createRequest` / `changesFrom`). Every figure (percent, status, progress line, next
 * contribution, projection, what can be done) is the server's `derived`, shown as sent; these only word them, check
 * what's typed and build the request. Tested word for word against test/golden/goals.json (GoalsGolden.kt).
 */

// ---------- GoalMath limits ----------

export const GOAL_LAST_DAY = 31;
export const GOAL_MAX_CENTS = 1_000_000_000;
export const GOAL_NAME_MAX = 40;
export const GOAL_PAYCHECK_EVERY_MAX = 26;
export const GOAL_INCREASE_MONTHS_MAX = 120;
const PERCENT_MAX_BP = 10_000;
/** History lines shown before "Show all (N)" (`GoalHistoryWindow.PREVIEW`). */
export const GOAL_HISTORY_PREVIEW = 5;
/** An optimistic ledger line or payment (`SavingsEntry.PENDING_PREFIX`): not saved yet, can't be removed. */
export const GOAL_PENDING_PREFIX = "pending-";

// ---------- Wire shapes the display reads ----------

export interface GoalDerivedLike {
  percent: number;
  statusText: string;
  progressText: string;
  increaseText: string | null;
  pausedByAccount: boolean;
  canPause: boolean;
  canWithdraw: boolean;
  canPayFrom: boolean;
}

export interface GoalPaycheckLike {
  payer: string;
  payerName: string;
  every: number;
  counted: number;
  lastOn: string | null;
  cadenceDays: number | null;
}

export interface GoalIncreaseLike {
  kind: "percent" | "amount" | "off";
  value: number;
  everyMonths: number;
}

/** The wire `SavingsGoalDto` fields the goal panel and editor read. */
export interface GoalFullLike {
  id: string;
  name: string;
  goalCents: number;
  savedCents: number;
  accountId: string | null;
  contributionCents: number;
  schedule: "day_of_month" | "paycheck";
  scheduleDay: number;
  status: "active" | "reached" | "paid" | "completed";
  paycheck: GoalPaycheckLike | null;
  autoIncrease: GoalIncreaseLike | null;
  autoSave: boolean;
  paused: boolean;
  derived: GoalDerivedLike | null;
}

// ---------- The goal panel ----------

/** The goal sheet's words (Android `GoalDetailState` from shared `SavingsGoal.display`), from the server's `derived`. */
export interface GoalPanelDisplay {
  title: string;
  /** "$1,700" / "of $5,000". */
  savedText: string;
  ofText: string;
  /** The row's status: "$200 on the 1st", "Goal reached", "Paused". */
  statusText: string;
  /** Under the bar: "$3,300 to go · next $200 on Dec 1", "Goal reached", "Completed". */
  progressLine: string;
  percent: number;
  reached: boolean;
  completed: boolean;
  /** Saving is paused until an account is picked. */
  paused: boolean;
  /** "Pause saving" is on. */
  savingPaused: boolean;
  /** "Checking ••0000", or null with no account (or accounts not loaded). */
  accountText: string | null;
  canTakeOut: boolean;
  canPause: boolean;
  canPayFrom: boolean;
  /** What Mark complete frees ("$1,700"), or null when nothing is saved. */
  freesText: string | null;
  /** "Increases 5% every 12 months · next on May 20". */
  increaseText: string | null;
  accessibilityText: string;
  barLabel: string;
  barState: string;
}

/** `SavingsGoal.accountName`: the goal's account as named in the app, or null. */
export function goalAccountName(g: { accountId: string | null }, accounts: readonly { id: string; name: string; mask?: string | null }[] | null): string | null {
  if (g.accountId === null || !accounts) return null;
  const a = accounts.find((x) => x.id === g.accountId);
  return a ? accountDisplayName(a) : null;
}

export function goalPanelDisplay(g: GoalFullLike, accounts: readonly { id: string; name: string; mask?: string | null }[] | null): GoalPanelDisplay {
  const row = goalRowDisplay(g);
  const d = g.derived;
  return {
    title: g.name,
    savedText: row.savedText,
    ofText: row.ofText,
    statusText: row.statusText,
    progressLine: d?.progressText ?? row.statusText,
    percent: row.percent,
    reached: row.reached,
    completed: g.status === "completed",
    paused: d?.pausedByAccount ?? false,
    savingPaused: row.savingPaused,
    accountText: goalAccountName(g, accounts),
    canTakeOut: d?.canWithdraw ?? false,
    canPause: d?.canPause ?? false,
    canPayFrom: d?.canPayFrom ?? false,
    freesText: g.savedCents > 0 ? formatMoneyShort(g.savedCents) : null,
    increaseText: d?.increaseText ?? null,
    accessibilityText: row.accessibilityText,
    barLabel: row.barLabel,
    barState: row.barState,
  };
}

// ---------- History ----------

export interface GoalEntryLike {
  id: string;
  kind: "scheduled" | "one_time" | "withdrawal" | "paid";
  amountCents: number;
  onDate: string;
  note: string | null;
  fromPaycheck: boolean;
}

/** `EntryDisplay`: one history line. */
export interface GoalEntryDisplay {
  /** "Monthly", "Paycheck", "Added", "Taken out", "Paid". */
  title: string;
  /** "+$200.00", "-$50.00". */
  amountText: string;
  /** "Dec 1", or "Dec 1, 2025" in another year. */
  dateText: string;
  note: string | null;
  added: boolean;
  accessibilityText: string;
}

const ENTRY_TITLES = { one_time: "Added", withdrawal: "Taken out", paid: "Paid" } as const;

export function goalEntryDisplay(e: GoalEntryLike, today: string): GoalEntryDisplay {
  const title = e.kind === "scheduled" ? (e.fromPaycheck ? "Paycheck" : "Monthly") : ENTRY_TITLES[e.kind];
  const amountText = (e.amountCents > 0 ? "+" : "") + formatMoney(e.amountCents);
  const date = shortDate(e.onDate) + (e.onDate.slice(0, 4) !== today.slice(0, 4) ? `, ${e.onDate.slice(0, 4)}` : "");
  const note = e.note?.trim() ? e.note.trim() : null;
  return {
    title,
    amountText,
    dateText: date,
    note,
    added: e.amountCents > 0,
    accessibilityText: [title, amountText, date, note].filter((x): x is string => x !== null).join(", "),
  };
}

/** `GoalHistoryWindow.of`: the newest few until "Show all", then everything loaded, older pages as the list ends. */
export function goalHistoryWindow(loaded: number, showingAll: boolean, serverHasMore: boolean) {
  const shown = showingAll ? loaded : Math.min(loaded, GOAL_HISTORY_PREVIEW);
  return {
    shown,
    /** "Show all (N)": the count, or 0 when everything is shown or more are on the server. */
    more: shown < loaded && !serverHasMore ? loaded : 0,
    /** "Show all" without a count: older lines are still on the server. */
    showAll: !showingAll && serverHasMore,
    /** Everything loaded is shown and older pages are left. */
    hasMore: showingAll && serverHasMore,
  };
}

// ---------- The editor: typed text ----------

/** `Money.plainShort`: "1700", "1700.50". */
export function plainShort(cents: number): string {
  const p = moneyPlain(cents);
  return p.endsWith(".00") ? p.slice(0, -3) : p;
}

/** `IncreasePlan.valueText`: a percent's basis points read like money (250 → "2.5"); an amount keeps its cents. */
export function increaseValueText(i: { kind: string; value: number }): string {
  const t = plainShort(i.value);
  return i.kind === "percent" && t.includes(".") ? t.replace(/0+$/, "") : t;
}

/** `positiveAmountText`: "$50" once [text] is a positive amount (the button's "Add $50"), else null. */
export function positiveAmountText(text: string): string | null {
  const c = parseMoney(text);
  return c !== null && c > 0 ? formatMoneyShort(c) : null;
}

/** Kotlin's `String.toIntOrNull()` on trimmed text. */
function intOrNull(text: string): number | null {
  const t = text.trim();
  return /^[+-]?\d+$/.test(t) ? Number(t) : null;
}

export type GoalAmountProblem = "missing" | "tooLarge";

/** `GoalInput`: how each typed field parses. */
export const goalInput = {
  day: (text: string, lastDay: boolean): number | null => {
    if (lastDay) return GOAL_LAST_DAY;
    const d = intOrNull(text);
    return d !== null && d >= 1 && d <= 28 ? d : null;
  },
  paycheckEvery: (text: string): number | null => {
    const n = intOrNull(text);
    return n !== null && n >= 1 && n <= GOAL_PAYCHECK_EVERY_MAX ? n : null;
  },
  increaseValue: (text: string, kind: "percent" | "amount"): number | null => {
    const v = parseMoney(text);
    if (v === null || v <= 0) return null;
    return v <= (kind === "percent" ? PERCENT_MAX_BP : GOAL_MAX_CENTS) ? v : null;
  },
  increaseMonths: (text: string): number | null => {
    const n = intOrNull(text);
    return n !== null && n >= 1 && n <= GOAL_INCREASE_MONTHS_MAX ? n : null;
  },
  amountProblem: (text: string): GoalAmountProblem | null => {
    const m = parseMoney(text);
    if (m === null || m <= 0) return "missing";
    return m > GOAL_MAX_CENTS ? "tooLarge" : null;
  },
  nameProblem: (name: string): "blank" | "tooLong" | null => {
    if (name.trim() === "") return "blank";
    return name.trim().length > GOAL_NAME_MAX ? "tooLong" : null;
  },
};

/** `GoalFormInput`: the New / Edit goal form as typed. */
export interface GoalFormInput {
  name: string;
  goalText: string;
  accountId: string | null;
  autoSave: boolean;
  amountText: string;
  schedule: "day_of_month" | "paycheck";
  dayText: string;
  lastDay: boolean;
  paycheck: GoalPaycheckLike | null;
  everyText: string;
  increaseOn: boolean;
  increaseKind: "percent" | "amount";
  increaseText: string;
  increaseMonthsText: string;
}

export const DEFAULT_INCREASE_MONTHS = "12";

export const EMPTY_GOAL_FORM: GoalFormInput = {
  name: "",
  goalText: "",
  accountId: null,
  autoSave: true,
  amountText: "",
  schedule: "day_of_month",
  dayText: "1",
  lastDay: false,
  paycheck: null,
  everyText: "1",
  increaseOn: false,
  increaseKind: "percent",
  increaseText: "",
  increaseMonthsText: DEFAULT_INCREASE_MONTHS,
};

/** `GoalFormInput.from`: the form for editing [g]. */
export function goalFormFrom(g: GoalFullLike): GoalFormInput {
  const inc = g.autoIncrease && g.autoIncrease.kind !== "off" ? g.autoIncrease : null;
  return {
    name: g.name,
    goalText: plainShort(g.goalCents),
    accountId: g.accountId,
    autoSave: g.autoSave,
    amountText: g.contributionCents > 0 ? plainShort(g.contributionCents) : "",
    schedule: g.paycheck ? "paycheck" : "day_of_month",
    dayText: g.scheduleDay === GOAL_LAST_DAY ? "28" : String(g.scheduleDay),
    lastDay: g.scheduleDay === GOAL_LAST_DAY,
    paycheck: g.paycheck,
    everyText: String(g.paycheck?.every ?? 1),
    increaseOn: inc !== null,
    increaseKind: inc?.kind === "amount" ? "amount" : "percent",
    increaseText: inc ? increaseValueText(inc) : "",
    increaseMonthsText: inc ? String(inc.everyMonths) : DEFAULT_INCREASE_MONTHS,
  };
}

export type GoalFormField = "name" | "goal" | "account" | "amount" | "day" | "paycheck" | "every" | "increase" | "increaseMonths";
export type GoalFormProblem =
  | "nameBlank"
  | "nameTooLong"
  | "goalMissing"
  | "goalTooLarge"
  | "accountMissing"
  | "amountMissing"
  | "amountTooLarge"
  | "dayInvalid"
  | "paycheckMissing"
  | "everyInvalid"
  | "increasePercentInvalid"
  | "increaseAmountInvalid"
  | "increaseMonthsInvalid";

/** `GoalDraft`: what Save sends. */
export interface GoalDraft {
  name: string;
  goalCents: number;
  accountId: string | null;
  contributionCents: number;
  scheduleDay: number;
  paycheck: GoalPaycheckLike | null;
  increase: { kind: "percent" | "amount"; value: number; everyMonths: number } | null;
  autoSave: boolean;
}

/**
 * `GoalFormInput.check`: each field's problem in form order, and the draft when there are none. [accountRequired] is
 * false only when editing a goal whose bank was removed (it can still be renamed).
 */
export function goalFormCheck(f: GoalFormInput, accountRequired = true): { problems: Partial<Record<GoalFormField, GoalFormProblem>>; draft: GoalDraft | null } {
  const onPaychecks = f.autoSave && f.schedule === "paycheck";
  const increasing = f.autoSave && f.increaseOn;
  const typedDay = goalInput.day(f.dayText, f.lastDay);
  const day = onPaychecks || !f.autoSave ? (typedDay ?? 1) : typedDay;
  const every = goalInput.paycheckEvery(f.everyText);
  const increaseValue = goalInput.increaseValue(f.increaseText, f.increaseKind);
  const months = goalInput.increaseMonths(f.increaseMonthsText);
  const problems: Partial<Record<GoalFormField, GoalFormProblem>> = {};
  const name = goalInput.nameProblem(f.name);
  if (name) problems.name = name === "blank" ? "nameBlank" : "nameTooLong";
  const goal = goalInput.amountProblem(f.goalText);
  if (goal) problems.goal = goal === "missing" ? "goalMissing" : "goalTooLarge";
  if (f.accountId === null && accountRequired) problems.account = "accountMissing";
  if (f.autoSave) {
    const amount = goalInput.amountProblem(f.amountText);
    if (amount) problems.amount = amount === "missing" ? "amountMissing" : "amountTooLarge";
  }
  if (day === null) problems.day = "dayInvalid";
  if (onPaychecks && f.paycheck === null) problems.paycheck = "paycheckMissing";
  if (onPaychecks && every === null) problems.every = "everyInvalid";
  if (increasing && increaseValue === null) problems.increase = f.increaseKind === "percent" ? "increasePercentInvalid" : "increaseAmountInvalid";
  if (increasing && months === null) problems.increaseMonths = "increaseMonthsInvalid";
  if (Object.keys(problems).length || day === null) return { problems, draft: null };
  return {
    problems,
    draft: {
      name: f.name.trim(),
      goalCents: parseMoney(f.goalText)!,
      accountId: f.accountId,
      contributionCents: f.autoSave ? parseMoney(f.amountText)! : 0,
      scheduleDay: day,
      paycheck: onPaychecks ? { ...f.paycheck!, every: every! } : null,
      increase: increasing ? { kind: f.increaseKind, value: increaseValue!, everyMonths: months! } : null,
      autoSave: f.autoSave,
    },
  };
}

/** `GoalDraft.createRequest`: what creating it sends (`CreateGoalRequest`); null without an account. */
export function goalCreateBody(d: GoalDraft) {
  if (d.accountId === null) return null;
  return {
    name: d.name.trim(),
    goalCents: d.goalCents,
    accountId: d.accountId,
    contributionCents: d.autoSave ? d.contributionCents : 0,
    schedule: d.paycheck ? ("paycheck" as const) : ("day_of_month" as const),
    scheduleDay: d.scheduleDay,
    paycheckPayer: d.paycheck?.payer ?? null,
    paycheckEvery: d.paycheck?.every ?? 1,
    autoIncrease: d.increase ? { kind: d.increase.kind, value: d.increase.value, everyMonths: d.increase.everyMonths } : null,
    autoSave: d.autoSave,
  };
}

/** `GoalDraft.changesFrom`: only what differs from [before] (`UpdateGoalRequest`, unchanged fields left out). */
export function goalChangesFrom(d: GoalDraft, before: GoalFullLike) {
  const name = d.name.trim();
  const schedule = d.paycheck ? "paycheck" : "day_of_month";
  const beforeInc = before.autoIncrease && before.autoIncrease.kind !== "off" ? before.autoIncrease : null;
  const sameIncrease =
    (d.increase === null && beforeInc === null) ||
    (d.increase !== null && beforeInc !== null && d.increase.kind === beforeInc.kind && d.increase.value === beforeInc.value && d.increase.everyMonths === beforeInc.everyMonths);
  const out: {
    name?: string;
    goalCents?: number;
    accountId?: string;
    contributionCents?: number;
    scheduleDay?: number;
    schedule?: "day_of_month" | "paycheck";
    paycheckPayer?: string;
    paycheckEvery?: number;
    autoIncrease?: { kind: "percent" | "amount" | "off"; value: number; everyMonths: number };
    autoSave?: boolean;
  } = {};
  if (name !== before.name) out.name = name;
  if (d.goalCents !== before.goalCents) out.goalCents = d.goalCents;
  if (d.accountId !== null && d.accountId !== before.accountId) out.accountId = d.accountId;
  if (d.autoSave && d.contributionCents !== before.contributionCents) out.contributionCents = d.contributionCents;
  if (d.scheduleDay !== before.scheduleDay) out.scheduleDay = d.scheduleDay;
  if (schedule !== (before.paycheck ? "paycheck" : "day_of_month")) out.schedule = schedule;
  if (d.paycheck && d.paycheck.payer !== before.paycheck?.payer) out.paycheckPayer = d.paycheck.payer;
  if (d.paycheck && d.paycheck.every !== before.paycheck?.every) out.paycheckEvery = d.paycheck.every;
  if (!sameIncrease) out.autoIncrease = d.increase ? { ...d.increase } : { kind: "off", value: 0, everyMonths: 0 };
  if (d.autoSave !== before.autoSave) out.autoSave = d.autoSave;
  return out;
}

// ---------- Accounts, paychecks ----------

/** `GoalAccountOption`: an account the goal's money can sit in ([unavailable]: its current one, no longer shown). */
export interface GoalAccountOption {
  id: string;
  title: string;
  subtitle: string | null;
  unavailable: boolean;
}

interface ConnLike {
  institutionName: string | null;
  accounts: readonly { id: string; name: string; mask?: string | null; shown: boolean; type: string }[];
}

/** `editorAccountOptions`: shown checking and savings accounts by bank, plus [currentId] (unavailable) if it's hidden. */
export function editorAccountOptions(connections: readonly ConnLike[], currentId: string | null): GoalAccountOption[] {
  const eligible = connections.flatMap((c) =>
    c.accounts.filter((a) => a.shown && a.type === "depository").map((a) => ({ id: a.id, title: accountDisplayName(a), subtitle: c.institutionName, unavailable: false })),
  );
  if (currentId === null || eligible.some((o) => o.id === currentId)) return eligible;
  for (const c of connections) {
    const a = c.accounts.find((x) => x.id === currentId);
    if (a) return [{ id: a.id, title: accountDisplayName(a), subtitle: c.institutionName, unavailable: true }, ...eligible];
  }
  return eligible;
}

/** `cadenceText`: "Every 2 weeks", "Every month", "Every 10 days"; null without a steady cadence. */
export function cadenceText(days: number | null): string | null {
  if (days === null) return null;
  if (days >= 6 && days <= 8) return "Every week";
  if (days >= 13 && days <= 16) return "Every 2 weeks";
  if (days >= 26 && days <= 35) return "Every month";
  if (days >= 84 && days <= 98) return "Every 3 months";
  if (days >= 350 && days <= 380) return "Every year";
  return `Every ${days} days`;
}

export interface PaycheckCandidateLike {
  payer: string;
  name: string;
  cadenceDays: number | null;
  recent: readonly { date: string; amountCents: number }[];
}

const latest = (c: PaycheckCandidateLike) => c.recent.reduce<{ date: string; amountCents: number } | null>((best, d) => (best === null || d.date > best.date ? d : best), null);

/** `PaycheckCandidate.subtitle`: "Every 2 weeks · last $2,150 on Nov 27", "2 deposits · last $40 on Nov 3". */
export function paycheckSubtitle(c: PaycheckCandidateLike): string {
  const last = latest(c);
  const lastText = last ? `last ${formatMoneyShort(last.amountCents)} on ${shortDate(last.date)}` : null;
  const cadence = cadenceText(c.cadenceDays) ?? `${c.recent.length} deposit${c.recent.length === 1 ? "" : "s"}`;
  return [cadence, lastText].filter((x): x is string => x !== null).join(" · ");
}

/** `PaycheckCandidate.schedule(every)`: the payer as the form holds it. */
export function paycheckSchedule(c: PaycheckCandidateLike, every: number): GoalPaycheckLike {
  return { payer: c.payer, payerName: c.name, every, counted: 0, lastOn: latest(c)?.date ?? null, cadenceDays: c.cadenceDays };
}

// ---------- Pay from savings ----------

/** `SavingsGoal.pickerSubtitle`: "$1,700 saved", or "$100 saved · covers $100 of $212.63" when it has less. */
export function payPickerSubtitle(savedCents: number, purchaseCents: number): string {
  const saved = formatMoneyShort(savedCents);
  return savedCents >= purchaseCents ? `${saved} saved` : `${saved} saved · covers ${saved} of ${formatMoneyShort(purchaseCents)}`;
}

/** `MoneyLeftDisplay`: what's left in a goal after paying from it. */
export function moneyLeftDisplay(g: { name: string; savedCents: number }) {
  const left = formatMoneyShort(g.savedCents);
  return { title: `${left} left in ${g.name}`, keepText: `Keep ${left} in ${g.name}`, takeOutText: `Take ${left} out`, stillInText: `${left} still in ${g.name}` };
}

/** `GoalMath.paidAmount`: what a goal gives toward a purchase (at most what it holds), for the optimistic row. */
export function paidAmountCents(purchaseCents: number, savedCents: number): number {
  return Math.max(0, Math.min(purchaseCents, savedCents));
}

/**
 * `GoalPayment`: the purchase's goal after "Pay from savings" as the server left it ([after]). [reachedBefore]: the goal
 * had reached its target before paying. `moneyLeft`: it still holds money (emptied goals close on their own);
 * `asksKeepOrTakeOut`: a reached goal with money left asks Keep / Take out (a goal still saving just keeps it).
 */
export function goalPayment(after: { status: string; savedCents: number }, reachedBefore: boolean): { moneyLeft: boolean; asksKeepOrTakeOut: boolean } {
  const moneyLeft = (after.status === "active" || after.status === "reached") && after.savedCents > 0;
  return { moneyLeft, asksKeepOrTakeOut: reachedBefore && moneyLeft };
}
