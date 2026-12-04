"use client";

import { useRouter } from "next/navigation";
import { useEffect, useReducer, useRef, useState, type FormEvent } from "react";
import { newPreviewPerson, useRetirementPlan, useRetirementPreview, useRetirementWriter, zeroedPerson, type RetirementPreviewBody } from "@/data/retirement";
import { monthShort } from "@/display";
import {
  ageTodayText,
  birthStartYear,
  currentMonth,
  inRange,
  paySummary,
  RETIREMENT,
  retirementReview,
  reviewAnswers,
  wizardBirthRange,
  wizardStopRange,
  wizardAgeRange,
  wizardStopSummary,
  withdrawalFix,
  withdrawalStartsAtAge,
} from "@/display/retirement";
import { WIZARD_START, WIZARD_STEP_COUNT, WIZARD_STEPS, wizardDraft, wizardReadyToSave, wizardReduce, wizardStopMonth, type WizardAction, type WizardAnswers, type WizardStep } from "@/display/retirementWizard";
import { Button, Card, EmptyState, ErrorState, IconButton, InfoNote, InlineErrorBanner, ListCard, MonthGridPicker, NavigationRow, SkeletonList, useToast } from "@/ui";
import { BalanceField, FieldError, NameField, PayFields, WithdrawalAgeField, WithdrawalFixBox, YearsField } from "./RetirementFields";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./AddPerson.module.css";

const RETIREMENT_HREF = "/retirement/";

/** The question a step asks (the only place the name appears). */
function stepTitle(step: WizardStep, name: string): string {
  switch (step) {
    case "who":
      return W.wizardQWho;
    case "pay":
      return W.pay;
    case "balance":
      return W.wizardQBalance;
    case "dates":
      return W.wizardQStop(name);
    case "years":
      return W.wizardQYears;
    case "review":
      return W.wizardQReview;
  }
}

/**
 * Add a person (`/retirement/add/`; Android `AddRetirementPersonScreen`, wireframe v5 Design A): five steps and a
 * review, one question each, reusing the person-settings controls. The answers and step logic are the shared
 * `RetirementWizard` port; the figures on Dates, Years and the review are the server's preview of the household with
 * this person alone (everyone saved zeroed), so they're this person's own numbers.
 */
