import type { BillCardLike } from "./bills";
import { formatMoney } from "./money";
import type { BudgetLineLike } from "./overview";
import { ruleConditionText } from "./rules";

/**
 * Port of shared `display/WelcomeGuide.kt`, `ShellSheetOrder.kt` and `DevOptionsUnlock.kt` (design/onboarding/plan.md):
 * Getting started's pages, when it opens by itself, its header's Skip, its last page's buttons, every word, and
 * Developer options' 7-click opt-in. Golden-tested word for word against test/golden/welcome.json (`pnpm golden`).
 */

// ---------- Guides

/** `Me.GUIDE_*`: the ids in `MeResponse.seenGuides` and `PUT /v1/me/guides/{guide}`. */
export const GUIDES = { bills: "bills", welcome: "welcome", welcomeWeb: "welcome_web" } as const;

/** `WelcomePlatform`: phones show five pages (`welcome`); the web four, without alerts (`welcome_web`). */
export type WelcomePlatform = "phone" | "web";

export const WELCOME_PLATFORMS: Readonly<Record<WelcomePlatform, { guide: string; pageCount: number }>> = {
  phone: { guide: GUIDES.welcome, pageCount: 5 },
  web: { guide: GUIDES.welcomeWeb, pageCount: 4 },
};

/** The last page's index (alerts on phones, Budgets and bills on the web). */
export const welcomeLastPage = (platform: WelcomePlatform): number => WELCOME_PLATFORMS[platform].pageCount - 1;

/** `PermissionStatus` names (shared `NotificationPermission`); the web has none (no push). */
export type WelcomePermission = "Granted" | "NotAsked" | "CanAskAgain" | "Blocked" | "Quiet";

// ---------- Words

/** `WelcomeText`: every word of Getting started (§4). */
export const WELCOME_TEXT = {
  title: "Getting started",
  accountsRow: "Getting started",
  skipToAlerts: "Skip to alerts",
  skip: "Skip",
  skipSpoken: "Skip getting started",
  close: "Close",
  closeSpoken: "Close getting started",
  bankTitle: "Link your bank once",
  bankText: "Connect your card through Plaid. Purchases come in by themselves, on every device.",
  bankJoinHelper: "Joining someone's family? Tap Have an invite code? on Overview.",
  ownerFallback: "The family owner",
  memberBankText: "Purchases from the family's banks come in by themselves, on every device. You review and budget them together.",
  reviewTitle: "Review in three taps",
  reviewText: "Open a purchase, tap its category, then Mark reviewed. The next one opens by itself.",
  reviewHelper: "A suggestion confirms in one tap.",
  rulesTitle: "Rules do the rest",
  rulesText: "Write a rule once, like Hy-Vee is Groceries. Purchases that match are filed for you and skip review.",
  budgetsTitle: "Budgets and bills",
  budgetsText: "Set a monthly budget for each category and see what's left as you spend. Bills shows what you owe this month and what's left after.",
  webAlertsHelper: "Alerts come through the phone app.",
  alertsTitle: "Get alerts",
  alertsTextOwner: "QualitySpend can tell you when a category goes over budget, a charge is coming up, or a bank needs you to sign in again.",
  alertsTextMember: "QualitySpend can tell you when a category goes over budget or a charge is coming up.",
  alertsHelper: "Change them any time in Accounts › Notifications.",
  blockedNote: "Notifications are off for QualitySpend in this phone's settings.",
  quietNote: "Alerts arrive quietly right now.",
  grantedNote: "Notifications are already on.",
  back: "Back",
  next: "Next",
  gotIt: "Got it",
  turnOn: "Turn on notifications",
  turnOnAlerts: "Turn on alerts",
  openSettings: "Open settings",
  notNow: "Not now",
  done: "Done",
  notificationsOn: "Notifications are on. Change them in Accounts.",
  notificationsOff: "Notifications are off. Turn them on in Accounts.",
} as const;

/** "Matt links the banks"; without a name, "The family owner links the banks". */
export function welcomeMemberBankTitle(ownerName: string | null | undefined): string {
  return `${ownerName?.trim() || WELCOME_TEXT.ownerFallback} links the banks`;
}

