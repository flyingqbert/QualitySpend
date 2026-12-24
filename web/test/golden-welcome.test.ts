/**
 * Golden parity for Getting started and Developer options (design/onboarding/plan.md §4, §9): the TypeScript ports of
 * `WelcomeText`, `welcomePages`, `welcomeFinish`, `welcomeSkip`, `welcomeDue`, `ShellSheetOrder` and `DevOptionsUnlock`
 * equal what `:shared` produces (test/golden/welcome.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  DEV_OPTIONS_START,
  DEV_OPTIONS_TEXT,
  DEV_OPTIONS_UNLOCK,
  GUIDES,
  SHELL_SHEET_ORDER,
  WELCOME_EXAMPLE,
  WELCOME_SEEN,
  WELCOME_TEXT,
  billAmountText,
  billSubtitle,
  budgetLineDisplay,
  devOptionsShowsSwitch,
  devOptionsTap,
  devOptionsVisible,
  shellSheetBlocks,
  welcomeDue,
  welcomeFinish,
  welcomePages,
  welcomePermissionResult,
  welcomeSkip,
  type ShellSheet,
  type WelcomePermission,
  type WelcomePlatform,
} from "@/display";
import golden from "./golden/welcome.json";

const platform = (p: string) => p as WelcomePlatform;
const permission = (p: string | null) => p as WelcomePermission | null;

describe("words", () => {
  it("guide ids match :shared", () => {
    expect(GUIDES).toEqual(golden.guides);
  });

  it("every WelcomeText string matches :shared", () => {
    const { notificationsOn, notificationsOff, ...rest } = golden.text;
    for (const [key, value] of Object.entries(rest)) expect(WELCOME_TEXT[key as keyof typeof WELCOME_TEXT], key).toBe(value);
    expect(welcomePermissionResult(true)).toBe(notificationsOn);
    expect(welcomePermissionResult(false)).toBe(notificationsOff);
  });
});

describe("welcomePages", () => {
  it.each(golden.pages)("$platform, $role", (c) => {
    expect(welcomePages(c.canManageBanks, c.canJoinFamily, c.ownerName, platform(c.platform))).toEqual(c.pages);
  });

  it("the web has four pages, ending on Budgets and bills with the phone-app helper", () => {
    const web = golden.pages.filter((c) => c.platform === "web");
    expect(web.length).toBeGreaterThan(0);
    for (const c of web) expect(c.pages.map((p) => p.kind)).toEqual(["Bank", "Review", "Rules", "BudgetsAndBills"]);
  });
});

describe("welcomeFinish", () => {
  it.each(golden.finish)("$platform $permission", (c) => {
    expect(welcomeFinish(permission(c.permission), platform(c.platform))).toEqual(c.finish);
  });
});

describe("welcomeSkip", () => {
  it.each(golden.skip)("$platform $permission page $page", (c) => {
    expect(welcomeSkip(c.page, permission(c.permission), platform(c.platform))).toEqual(c.skip);
  });
});

describe("welcomeDue", () => {
  it.each(golden.due.map((c, i) => ({ ...c, i })))("case $i ($platform)", (c) => {
    const me = "meLoaded" in c && c.meLoaded === false ? null : { seenGuides: (c as { seenGuides: string[] | null }).seenGuides };
    const pending = "pending" in c ? (c.pending as string[]) : [];
    const busy = "shellBusy" in c ? (c.shellBusy as boolean) : false;
    expect(welcomeDue(me, platform(c.platform), pending, busy)).toBe(c.due);
  });
});

describe("ShellSheetOrder", () => {
  it("has the same order", () => {
    expect(SHELL_SHEET_ORDER).toEqual(golden.shell.order);
  });

  it.each(golden.shell.welcomeBlocked)("$case", (c) => {
    expect(shellSheetBlocks("Welcome", c.busy as ShellSheet[], c.thisRun as ShellSheet[])).toBe(c.blocked);
  });
});

describe("DevOptionsUnlock", () => {
  const d = golden.devOptions;

  it("constants and words match :shared", () => {
    expect(DEV_OPTIONS_UNLOCK).toEqual({ taps: d.taps, maxGapMillis: d.maxGapMillis, countdownFrom: d.countdownFrom });
    const { title, walkthroughs, showWelcome, showBillsGuide, walkthroughsHelper, debugBuild, showSwitch, turnedOn, alreadyOn } = DEV_OPTIONS_TEXT;
    expect({ title, walkthroughs, showWelcome, showBillsGuide, walkthroughsHelper, debugBuild, showSwitch, turnedOn, alreadyOn }).toEqual({
      title: d.title, walkthroughs: d.walkthroughs, showWelcome: d.showWelcome, showBillsGuide: d.showBillsGuide, walkthroughsHelper: d.walkthroughsHelper,
      debugBuild: d.debugBuild, showSwitch: d.showSwitch, turnedOn: d.turnedOn, alreadyOn: d.alreadyOn,
    });
  });

  it("replays the tap run: six 2 s apart, a 2.1 s gap that restarts, then seven quick ones", () => {
    let u = DEV_OPTIONS_START;
    for (const step of d.tapRun) {
      const r = devOptionsTap(u, step.at, false);
      expect({ at: step.at, count: r.next.taps, snackbar: r.snackbar, turnOn: r.turnOn }).toEqual(step);
      u = r.next;
    }
  });

  it.each(golden.devOptions.moreTaps)("moreTaps($left)", (c) => {
    expect(DEV_OPTIONS_TEXT.moreTaps(c.left)).toBe(c.text);
  });

  it.each(golden.devOptions.visibility)("debug $debugBuild, opted in $optedIn", (c) => {
    expect(devOptionsVisible(c.debugBuild, c.optedIn)).toBe(c.visible);
    expect(devOptionsShowsSwitch(c.debugBuild)).toBe(c.showsSwitch);
  });

  it("a tap once on says so", () => {
    expect(devOptionsTap(DEV_OPTIONS_START, 0, true).snackbar).toBe(d.tapWhenOn);
  });
});

describe("WelcomeSeen", () => {
  it.each(golden.seen.onPage)("page $page on $platform, written $alreadyWritten, replay $replay", (c) => {
    expect(WELCOME_SEEN.writesOnPage(c.page, platform(c.platform), c.alreadyWritten, c.replay)).toBe(c.writes);
  });

  it.each(golden.seen.onLeave)("leave: written $alreadyWritten, replay $replay", (c) => {
    expect(WELCOME_SEEN.writesOnLeave(c.alreadyWritten, c.replay)).toBe(c.writes);
  });
});

describe("WelcomeGuideExample", () => {
  const g = golden.example;

  it("rows, categories, rule and words match :shared", () => {
    const e = WELCOME_EXAMPLE;
    expect({ bankName: e.bankName, justIn: e.justIn, toReview: e.toReview, categories: e.categories, picked: e.picked, markReviewed: e.markReviewed, rule: e.rule, filed: e.filed }).toEqual({
      bankName: g.bankName, justIn: g.justIn, toReview: g.toReview, categories: g.categories, picked: g.picked, markReviewed: g.markReviewed, rule: g.rule, filed: g.filed,
    });
  });

  it("budgets read the same, all under budget", () => {
    const shown = WELCOME_EXAMPLE.budgets.map((b) => {
      const d = budgetLineDisplay(b);
      return { name: d.name, spent: d.spentText, ofBudget: d.ofText, status: d.statusText, over: d.over, percent: d.percent };
    });
    expect(shown).toEqual(g.budgets);
  });

  it("the bill card reads the same", () => {
    const b = WELCOME_EXAMPLE.bill;
    expect({ name: b.name, amount: billAmountText(b), payee: billSubtitle(b), paid: b.paid }).toEqual(g.bill);
  });
});