export function AddPersonScreen() {
  const query = useRetirementPlan();
  const router = useRouter();
  const toast = useToast();
  const writer = useRetirementWriter();
  const plan = query.data;
  const today = plan?.projection?.asOfMonth ?? currentMonth();
  const [a, dispatchRaw] = useReducer((s: WizardAnswers, act: WizardAction) => wizardReduce(s, act, today), WIZARD_START);
  const [saving, setSaving] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const firstStep = useRef(true);

  // A new step reads its question first (the balance step focuses its field instead).
  useEffect(() => {
    if (firstStep.current) {
      firstStep.current = false;
      return;
    }
    if (a.step !== "balance") heading.current?.focus();
    window.scrollTo?.({ top: 0 });
  }, [a.step]);

  const draft = wizardDraft(a, today);
  const savedIds = new Set(plan?.people.map((p) => p.id) ?? []);
  const needsFigures = a.step === "dates" || a.step === "years" || a.step === "review";
  const body: RetirementPreviewBody | null = plan && draft && needsFigures ? { people: [...plan.people.map((p) => zeroedPerson(p.id)), newPreviewPerson(draft)] } : null;
  const preview = useRetirementPreview(body, { immediate: true });
  // Figures only from a preview of exactly these answers: never the last answers' while the new ones load.
  const fresh = body !== null && preview.settled && !preview.error;
  const projection = fresh ? (preview.data?.projection ?? null) : null;
  const r = projection?.people.find((x) => !savedIds.has(x.personId)) ?? null;
  const loadingFigures = body !== null && !preview.error && r === null;

  const dispatch = (act: WizardAction) => dispatchRaw(act);
  const close = () => router.push(RETIREMENT_HREF);

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (saving) return;
    if (a.step !== "review") return dispatch({ type: "next" });
    const ready = wizardReadyToSave(a, today);
    if (!ready) return dispatch({ type: "next" });
    setSaving(true);
    void writer.addPerson(ready).then((res) => {
      if (res.ok) router.push(RETIREMENT_HREF);
      else {
        setSaving(false);
        toast.show({ message: res.error.message });
      }
    });
  };

  if (!plan) {
    return (
      <div className={styles.screen}>
        <h1 className={styles.title}>{W.wizardTitle}</h1>
        {query.error ? <ErrorState message={query.error.readMessage} onRetry={() => void query.refetch()} retrying={query.isFetching} /> : <SkeletonList rows={4} label={W.loading} />}
      </div>
    );
  }
  if (plan.people.length >= RETIREMENT.MAX_PEOPLE && !saving) {
    return (
      <div className={styles.screen}>
        <h1 className={styles.title}>{W.wizardTitle}</h1>
        <EmptyState icon="Person" title={W.twoMax} body={W.wizardFull} actionLabel={W.backToRetirement} onAction={close} />
      </div>
    );
  }

  const review = a.step === "review";
  const n = WIZARD_STEPS.indexOf(a.step) + 1;
  const done = Math.min(n, WIZARD_STEP_COUNT);
  const stepLabel = review ? W.wizardReview : W.wizardStep(n, WIZARD_STEP_COUNT);
  const fix = draft && a.step === "dates" ? withdrawalFix(draft, today) : null;

  return (
    <div className={styles.screen}>
      <header className={styles.head}>
        {a.step === "who" ? (
          <IconButton icon="Close" label={W.wizardClose} onClick={close} />
        ) : (
          <IconButton icon="ChevronLeft" label={W.wizardBack} onClick={() => dispatch({ type: "back" })} />
        )}
        <h1 className={styles.title}>{W.wizardTitle}</h1>
        <span className={styles.stepLabel}>{stepLabel}</span>
      </header>
      <div
        className={styles.progress}
        role="progressbar"
        aria-label={W.wizardProgress}
        aria-valuemin={0}
        aria-valuemax={WIZARD_STEP_COUNT}
        aria-valuenow={done}
        aria-valuetext={stepLabel}
      >
        {Array.from({ length: WIZARD_STEP_COUNT }, (_, i) => (
          <span key={i} className={i < done ? styles.segmentDone : styles.segment} />
        ))}
      </div>
      <form className={styles.form} onSubmit={submit} noValidate aria-labelledby="wizard-question">
        <h2 id="wizard-question" ref={heading} tabIndex={-1} className={styles.question}>
          {stepTitle(a.step, a.name.trim())}
        </h2>
        {body && preview.error ? <InlineErrorBanner message={`${W.previewFailedWizard} ${preview.error.readMessage}`} icon="Warning" /> : null}
        <StepContent a={a} today={today} dispatch={dispatch} r={r} loading={loadingFigures} monthlyCents={projection?.spendDownMonthly.afterTaxCents ?? null} settings={plan.settings} />
        <div className={styles.actions}>
          <Button type="submit" variant="primary" fullWidth disabled={fix !== null || (review && r === null)} loading={saving} loadingText={W.wizardSaving}>
            {review ? W.save : W.wizardNext}
          </Button>
        </div>
      </form>
    </div>
  );
}