/** The snackbar after the OS prompt (phones). */
export const welcomePermissionResult = (allowed: boolean): string => (allowed ? WELCOME_TEXT.notificationsOn : WELCOME_TEXT.notificationsOff);

// ---------- Pages

export type WelcomePageKind = "Bank" | "Review" | "Rules" | "BudgetsAndBills" | "Alerts";

export interface WelcomePage {
  kind: WelcomePageKind;
  title: string;
  text: string;
  /** Muted, under the text. */
  helper: string | null;
}

/**
 * `welcomePages`: by what this person can do (`FamilyCapabilities`, never the role). [canManageBanks] false is a member
 * (page 1 says the owner links the banks; alerts leave out re-auth).
 */
export function welcomePages(canManageBanks: boolean, canJoinFamily: boolean, ownerName: string | null | undefined, platform: WelcomePlatform): WelcomePage[] {
  const T = WELCOME_TEXT;
  const bank: WelcomePage = canManageBanks
    ? { kind: "Bank", title: T.bankTitle, text: T.bankText, helper: canJoinFamily ? T.bankJoinHelper : null }
    : { kind: "Bank", title: welcomeMemberBankTitle(ownerName), text: T.memberBankText, helper: null };
  const pages: WelcomePage[] = [
    bank,
    { kind: "Review", title: T.reviewTitle, text: T.reviewText, helper: T.reviewHelper },
    { kind: "Rules", title: T.rulesTitle, text: T.rulesText, helper: null },
    { kind: "BudgetsAndBills", title: T.budgetsTitle, text: T.budgetsText, helper: platform === "web" ? T.webAlertsHelper : null },
  ];
  if (platform === "web") return pages;
  return [...pages, { kind: "Alerts", title: T.alertsTitle, text: canManageBanks ? T.alertsTextOwner : T.alertsTextMember, helper: T.alertsHelper }];
}

/**
 * `welcomeDue`: `me` loaded with a `seenGuides` list (null: an older server, never); not seen (phones: `welcome`; web:
 * neither id, as a phone finish covers the web); not in this device's pending set; nothing above it in the shell.
 */
export function welcomeDue(
  me: { seenGuides: readonly string[] | null } | null | undefined,
  platform: WelcomePlatform,
  pendingSeen: Iterable<string>,
  shellBusy: boolean,
): boolean {
  const seen = me?.seenGuides;
  if (!seen || shellBusy) return false;
  const pending = new Set(pendingSeen);
  const covering = platform === "phone" ? [GUIDES.welcome] : [GUIDES.welcome, GUIDES.welcomeWeb];
  return covering.every((g) => !seen.includes(g) && !pending.has(g));
}

/** `WelcomeSkip`: the header's text button before the last page ([jumpToPage] null: it closes). */
export interface WelcomeSkip {
  label: string;
  spokenLabel: string;
  jumpToPage: number | null;
}

/** `welcomeSkip`: "Skip to alerts" (jumps) on phones; plain "Skip" (closes) on the web and when Granted; null on the last page (×). */
export function welcomeSkip(page: number, permission: WelcomePermission | null, platform: WelcomePlatform): WelcomeSkip | null {
  const T = WELCOME_TEXT;
  if (page >= welcomeLastPage(platform)) return null;
  if (platform === "web" || permission === "Granted") return { label: T.skip, spokenLabel: T.skipSpoken, jumpToPage: null };
  return { label: T.skipToAlerts, spokenLabel: T.skipToAlerts, jumpToPage: welcomeLastPage(platform) };
}

export type WelcomeFinishAction = "RequestPermission" | "OpenSettings" | "Close";

/** `WelcomeFinish`: the last page's footer. [note]: added under the text; [secondary]: "Not now", or none. */
export interface WelcomeFinish {
  note: string | null;
  primary: string;
  action: WelcomeFinishAction;
  secondary: string | null;
}

