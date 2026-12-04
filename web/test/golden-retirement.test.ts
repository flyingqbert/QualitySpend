/**
 * Golden parity for Retirement (PLAN §10 P5a): src/display/retirement.ts and retirementWizard.ts equal `:shared`
 * `RetirementDisplay`, `RetirementScreenDisplay`, `RetirementInput` and `RetirementWizard` for Matt + Kelly and the
 * edge-case plans (test/golden/retirement.json, from RetirementGolden.kt).
 */
import { describe, expect, it } from "vitest";
import {
  amountText,
  birthRange,
  birthStartYear,
  canWorkLonger,
  chartDescription,
  chartReadout,
  chartSeries,
  chartTable,
  chartValueAxis,
  chartYearTicks,
  compact,
  income,
  lanes,
  latestStopMonth,
  nameProblem,
  parseAmount,
  parsePercent,
  payFormFrom,
  payText,
  paySummary,
  payMatchApplies,
  payForm,
  percent,
  percentProblem,
  percentText,
  personCard,
  retirementMoney,
  retirementReview,
  RETIREMENT,
  returnsChanged,
  returnsSummary,
  stopRange,
  stopShownYear,
  taxChoices,
  together,
  validatePay,
  visitMessage,
  withdrawalAgeStepper,
  withdrawalFix,
  withdrawalStartsAtAge,
  wizardBirthRange,
  wizardStopSummary,
  yearsMonths,
  yearsShort,
  ageTodayText,
  balanceUpdatedText,
  yearsStepper,
  type RetirementDraftLike,
} from "@/display/retirement";
import {
  WIZARD_START,
  wizardDraft,
  wizardFirstInvalid,
  wizardFixAge,
  wizardReadyToSave,
  wizardReduce,
  wizardStepValid,
  wizardStopMonth,
  WIZARD_STEPS,
  WIZARD_STEP_COUNT,
  type WizardAction,
  type WizardAnswers,
} from "@/display/retirementWizard";
import { wizardAgeRange, wizardStopRange } from "@/display/retirement";
import golden from "./golden/retirement.json";

const today = golden.today;
const zone = golden.zone;

describe("limits and defaults", () => {
  // Copied by hand from RetirementMath / RetirementInput / RetirementScreenDisplay / RetirementWizard: pinned here.
  const { WIZARD_STEP_COUNT: count, WIZARD_START: start, ...limits } = golden.limits;
  it("RETIREMENT equals the Kotlin constants", () => {
    expect(RETIREMENT).toMatchObject(limits);
    expect(Object.keys(limits).sort()).toEqual(Object.keys(RETIREMENT).sort());
  });
  it("the wizard starts where Android's does", () => {
    expect(WIZARD_STEP_COUNT).toBe(count);
    expect(WIZARD_START).toEqual(start);
  });
});

describe.each(golden.plans)("plan: $name", (plan) => {
  const r = plan.retirement;
  const h = r.projection!;
  const people = r.people;

  it("person cards", () => {
    people.forEach((p, i) => {
      const { balanceUpdated, ...card } = plan.cards[i]!;
      expect(personCard(p, h.people[i]!, today, zone)).toEqual(card);
      expect(balanceUpdatedText(p, zone)).toBe(balanceUpdated);
    });
  });

  it("timeline lanes", () => {
    const got = lanes(h.people);
    got.forEach((l, i) => {
      expect(l.working).toBeCloseTo(plan.lanes[i]!.working, 12);
      expect(l.waiting).toBeCloseTo(plan.lanes[i]!.waiting, 12);
      expect(l.drawing).toBeCloseTo(plan.lanes[i]!.drawing, 12);
    });
  });

  it("Together, the dock, returns and tax", () => {
    expect(together(people, h)).toEqual(plan.together);
    expect(income(h, r.settings)).toEqual(plan.income);
    expect(returnsSummary(r.settings)).toBe(plan.returnsSummary);
    expect(returnsChanged(r.settings)).toBe(plan.returnsChanged);
    const tax = taxChoices(r.settings);
    expect(tax).toEqual({ presets: plan.tax.presets, otherText: plan.tax.otherText, otherSelected: plan.tax.otherSelected });
    expect(percentText(r.settings.taxRateBp)).toBe(plan.tax.otherFieldText);
  });

  it("the chart: readout, description, scrub readouts, stacked tops, markers, axes and the table", () => {
    const c = h.chart;
    expect(chartReadout(c, people)).toBe(plan.chart.readout);
    expect(chartDescription(c, people)).toBe(plan.chart.description);
    const s = chartSeries(c, people);
    expect(s.scrubReadouts).toEqual(plan.chart.scrubReadouts);
    expect(s.tops).toEqual(plan.chart.tops);
    expect(s.markers).toEqual(plan.chart.markers);
    expect(chartValueAxis(c)).toEqual(plan.chart.axis);
    expect(chartYearTicks(c)).toEqual(plan.chart.yearTicks);
    expect(chartYearTicks(c, 25)).toEqual(plan.chart.yearTicksLarge);
    expect(chartTable(c, people)).toEqual(plan.chart.table);
  });

  it("each person's editors", () => {
    people.forEach((p, i) => {
      const e = plan.editors[i]!;
      const proj = h.people[i]!;
      const range = stopRange(p, today);
      expect(ageTodayText(p, today)).toBe(e.ageToday);
      expect(payText(p)).toBe(e.payText);
      expect(withdrawalAgeStepper(p, proj, today)).toEqual(e.withdrawalAgeStepper);
      expect(yearsStepper(p)).toEqual(e.yearsStepper);
      expect(withdrawalStartsAtAge(p.birthMonth, p.withdrawalAge, proj)).toBe(e.withdrawalStartsAtAge);
      expect(latestStopMonth(p, today)).toBe(e.latestStopMonth);
      expect(canWorkLonger(p)).toBe(e.canWorkLonger);
      expect([range.start, range.end]).toEqual(e.stopRange);
      const b = birthRange(p, today);
      expect([b.start, b.end]).toEqual(e.birthRange);
      expect(stopShownYear(p, null, range)).toBe(e.stopShownYear);
      expect(stopShownYear(p, 1990, range)).toBe(e.stopShownYearPicked);
      expect(withdrawalFix(p, today)).toEqual(e.withdrawalFix);
      const f = payFormFrom(p);
      expect({ salaryText: f.salaryText, contributionText: f.contributionText, matchText: f.matchText, matchUpToText: f.matchUpToText, pensionText: f.pensionText }).toEqual(e.payForm);
      expect(amountText(p.balanceCents)).toBe(e.balanceText);
    });
  });
});