function StepContent({
  a,
  today,
  dispatch,
  r,
  loading,
  monthlyCents,
  settings,
}: {
  a: WizardAnswers;
  today: string;
  dispatch: (act: WizardAction) => void;
  r: { stopMonth: string; withdrawalMonth: string; stopAge: number; withdrawalStartAge: number; yearsWaiting: number; atWithdrawalCents: number; endMonth: string; endAge: number } | null;
  /** The figures for these answers are on their way. */
  loading: boolean;
  monthlyCents: number | null;
  settings: { roiBeforeBp: number; roiAfterBp: number; taxRateBp: number };
}) {
  const draft = wizardDraft(a, today);
  switch (a.step) {
    case "who": {
      const range = wizardBirthRange(today);
      return (
        <>
          <NameField value={a.name} onChange={(text) => dispatch({ type: "name", text })} error={a.nameError} autoFocus />
          <div className={styles.group} role="group" aria-labelledby="wizard-birth" aria-describedby="wizard-birth-help">
            <p id="wizard-birth" className={styles.label}>
              {W.wizardBirthLabel}
            </p>
            <MonthGridPicker selected={a.birth} initialYear={a.birth ? Number(a.birth.slice(0, 4)) : birthStartYear(today)} isEnabled={(m) => inRange(m, range)} onPick={(month) => dispatch({ type: "birth", month })} />
            {a.birthError ? <FieldError>{a.birthError}</FieldError> : null}
            <p id="wizard-birth-help" className={styles.help} aria-live="polite">
              {draft ? W.wizardAgeToday(ageTodayText(draft, today)) : W.wizardDayNotNeeded}
            </p>
          </div>
        </>
      );
    }
    case "pay":
      return <PayFields form={a.pay} summary={paySummary(a.pay)} onChange={(form) => dispatch({ type: "pay", form })} />;
    case "balance":
      return (
        <>
          <p className={styles.body}>{W.wizardBalanceHelp}</p>
          <BalanceField value={a.balanceText} onChange={(text) => dispatch({ type: "balance", text })} error={a.balanceError} autoFocus />
        </>
      );
    case "dates": {
      if (!a.birth) return null;
      const stop = wizardStopMonth(a, today)!;
      const range = wizardStopRange(a.birth, today);
      const ages = wizardAgeRange(a.birth, today);
      const fix = draft ? withdrawalFix(draft, today) : null;
      const startText = r
        ? withdrawalStartsAtAge(a.birth, a.withdrawalAge, r)
          ? W.startLabel(monthShort(r.withdrawalMonth), a.withdrawalAge)
          : W.startLabelStop(monthShort(r.withdrawalMonth))
        : "";
      return (
        <>
          <MonthGridPicker key={stop.slice(0, 4)} selected={stop} initialYear={Number(stop.slice(0, 4))} isEnabled={(m) => inRange(m, range)} onPick={(month) => dispatch({ type: "stop", month })} />
          <div className={styles.group}>
            <p className={styles.label}>{W.withdrawalsStartAt}</p>
            <WithdrawalAgeField
              age={a.withdrawalAge}
              startText={startText}
              canDecrease={a.withdrawalAge > ages.first}
              canIncrease={a.withdrawalAge < ages.last}
              onStep={(delta) => dispatch({ type: "age", delta })}
            />
          </div>
          {fix ? (
            <WithdrawalFixBox fix={fix} onFix={() => dispatch({ type: "fix" })} />
          ) : r ? (
            <div aria-live="polite">
              <InfoNote icon="Calendar">{wizardStopSummary(r)}</InfoNote>
            </div>
          ) : loading ? (
            <FiguresLoading />
          ) : null}
        </>
      );
    }
    case "years":
      return (
        <YearsField
          years={a.years}
          untilText={r ? W.yearsUntil(monthShort(r.endMonth), r.endAge) : ""}
          canDecrease={a.years > 1}
          canIncrease={a.years < RETIREMENT.RETIREMENT_YEARS_MAX}
          onSet={(years) => dispatch({ type: "years", years })}
        />
      );
    case "review": {
      if (!draft) return null;
      const rv = r && monthlyCents !== null ? retirementReview(draft, settings, r, monthlyCents, today) : null;
      const answers = rv ?? reviewAnswers(draft, today);
      const rows: { step: WizardStep; title: string; value: string }[] = [
        { step: "who", title: W.wizardNameBirth, value: answers.nameAndBirth },
        { step: "pay", title: W.pay, value: answers.pay },
        { step: "balance", title: W.balanceToday, value: answers.balance },
        { step: "dates", title: W.stopsWorking, value: answers.stop },
        { step: "years", title: W.wizardMoneyLasts, value: answers.years },
      ];
      return (
        <>
          <ListCard>
            {rows.map((row) => (
              <NavigationRow key={row.step} title={row.title} subtitle={row.value} trailingIcon="Edit" onClick={() => dispatch({ type: "goto", step: row.step })} />
            ))}
          </ListCard>
          {rv ? (
            <Card className={styles.projection}>
              <p>{emphasized(rv.projection, rv.projectionEmphasis)}</p>
            </Card>
          ) : loading ? (
            <FiguresLoading />
          ) : null}
        </>
      );
    }
  }
}

/** In place of figures not back yet for the answers on screen (never the last answers' figures). */
function FiguresLoading() {
  return (
    <p className={styles.help} role="status">
      {W.figuresLoading}
    </p>
  );
}

/** [text] with each of [bold] in semibold; "$4,402/mo" never breaks after the slash. */
function emphasized(text: string, bold: readonly string[]): React.ReactNode[] {
  const out: React.ReactNode[] = [];
  let rest = text;
  let key = 0;
  for (const part of bold) {
    const at = rest.indexOf(part);
    if (at < 0) continue;
    if (at > 0) out.push(rest.slice(0, at));
    out.push(
      <strong key={key++} className={styles.nowrap}>
        {part}
      </strong>,
    );
    rest = rest.slice(at + part.length);
  }
  if (rest) out.push(rest);
  return out;
}
