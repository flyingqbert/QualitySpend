/**
 * Golden parity for savings goals and Pay from savings (PLAN §10 P4b): src/display/goals.ts equals `:shared`
 * (test/golden/goals.json, from GoalsGolden.kt). The goal panel's strings for Couch and Summer trip (and paused,
 * increasing, no-account, completed, kept and empty variants) come from the server's `derived` as sent.
 */
import { describe, expect, it } from "vitest";
import {
  editorAccountOptions,
  goalChangesFrom,
  goalCreateBody,
  goalEntryDisplay,
  goalFormCheck,
  goalFormFrom,
  goalHistoryWindow,
  goalPanelDisplay,
  goalPayment,
  moneyLeftDisplay,
  paidAmountCents,
  payPickerSubtitle,
  paycheckSubtitle,
  positiveAmountText,
  type GoalEntryLike,
  type GoalFormInput,
  type GoalFullLike,
  type PaycheckCandidateLike,
} from "@/display";
import candidates from "./fixtures/paycheck-candidates.json";
import connections from "./fixtures/connections.json";
import goalsFixture from "./fixtures/goals.json";
import golden from "./golden/goals.json";

const accounts: { id: string; name: string; mask: string | null }[] = connections.flatMap((c) => c.accounts.map((a) => ({ id: a.id, name: a.name, mask: a.mask })));
/** Kotlin encodes unset optional fields as null; the web leaves them out of the request. */
const withoutNulls = (o: object): object =>
  Object.fromEntries(Object.entries(o).filter(([, v]) => v !== null).map(([k, v]) => [k, typeof v === "object" ? withoutNulls(v as object) : v]));

describe("the goal panel (Couch and Summer trip, and variants)", () => {
  it("covers Couch and Summer trip", () => {
    expect(golden.panels.map((p) => p.name)).toEqual(expect.arrayContaining(["Couch", "Summer trip"]));
  });
  it.each(golden.panels.map((p) => [p.name, p] as const))("%s", (_, p) => {
    const d = goalPanelDisplay(p.goal as GoalFullLike, accounts);
    expect(d).toEqual({
      title: p.title,
      savedText: p.savedText,
      ofText: p.ofText,
      statusText: p.statusText,
      progressLine: p.progressLine,
      percent: p.percent,
      reached: p.reached,
      completed: p.completed,
      paused: p.paused,
      savingPaused: p.savingPaused,
      accountText: p.accountText,
      canTakeOut: p.canTakeOut,
      canPause: p.canPause,
      canPayFrom: p.canPayFrom,
      freesText: p.freesText,
      increaseText: p.increaseText,
      accessibilityText: p.accessibilityText,
      barLabel: p.barLabel,
      barState: p.barState,
    });
  });
  it("the fixture's goals are the golden Couch and Summer trip", () => {
    expect(goalsFixture.map((g) => g.name)).toEqual(["Couch", "Summer trip"]);
    expect(goalsFixture[0]).toEqual(golden.panels.find((p) => p.name === "Couch")!.goal);
  });
});

describe("history", () => {
  it.each(golden.entries.map((e) => [e.entry.id, e] as const))("line %s", (_, e) => {
    expect(goalEntryDisplay(e.entry as GoalEntryLike, golden.today)).toEqual({
      title: e.title,
      amountText: e.amountText,
      dateText: e.dateText,
      note: e.note,
      added: e.added,
      accessibilityText: e.accessibilityText,
    });
  });
  it.each(golden.historyWindows)("window: $loaded loaded, all $showingAll, more $serverHasMore", (w) => {
    expect(goalHistoryWindow(w.loaded, w.showingAll, w.serverHasMore)).toEqual({ shown: w.shown, more: w.more, showAll: w.showAll, hasMore: w.hasMore });
  });
});

describe("the editor", () => {
  it.each(golden.forms.map((f) => [f.name, f] as const))("Save's check: %s", (_, f) => {
    const c = goalFormCheck(f.input as GoalFormInput, f.accountRequired);
    expect(c.problems).toEqual(f.problems);
    const body = c.draft ? goalCreateBody(c.draft) : null;
    expect(body ? withoutNulls(body) : null).toEqual(f.create ? withoutNulls(f.create) : null);
  });
  it.each(golden.edits.map((e) => [e.name, e] as const))("an edit sends only what changed: %s", (_, e) => {
    const before = ("goal" in e ? e.goal : goalsFixture.find((g) => g.id === e.goalId)!) as GoalFullLike;
    const draft = goalFormCheck(e.input as GoalFormInput).draft!;
    expect(goalChangesFrom(draft, before)).toEqual(withoutNulls(e.update));
  });
  it.each(golden.fromGoal.map((g) => [g.goal.name, g] as const))("the form read back from %s", (_, g) => {
    expect(goalFormFrom(g.goal as GoalFullLike)).toEqual(g.input);
  });
  it.each(golden.positiveAmounts)("'$text' labels the button $label", ({ text, label }) => {
    expect(positiveAmountText(text)).toBe(label);
  });
  it.each(golden.accountOptions)("accounts, current $currentId", (o) => {
    expect(editorAccountOptions(connections, o.currentId)).toEqual(o.options);
  });
});

describe("paycheck picker", () => {
  it("the fixture's candidates", () => {
    for (const s of golden.paycheckSubtitles.filter((x) => "index" in x)) {
      expect(paycheckSubtitle(candidates[(s as { index: number }).index] as PaycheckCandidateLike)).toBe(s.subtitle);
    }
  });
  it.each(golden.paycheckSubtitles.filter((x) => "candidate" in x).map((x) => [(x as { candidate: PaycheckCandidateLike }).candidate.cadenceDays, x] as const))(
    "cadence %s",
    (_, x) => expect(paycheckSubtitle((x as { candidate: PaycheckCandidateLike }).candidate)).toBe(x.subtitle),
  );
});

describe("Pay from savings", () => {
  it.each(golden.payPicker)("$savedCents saved, $purchaseCents purchase", (p) => {
    expect(payPickerSubtitle(p.savedCents, p.purchaseCents)).toBe(p.subtitle);
  });
  it.each(golden.moneyLeft.map((m) => [m.title, m] as const))("%s", (_, m) => {
    expect(moneyLeftDisplay(m.goal)).toEqual({ title: m.title, keepText: m.keepText, takeOutText: m.takeOutText, stillInText: m.stillInText });
  });
  it.each(golden.paidAmounts.map((a) => [`${a.purchaseCents} from ${a.savedCents}`, a] as const))("GoalMath.paidAmount %s", (_, a) => {
    expect(paidAmountCents(a.purchaseCents, a.savedCents)).toBe(a.paidCents);
  });
  it.each(golden.paymentOutcomes.map((o) => [o.name, o] as const))("GoalPayment: %s", (_, o) => {
    expect(o.reachedBefore).toBe(o.statusBefore === "reached");
    expect(goalPayment(o.after, o.reachedBefore)).toEqual({ moneyLeft: o.moneyLeft, asksKeepOrTakeOut: o.asksKeepOrTakeOut });
  });
});
