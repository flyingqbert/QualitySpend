/**
 * Port of `:shared` RetirementWizard.kt: the Add person wizard's answers as typed, what each action does to them,
 * which steps are complete and where Next goes. Tested step by step against the scripted runs in
 * test/golden/retirement.json (`RetirementGolden.kt`).
 */
import {
  defaultStopMonth,
  draftProblem,
  nameProblem,
  parseAmount,
  payForm,
  payValues,
  RETIREMENT,
  validatePay,
  wizardAgeRange,
  withdrawalFixAge as personFixAge,
  type RetirementDraftLike,
  type RetirementPayForm,
} from "./retirement";

export const WIZARD_STEPS = ["who", "pay", "balance", "dates", "years", "review"] as const;
export type WizardStep = (typeof WIZARD_STEPS)[number];
/** Steps before the review ("Step 2 of 5"). */
export const WIZARD_STEP_COUNT = 5;

export interface WizardAnswers {
  step: WizardStep;
  /** Opened from a review row: Next goes back to the review (or to the first step that needs an answer). */
  fromReview: boolean;
  name: string;
  nameError: string | null;
  birth: string | null;
  birthError: string | null;
  pay: RetirementPayForm;
  balanceText: string;
  balanceError: string | null;
  /** A picked stop month; null follows the birth month and withdrawal age. */
  stop: string | null;
  withdrawalAge: number;
  /** The age was stepped or fixed by hand (a new birth month then keeps it, within range). */
  withdrawalAgeSet: boolean;
  years: number;
}

export type WizardAction =
  | { type: "name"; text: string }
  | { type: "birth"; month: string }
  | { type: "pay"; form: RetirementPayForm }
  | { type: "balance"; text: string }
  | { type: "stop"; month: string }
  | { type: "age"; delta: number }
  | { type: "fix" }
  | { type: "years"; years: number }
  | { type: "next" }
  | { type: "back" }
  | { type: "goto"; step: WizardStep };

/** Salary blank; contribution, match, its cap and pension 0%. */
export const WIZARD_START: WizardAnswers = {
  step: "who",
  fromReview: false,
  name: "",
  nameError: null,
  birth: null,
  birthError: null,
  pay: payForm({ contributionText: "0", matchText: "0", matchUpToText: "0", pensionText: "0" }),
  balanceText: "",
  balanceError: null,
  stop: null,
  withdrawalAge: RETIREMENT.DEFAULT_WITHDRAWAL_AGE,
  withdrawalAgeSet: false,
  years: RETIREMENT.DEFAULT_RETIREMENT_YEARS,
};

const clamp = (n: number, r: { first: number; last: number }) => Math.min(Math.max(n, r.first), r.last);

/** The stop month the dates step shows: the picked one, or when withdrawals start (this month at least). */
export function wizardStopMonth(a: WizardAnswers, today: string): string | null {
  return a.stop ?? (a.birth ? defaultStopMonth(a.birth, a.withdrawalAge, today) : null);
}

/** Everything answered so far as a draft; amounts not typed (or not valid) yet count as $0. Null before a birth month. */
export function wizardDraft(a: WizardAnswers, today: string): RetirementDraftLike | null {
  if (!a.birth) return null;
  const pay = payValues(a.pay);
  return {
    name: a.name.trim(),
    birthMonth: a.birth,
    salaryCents: pay?.salaryCents ?? 0,
    contributionBp: pay?.contributionBp ?? 0,
    contributionKind: a.pay.contributionKind,
    contributionMonthlyCents: pay?.contributionMonthlyCents ?? 0,
    matchKind: a.pay.matchKind,
    matchMonthlyCents: pay?.matchMonthlyCents ?? 0,
    matchBp: pay?.matchBp ?? 0,
    matchUpToBp: pay?.matchUpToBp ?? 0,
    pensionBp: pay?.pensionBp ?? 0,
    balanceCents: parseAmount(a.balanceText) ?? 0,
    stopWorkMonth: wizardStopMonth(a, today)!,
    withdrawalAge: a.withdrawalAge,
    retirementYears: a.years,
  };
}

export function wizardFixAge(a: WizardAnswers, today: string): number | null {
  const d = wizardDraft(a, today);
  return d ? personFixAge(d, today) : null;
}

export function wizardStepValid(a: WizardAnswers, step: WizardStep, today: string): boolean {
  switch (step) {
    case "who":
      return nameProblem(a.name) === null && a.birth !== null;
    case "pay":
      return payValues(a.pay) !== null;
    case "balance":
      return parseAmount(a.balanceText) !== null;
    case "dates":
      return a.birth !== null && wizardFixAge(a, today) === null;
    default:
      return true;
  }
}

export function wizardFirstInvalid(a: WizardAnswers, today: string): WizardStep | null {
  return WIZARD_STEPS.find((s) => !wizardStepValid(a, s, today)) ?? null;
}

function nextStep(a: WizardAnswers, step: WizardStep, today: string): WizardStep {
  if (step === "review" || a.fromReview) return wizardFirstInvalid(a, today) ?? "review";
  return WIZARD_STEPS[WIZARD_STEPS.indexOf(step) + 1]!;
}

/** The draft to create once every step is valid (Save on the review); null otherwise. */
export function wizardReadyToSave(a: WizardAnswers, today: string): RetirementDraftLike | null {
  if (wizardFirstInvalid(a, today) !== null) return null;
  const d = wizardDraft(a, today);
  return d && draftProblem(d, today) === null ? d : null;
}

export function wizardReduce(a: WizardAnswers, action: WizardAction, today: string): WizardAnswers {
  switch (action.type) {
    case "name":
      return { ...a, name: action.text, nameError: null };
    case "birth": {
      // Someone already past the default age starts withdrawals at today's age (the stepper's lowest).
      const range = wizardAgeRange(action.month, today);
      const age = clamp(a.withdrawalAgeSet ? a.withdrawalAge : RETIREMENT.DEFAULT_WITHDRAWAL_AGE, range);
      return { ...a, birth: action.month, birthError: null, withdrawalAge: age };
    }
    case "pay":
      return { ...a, pay: action.form };
    case "balance":
      return { ...a, balanceText: action.text, balanceError: null };
    case "stop":
      return { ...a, stop: action.month };
    case "age":
      return a.birth ? { ...a, withdrawalAge: clamp(a.withdrawalAge + action.delta, wizardAgeRange(a.birth, today)), withdrawalAgeSet: true } : a;
    case "fix": {
      const fix = wizardFixAge(a, today);
      return fix === null ? a : { ...a, withdrawalAge: fix, withdrawalAgeSet: true };
    }
    case "years":
      return { ...a, years: Math.min(Math.max(action.years, 1), RETIREMENT.RETIREMENT_YEARS_MAX) };
    case "next": {
      let checked = a;
      if (a.step === "who") checked = { ...a, nameError: nameProblem(a.name), birthError: a.birth === null ? RETIREMENT.BIRTH_PROBLEM : null };
      else if (a.step === "pay") checked = { ...a, pay: validatePay(a.pay).form };
      else if (a.step === "balance") checked = { ...a, balanceError: parseAmount(a.balanceText) === null ? RETIREMENT.AMOUNT_PROBLEM : null };
      return wizardStepValid(checked, a.step, today) ? { ...checked, step: nextStep(checked, a.step, today) } : checked;
    }
    case "back":
      return a.step === "who" ? a : { ...a, step: WIZARD_STEPS[WIZARD_STEPS.indexOf(a.step) - 1]! };
    case "goto":
      return { ...a, step: action.step, fromReview: true };
  }
}