describe("money and words", () => {
  it.each(golden.money.amounts)("$cents", (c) => {
    expect(retirementMoney(c.cents)).toBe(c.dollars);
    expect(compact(c.cents)).toBe(c.compact);
  });
  it.each(golden.money.percents)("$bp bp", (c) => {
    expect(percent(c.bp)).toBe(c.text);
    expect(percentText(c.bp)).toBe(c.fieldText);
  });
  it.each(golden.money.yearsMonths)("$years years", (c) => expect(yearsMonths(c.years)).toBe(c.text));
  it("yearsShort and amountText", () => {
    for (const c of golden.money.yearsShort) expect(yearsShort(c.n)).toBe(c.text);
    for (const c of golden.money.amountText) expect(amountText(c.cents)).toBe(c.text);
  });
});

describe("typed input", () => {
  it.each(golden.input.amounts)("amount '$text'", (c) => expect(parseAmount(c.text)).toBe(c.cents));
  it.each(golden.input.percents)("percent '$text' up to $maxBp", (c) => {
    expect(parsePercent(c.text, c.maxBp)).toBe(c.bp);
    expect(parsePercent(c.text, c.maxBp, false)).toBe(c.bpBlankNotZero);
  });
  it.each(golden.input.names)("name '$name'", (c) => expect(nameProblem(c.name)).toBe(c.problem));
  it("problems and ranges", () => {
    for (const c of golden.input.percentProblems) expect(percentProblem(c.maxBp)).toBe(c.text);
    expect(RETIREMENT.AMOUNT_PROBLEM).toBe(golden.input.amountProblem);
    expect(RETIREMENT.BIRTH_PROBLEM).toBe(golden.input.birthProblem);
    const b = wizardBirthRange(today);
    expect([b.start, b.end]).toEqual(golden.input.wizardBirthRange);
    expect(birthStartYear(today)).toBe(golden.input.birthStartYear);
  });
});

describe.each(golden.pay)("pay form $form.salaryText / $form.contributionText", (c) => {
  it("validates, sums and words like RetirementPayForm", () => {
    const form = payForm(c.form);
    const v = validatePay(form);
    expect({ salary: v.form.salaryError, contribution: v.form.contributionError, match: v.form.matchError, matchUpTo: v.form.matchUpToError, pension: v.form.pensionError }).toEqual(c.errors);
    expect(v.values).toEqual(c.values);
    expect(paySummary(form)).toBe(c.summary);
    expect(v.values ? payText(v.values) : null).toBe(c.payText);
  });
});

it.each(golden.visits)("visit message: $text", (c) => {
  expect(visitMessage("Kelly", c.before, c.now)).toBe(c.text);
});

describe.each(golden.reviews)("review of $draft.name", (c) => {
  it("words the preview's projection like RetirementDisplay.review", () => {
    const d = c.draft as RetirementDraftLike;
    expect(retirementReview(d, c.settings, c.projection, c.monthlyAfterTaxCents, today)).toEqual(c.review);
    expect(wizardStopSummary(c.projection)).toBe(c.stopSummary);
    expect(withdrawalStartsAtAge(d.birthMonth, d.withdrawalAge, c.projection)).toBe(c.withdrawalStartsAtAge);
  });
});

describe.each(golden.wizard)("wizard: $name", (script) => {
  it("each action leaves the answers RetirementWizard.reduce does", () => {
    let a: WizardAnswers = WIZARD_START;
    script.steps.forEach((s, i) => {
      a = wizardReduce(a, s.action as WizardAction, today);
      const at = `step ${i + 1} (${s.action.type})`;
      expect(a, at).toEqual(s.answers);
      expect(wizardStopMonth(a, today), at).toBe(s.stopMonth);
      expect(wizardFixAge(a, today), at).toBe(s.withdrawalFixAge);
      const draft = wizardDraft(a, today);
      expect(draft ? withdrawalFix(draft, today) : null, at).toEqual(s.withdrawalFix);
      expect(Object.fromEntries(WIZARD_STEPS.map((st) => [st, wizardStepValid(a, st, today)])), at).toEqual(s.valid);
      expect(wizardFirstInvalid(a, today), at).toBe(s.firstInvalid);
      expect(draft, at).toEqual(s.draft);
      expect(wizardReadyToSave(a, today), at).toEqual(s.readyToSave);
      expect(draft ? ageTodayText(draft, today) : null, at).toBe(s.ageToday);
      if (a.birth) {
        const ages = wizardAgeRange(a.birth, today);
        const stops = wizardStopRange(a.birth, today);
        expect([ages.first, ages.last], at).toEqual(s.ageRange);
        expect([stops.start, stops.end], at).toEqual(s.stopRange);
      }
    });
  });
});

describe("the match fields (RetirementDisplay.payMatchApplies)", () => {
  it.each(golden.matchApplies)("“$contributionText”", (c) => expect(payMatchApplies(c.contributionText)).toBe(c.applies));
});