/** `welcomeFinish`: the web always ends with Got it. */
export function welcomeFinish(permission: WelcomePermission | null, platform: WelcomePlatform = "phone"): WelcomeFinish {
  const T = WELCOME_TEXT;
  if (platform === "web") return { note: null, primary: T.gotIt, action: "Close", secondary: null };
  switch (permission) {
    case "Blocked":
      return { note: T.blockedNote, primary: T.openSettings, action: "OpenSettings", secondary: T.notNow };
    case "Quiet":
      return { note: T.quietNote, primary: T.turnOnAlerts, action: "RequestPermission", secondary: T.notNow };
    case "Granted":
      return { note: T.grantedNote, primary: T.done, action: "Close", secondary: null };
    default:
      return { note: null, primary: T.turnOn, action: "RequestPermission", secondary: T.notNow };
  }
}

/** `WelcomeSeen`: the write point is the first of the last page opening or any way of leaving; a replay never writes. */
export const WELCOME_SEEN = {
  writesOnPage: (page: number, platform: WelcomePlatform, alreadyWritten: boolean, replay: boolean): boolean =>
    !replay && !alreadyWritten && page >= welcomeLastPage(platform),
  writesOnLeave: (alreadyWritten: boolean, replay: boolean): boolean => !replay && !alreadyWritten,
};

// ---------- Example data (`WelcomeGuideExample`): made up, never a real bank logo, every budget under budget

const exampleRow = (id: string, merchant: string, cents: number, category: string, o: { uncategorized?: boolean; needsReview?: boolean } = {}) => ({
  id,
  merchant,
  amount: formatMoney(cents),
  category,
  uncategorized: o.uncategorized ?? false,
  needsReview: o.needsReview ?? false,
});
export type WelcomeExampleRow = ReturnType<typeof exampleRow>;

const JUST_IN = [
  exampleRow("example-hyvee", "Hy-Vee", 8_412, "Uncategorized", { uncategorized: true, needsReview: true }),
  exampleRow("example-coffee", "Example Coffee", 540, "Dining out", { needsReview: true }),
] as const;
const PICKED = "Groceries";
const exampleBudget = (categoryId: string, categoryName: string, budgetCents: number, spentCents: number): BudgetLineLike => ({
  categoryId,
  categoryName,
  budgetCents,
  spentCents,
  remainingCents: budgetCents - spentCents,
  status: "under",
  percent: Math.round((spentCents * 100) / budgetCents),
});

export const WELCOME_EXAMPLE = {
  /** Page 1: the bank row (generic bank icon, "Connected") and two purchases just in. */
  bankName: "Example Credit Union",
  justIn: JUST_IN,
  /** Page 2: the purchase to review, three categories (one picked, with a check), and Mark reviewed. */
  toReview: JUST_IN[0],
  categories: ["Groceries", "Dining out", "Household"] as const,
  picked: PICKED,
  markReviewed: "Mark reviewed",
  /** Page 3: the rule, and the purchase it filed (no Needs review chip). */
  rule: { number: 1, condition: ruleConditionText({ field: "merchant", op: "contains", value: "HY-VEE" }), categoryName: PICKED },
  filed: { ...JUST_IN[0], category: PICKED, uncategorized: false, needsReview: false },
  /** Page 4: two budgets under budget, and one bill card. */
  budgets: [exampleBudget("example-groceries", PICKED, 60_000, 41_200), exampleBudget("example-dining", "Dining out", 25_000, 9_600)],
  bill: { name: "Internet", kind: "bill", amountCents: 7_000, payee: "Example Net", paid: true, source: "label", labelId: null } satisfies BillCardLike,
};

// ---------- Shell order (`ShellSheetOrder`)

/** What the shell can put up by itself, highest first. */
export type ShellSheet = "NotificationRoute" | "Reauth" | "JoinFamily" | "Welcome" | "BillsGuide";
export const SHELL_SHEET_ORDER: readonly ShellSheet[] = ["NotificationRoute", "Reauth", "JoinFamily", "Welcome", "BillsGuide"];

const welcomeSkippedThisRun = (thisRun: ReadonlySet<ShellSheet>) => thisRun.has("NotificationRoute") || thisRun.has("Reauth");

