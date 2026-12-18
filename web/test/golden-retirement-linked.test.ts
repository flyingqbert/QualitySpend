/**
 * Golden parity for retirement balances from Plaid (design/retirement-balances, phase R4): src/display/retirementBalance.ts
 * and the wizard's ticks in retirementWizard.ts equal `:shared` `RetirementBalanceDisplay`, `Retirement.withLink` /
 * `withoutLink` and `RetirementWizard` (test/golden/retirement-linked.json, from RetirementLinkedGolden.kt).
 */
import { describe, expect, it } from "vitest";
import type { components } from "@/api/schema";
import { balanceSpoken, balanceText } from "@/display/retirement";
import {
  addedNotice,
  pickTarget,
  balanceAmount,
  balanceCaption,
  balanceSheet,
  BALANCE_WORDS,
  cardDescription,
  countsToward,
  lastSyncedText,
  linkOutcome,
  relative,
  releasedNote,
  settingsSuffix,
  syncedPhrase,
  syncedText,
  tickedTotal,
  wizardReview,
  wizardSections,
  wizardTotal,
  withLink,
  withoutLink,
  withSettingsSuffix,
} from "@/display/retirementBalance";
import { WIZARD_START, wizardDraft, wizardReadyToSave, wizardReduce, wizardStepValid, wizardTickedTotal, type WizardAction, type WizardAnswers } from "@/display/retirementWizard";
import golden from "./golden/retirement-linked.json";

type Plan = components["schemas"]["RetirementDto"];
type Account = components["schemas"]["RetirementAccountDto"];
const { now, zone, ownerName } = golden;
const plans = new Map(golden.plans.map((p) => [p.name, p.retirement as Plan]));

describe("words and dates", () => {
  it("the fixed labels equal the Kotlin constants", () => expect(BALANCE_WORDS).toEqual(golden.words));
  it.each(golden.dates)("$at (as of: $asOf)", (d) => {
    expect(syncedText(d.at, d.asOf, now, zone)).toBe(d.text);
    expect(syncedPhrase(d.at, d.asOf, now, zone)).toBe(d.phrase);
    expect(relative(d.at, now, zone)).toBe(d.relative);
  });
  it.each(golden.amounts)("$cents cents", (a) => expect(balanceAmount(a.cents)).toBe(a.text));
});

type PersonGolden = (typeof golden.plans)[2]["people"][number];

describe.each(golden.plans)("$name", (g) => {
  const plan = g.retirement as Plan;
  it.each(g.people as PersonGolden[])("$id: the Balance editor (owner and member), caption, settings, screen-reader text", (p) => {
    const person = plan.people.find((x) => x.id === p.id)!;
    expect(balanceSheet(plan, p.id, true, ownerName, now, zone)).toEqual(p.owner);
    expect(balanceSheet(plan, p.id, false, ownerName, now, zone)).toEqual(p.member);
    expect(balanceCaption(plan, person, now, zone)).toEqual(p.caption);
    expect(settingsSuffix(person, now, zone)).toBe(p.settingsSuffix);
    expect(withSettingsSuffix(balanceText(person, "shown"), balanceSpoken(person, "shown"), person, now, zone)).toEqual(p.settingsShown);
    expect(withSettingsSuffix(balanceText(person, "hidden"), balanceSpoken(person, "hidden"), person, now, zone)).toEqual(p.settingsHidden);
    expect(cardDescription(plan, person, now, zone, "shown")).toBe(p.cardShown);
    expect(cardDescription(plan, person, now, zone, "hidden")).toBe(p.cardHidden);
    expect(releasedNote(plan, person, zone)).toBe(p.releasedNote);
    expect(lastSyncedText(plan, person, zone)).toBe(p.lastSynced);
  });
  it("Counts toward retirement, per account", () => {
    for (const c of g.countsToward) {
      expect(countsToward(plan, c.accountId, true), c.accountId).toEqual(c.owner);
      expect(countsToward(plan, c.accountId, false), c.accountId).toEqual(c.member);
    }
  });
});

describe("a tick or untick: the optimistic plan, the toast and its Undo", () => {
  it.each(golden.links)("$plan: $personId $accountId (linked: $linked)", (c) => {
    const plan = plans.get(c.plan)!;
    const r = c.linked ? withLink(plan, c.personId, c.accountId, now) : withoutLink(plan, c.personId, c.accountId);
    if (c.after === null) return expect(r).toBeNull();
    expect(r!.plan.people).toEqual(c.after.people);
    expect(r!.plan.eligibleAccounts).toEqual(c.after.eligibleAccounts);
    expect(r!.change).toEqual(c.change);
    expect(linkOutcome(r!.plan, c.personId, c.accountId, c.linked, r!.change)).toEqual(c.outcome);
  });
});

describe("Accounts' Counts toward retirement: what a pick sends", () => {
  it.each(golden.picks)("$name", (c) => {
    const plan = { people: c.people.map((id) => ({ id })), eligibleAccounts: c.eligibleAccounts as Account[] };
    expect(pickTarget(plan, c.accountId, c.personId)).toEqual(c.pick);
  });
});

describe("the wizard's Save: the notice", () => {
  it.each(golden.notices)("$name", (c) => {
    expect(addedNotice(c.steps)).toEqual(c.notice);
  });
});

describe("wizard step 3", () => {
  it.each(golden.wizardViews)("$plan with $accountIds", (v) => {
    const plan = plans.get(v.plan)!;
    expect(wizardSections(plan, "Sam", v.accountIds, now, zone)).toEqual(v.sections);
    expect(wizardTotal(plan, v.accountIds)).toEqual(v.total);
    expect(v.review === null ? null : wizardReview(plan, v.accountIds)).toBe(v.review);
    expect(tickedTotal(plan.eligibleAccounts, v.accountIds)).toBe(v.tickedTotalCents);
  });

  describe.each(golden.wizard)("$name", (script) => {
    const accounts = script.accounts as Account[];
    // Shared's month for the fake data.
    const today = "2026-11";
    it("each action leaves what RetirementWizard.reduce does", () => {
      let a: WizardAnswers = WIZARD_START;
      script.steps.forEach((s, i) => {
        a = wizardReduce(a, s.action as WizardAction, today);
        const at = `step ${i + 1} (${s.action.type})`;
        expect(a.step, at).toBe(s.step);
        expect(a.accountIds, at).toEqual(s.accountIds);
        expect(a.balanceError, at).toBe(s.balanceError);
        expect(wizardStepValid(a, "balance", today), at).toBe(s.balanceValid);
        expect(wizardTickedTotal(a, accounts), at).toBe(s.tickedTotalCents);
        expect(wizardDraft(a, today, accounts), at).toEqual(s.draft);
        expect(wizardReadyToSave(a, today, accounts), at).toEqual(s.readyToSave);
      });
    });
  });
});