/**
 * `ShellSheetOrder.blocks`: [sheet] waits while something above it is open or waiting ([busy]); the welcome also on a
 * run that started from a notification or went through re-auth ([thisRun]). Pass the result as `welcomeDue`'s `shellBusy`.
 */
export function shellSheetBlocks(sheet: ShellSheet, busy: Iterable<ShellSheet>, thisRun: Iterable<ShellSheet> = []): boolean {
  const run = new Set(thisRun);
  const rank = SHELL_SHEET_ORDER.indexOf(sheet);
  return (
    (sheet === "Welcome" && welcomeSkippedThisRun(run)) ||
    [...busy].some((b) => SHELL_SHEET_ORDER.indexOf(b) < rank && !(b === "Welcome" && welcomeSkippedThisRun(run)))
  );
}

/** `ShellSheetOrder.next`: of the sheets [waiting], the one to show now; null while one is [open] or all are blocked. */
export function shellSheetNext(open: ShellSheet | null, waiting: Iterable<ShellSheet>, thisRun: Iterable<ShellSheet> = []): ShellSheet | null {
  if (open !== null) return null;
  const w = new Set(waiting);
  return SHELL_SHEET_ORDER.find((s) => w.has(s) && !shellSheetBlocks(s, w, thisRun)) ?? null;
}

// ---------- Developer options (`DevOptionsUnlock`, `DevOptionsText`)

export const DEV_OPTIONS_TEXT = {
  title: "Developer options",
  walkthroughs: "Walkthroughs",
  showWelcome: "Show Getting started",
  showBillsGuide: "Show How to use Bills",
  walkthroughsHelper: "Opens them as a new person sees them. Doesn't change what you've seen.",
  debugBuild: "Debug build",
  showSwitch: "Show developer options",
  turnedOn: "Developer options are on.",
  alreadyOn: "Developer options are already on.",
  /** "3 more taps", "1 more tap". */
  moreTaps: (left: number): string => (left === 1 ? "1 more tap" : `${left} more taps`),
};

export const DEV_OPTIONS_UNLOCK = { taps: 7, maxGapMillis: 2_000, countdownFrom: 4 } as const;

/** Immutable: keep the latest in the screen's state. */
export interface DevOptionsUnlock {
  taps: number;
  lastTapAtMillis: number | null;
}
export const DEV_OPTIONS_START: DevOptionsUnlock = Object.freeze({ taps: 0, lastTapAtMillis: null });

/** What a tap did: [next] to keep, [snackbar] to show (null: none), [turnOn]: save the pref now. */
export interface DevOptionsTap {
  next: DevOptionsUnlock;
  snackbar: string | null;
  turnOn: boolean;
}

/** `DevOptionsUnlock.tap`: 7 taps, each within 2 s of the previous (a longer gap restarts at 1); countdown from tap 4. */
export function devOptionsTap(u: DevOptionsUnlock, atMillis: number, alreadyOn: boolean): DevOptionsTap {
  const { taps, maxGapMillis, countdownFrom } = DEV_OPTIONS_UNLOCK;
  if (alreadyOn) return { next: DEV_OPTIONS_START, snackbar: DEV_OPTIONS_TEXT.alreadyOn, turnOn: false };
  const gap = u.lastTapAtMillis === null ? null : atMillis - u.lastTapAtMillis;
  const count = gap !== null && gap >= 0 && gap <= maxGapMillis ? u.taps + 1 : 1;
  if (count >= taps) return { next: DEV_OPTIONS_START, snackbar: DEV_OPTIONS_TEXT.turnedOn, turnOn: true };
  return { next: { taps: count, lastTapAtMillis: atMillis }, snackbar: count >= countdownFrom ? DEV_OPTIONS_TEXT.moreTaps(taps - count) : null, turnOn: false };
}

/** The Developer options row shows on Accounts. */
export const devOptionsVisible = (debugBuild: boolean, optedIn: boolean): boolean => debugBuild || optedIn;
/** The screen's **Show developer options** switch: production builds only. */
export const devOptionsShowsSwitch = (debugBuild: boolean): boolean => !debugBuild;
