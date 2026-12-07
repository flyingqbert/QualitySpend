"use client";

import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from "react";
import { useSavePlan529, type Account, type Plan529 } from "@/data/connections";
import { localToday } from "@/data/today";
import {
  NO_PLAN529_EDITS,
  PLAN529,
  PLAN529_WORDS as W,
  accountGroup,
  defaultPlan,
  parseContribution,
  plan529MemberValues,
  plan529Section,
  plan529View,
  type Plan529Chart,
  type Plan529Section as Section,
  type Plan529Summary,
  type Plan529View,
} from "@/display";
import { HIDDEN_AMOUNTS } from "@/display/hiddenAmounts";
import type { AmountPeek } from "@/shell/hideBalances";
import {
  BalanceAreaChart,
  Button,
  Card,
  ListCard,
  MoneyField,
  MonthGridPicker,
  NavigationRow,
  PeekAnnouncement,
  PeekButton,
  Slider,
  Stepper,
  useToast,
  type BalanceMarker,
  type BalanceSeries,
  type ChartTick,
} from "@/ui";
import { ACCOUNTS } from "./strings";
import styles from "./Plan529.module.css";

/** This browser's month ("YYYY-MM"), read on every render so a month rollover rebuilds the projection. */
export const thisMonth = () => localToday().slice(0, 7);

export const isPlan529 = (a: Account) => accountGroup(a) === "529_plans";

/** The Hide balances peek group of an account's projection (chart, summary and a member's values). */
export const projectionGroup = (accountId: string) => `projection:${accountId}`;

/** Peek group handle for one section: null when nothing is masked (no Eye). */
type Peek = { peeking: boolean; onToggle: () => void } | null;

/** Saves a plan; a failure that rolled back is said with `.message` (and handed to [onFailed]). */
function usePlanSave() {
  const save = useSavePlan529();
  const toast = useToast();
  return (id: string, change: (shown: Plan529 | null) => Plan529 | null, onFailed?: (message: string) => void) =>
    void save(id, change).then((e) => {
      if (!e) return;
      toast.show({ message: e.message });
      onFailed?.(e.message);
    });
}

/**
 * A 529 account's "Projection" (design/529-projection/projection.md §2.2–§2.5, Android `ProjectionSection`): the chart
 * card and the yearly draw first, then the owner's controls (each saves on its own: no Save, no Done), or a member's
 * read-only values. What shows and every word come from `plan529Section` / `plan529View`. [focusDrawStart]: back from the
 * month grid, focus goes to what opened it.
 */
export function Plan529Projection({
  account: a,
  editable,
  ownerName,
  peek,
  onOpenDrawStart,
  focusDrawStart = false,
}: {
  account: Account;
  editable: boolean;
  ownerName: string | null;
  peek: AmountPeek<string>;
  onOpenDrawStart: () => void;
  focusDrawStart?: boolean;
}) {
  const today = thisMonth();
  const save = usePlanSave();
  const [growthDragBp, setGrowthDrag] = useState<number | null>(null);
  const [typed, setTyped] = useState<{ text: string | null; error: string | null }>({ text: null, error: null });
  const [showTable, setShowTable] = useState(false);
  const root = useRef<HTMLElement>(null);
  const plan = a.plan529 ?? null;
  const section = plan529Section(isPlan529(a), plan, editable, ownerName, today, {
    ...NO_PLAN529_EDITS,
    growthDragBp,
    contributionText: typed.text,
    contributionError: typed.error,
  });

  useEffect(() => {
    if (focusDrawStart) root.current?.querySelector<HTMLElement>(`[data-draw-start], .${styles.drawStart}`)?.focus();
  }, [focusDrawStart]);

  // Enter, blur, or the panel closing (the field unmounts): a valid amount that differs from the saved one saves; an
  // invalid one shows its error (closing: is dropped).
  const commitContribution = (closing = false) => {
    const text = typed.text;
    if (text === null || plan === null) return;
    if (typed.error !== null && !closing) return;
    const parsed = parseContribution(text);
    if (parsed.cents === null) {
      if (!closing) setTyped({ text, error: parsed.error });
      return;
    }
    if (!closing) setTyped({ text: null, error: null });
    if (parsed.cents !== plan.monthlyContributionCents) {
      // A failure brings the typed amount back with the same words until it's edited.
      const cents = parsed.cents;
      save(a.id, (p) => (p ? { ...p, monthlyContributionCents: cents } : p), (message) =>
        setTyped((t) => (t.text === null && mounted.current ? { text, error: message } : t)),
      );
    }
  };
  const commitRef = useRef(commitContribution);
  commitRef.current = commitContribution;
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      commitRef.current(true);
    };
  }, []);

  if (!section) return null;
  const group = projectionGroup(a.id);
  const v = peek.visibility(group);
  const view = section.showView ? plan529View(section.chartPlan, a.balanceCents, today, v) : null;
  const values = section.showMemberValues && plan ? plan529MemberValues(plan, v) : null;
  const masksSomething = view?.kind === "Projection" || values !== null;
  const peekHandle: Peek = peek.masked && masksSomething ? { peeking: peek.peeking === group, onToggle: () => peek.toggle(group) } : null;
  const headingId = `${group}-h`;
  const eyeOnValues = view?.kind !== "Projection";

  return (
    <section ref={root} aria-labelledby={headingId} className={styles.section}>
      <h3 id={headingId} className={styles.heading}>
        {W.SECTION}
      </h3>
      {!section.showView ? (
        <Card>
          <p className={styles.muted}>{section.notSavedText}</p>
        </Card>
      ) : view?.kind === "Projection" ? (
        <>
          <ChartCard view={view} chart={view.chart!} peek={peekHandle} showTable={showTable} onToggleTable={() => setShowTable((s) => !s)} masked={v === "hidden"} />
          {view.summary ? <SummaryCard summary={view.summary} /> : null}
        </>
      ) : view?.kind === "Ended" ? (
        <Card className={styles.ended}>
          <p className={styles.body}>{view.message}</p>
          {section.editable ? (
            <Button variant="text" className={styles.textAction} onClick={onOpenDrawStart} aria-haspopup="dialog" data-draw-start="">
              {W.ENDED_ACTION}
            </Button>
          ) : null}
        </Card>
      ) : view ? (
        <Card>
          <p className={styles.muted}>{view.message}</p>
        </Card>
      ) : null}
      {section.showSetupButton ? (
        <Button variant="primary" fullWidth onClick={onOpenDrawStart} data-draw-start="">
          {W.SETUP_BUTTON}
        </Button>
      ) : null}
      {section.editable && section.inputs ? (
        <Inputs
          section={section}
          onOpenDrawStart={onOpenDrawStart}
          onStep={(d) =>
            save(a.id, (p) => (p ? { ...p, drawYears: Math.min(PLAN529.DRAW_YEARS_MAX, Math.max(PLAN529.DRAW_YEARS_MIN, p.drawYears + d)) } : p))
          }
          onDrag={(bp) => setGrowthDrag(bp)}
          onRelease={(bp) => {
            setGrowthDrag(null);
            save(a.id, (p) => (p ? { ...p, growthBp: bp } : p));
          }}
          onType={(text) => setTyped({ text, error: null })}
          onCommit={() => commitContribution()}
        />
      ) : null}
      {values ? (
        <ListCard>
          {values.map((row, i) => (
            <div key={row.label} className={styles.valueRow}>
              <span className="visually-hidden">{row.spoken}</span>
              <span aria-hidden="true" className={styles.valueLabel}>
                {row.label}
              </span>
              <span aria-hidden="true" className={`${styles.value} num`}>
                {row.value}
              </span>
              {/* No chart to carry the Eye (no balance yet, or ended): the monthly amount's row carries it. */}
              {eyeOnValues && peekHandle && i === values.length - 1 ? (
                <>
                  <PeekButton peeking={peekHandle.peeking} onClick={peekHandle.onToggle} className={styles.valueEye} />
                  <PeekAnnouncement text={peekHandle.peeking ? row.spoken : null} />
                </>
              ) : null}
            </div>
          ))}
        </ListCard>
      ) : null}
      {section.memberNote ? <p className={styles.caption}>{section.memberNote}</p> : null}
    </section>
  );
}

/** Readout (scrub to read a month) + Eye, the accent chart, its key and "Table". */
function ChartCard({
  view,
  chart,
  peek,
  showTable,
  onToggleTable,
  masked,
}: {
  view: Plan529View;
  chart: Plan529Chart;
  peek: Peek;
  showTable: boolean;
  onToggleTable: () => void;
  masked: boolean;
}) {
  const [scrub, setScrub] = useState<number | null>(null);
  const descId = useId();
  const tableId = useId();
  const at = scrub === null ? null : Math.min(scrub, chart.x.length - 1);
  const series = useMemo<BalanceSeries[]>(() => [{ tops: chart.valuesCents, line: "var(--accent)", fill: "var(--accent-soft)" }], [chart]);
  const markers = useMemo<BalanceMarker[]>(() => chart.markers.map((m) => ({ x: m.x, value: m.valueCents, color: "var(--accent)", filled: m.filled })), [chart]);
  const yTicks = useMemo<ChartTick[]>(() => chart.axis.ticks.map((t) => ({ value: t.valueCents, label: t.label })), [chart]);
  const xTicks = useMemo<ChartTick[]>(() => chart.xTicks.map((t) => ({ value: t.x, label: t.label })), [chart]);
  const xTicksLarge = useMemo<ChartTick[]>(() => chart.xTicksLarge.map((t) => ({ value: t.x, label: t.label })), [chart]);
  const readout = at === null ? view.readout : chart.scrubReadouts[at];
  const readoutSpoken = at === null ? view.readoutSpoken! : chart.scrubSpoken[at]!;
  const table = view.table!;
  return (
    <Card className={styles.chartCard}>
      <div className={styles.readoutLine}>
        <p className={`${styles.readout} num`} aria-hidden="true">
          {readout}
        </p>
        {peek ? <PeekButton peeking={peek.peeking} onClick={peek.onToggle} className={styles.readoutEye} /> : null}
      </div>
      {peek ? <PeekAnnouncement text={peek.peeking ? `${chart.description} ${view.summary?.spoken ?? ""}`.trim() : null} /> : null}
      <BalanceAreaChart
        x={chart.x}
        series={series}
        yMax={chart.axis.maxCents}
        yTicks={yTicks}
        xTicks={xTicks}
        xTicksLarge={xTicksLarge}
        markers={markers}
        // Masked labels are "": keep room for "$000K" so the plot doesn't jump on a peek.
        yLabelChars={5}
        scrub={at}
        onScrub={setScrub}
        label={ACCOUNTS.projectionChart}
        describedBy={descId}
        valueText={readoutSpoken}
      />
      <p id={descId} className="visually-hidden">
        {chart.description}
      </p>
      <div className={styles.chartFoot}>
        <ul className={styles.key} aria-label={ACCOUNTS.chartKey}>
          {chart.keys.map((k) => (
            <li key={k}>
              <svg width="10" height="10" aria-hidden="true">
                <circle cx="5" cy="5" r="3.75" className={k === W.KEY_DRAWS_START ? styles.keyFilled : styles.keyHollow} />
              </svg>
              {k}
            </li>
          ))}
        </ul>
        <Button
          variant="text"
          size="small"
          className={styles.textAction}
          aria-expanded={showTable}
          aria-controls={tableId}
          aria-label={showTable ? W.TABLE_HIDE_SPOKEN : W.TABLE_SHOW_SPOKEN}
          onClick={onToggleTable}
        >
          {showTable ? W.TABLE_HIDE : W.TABLE_SHOW}
        </Button>
      </div>
      <div id={tableId} hidden={!showTable} className={styles.tableBox}>
        {showTable ? (
          <table className={styles.table}>
            <caption className="visually-hidden">{ACCOUNTS.projectionTable}</caption>
            <thead>
              <tr>
                {table.header.map((h, i) => (
                  <th key={h} scope="col" className={i === 0 ? styles.cellStart : undefined}>
                    {h}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {table.rows.map((r) => (
                <tr key={r.year}>
                  <th scope="row" className={styles.cellStart}>
                    {r.year}
                  </th>
                  <Cell full={r.added} compact={r.addedCompact} masked={masked} />
                  <Cell full={r.drawn} compact={r.drawnCompact} masked={masked} />
                  <Cell full={r.endBalance} compact={r.endBalanceCompact} masked={masked} />
                </tr>
              ))}
            </tbody>
          </table>
        ) : null}
      </div>
    </Card>
  );
}

/** A table amount: full cents, or compact ("$21.9K") where the panel is narrow in rem (large text). Masked reads "hidden". */
function Cell({ full, compact, masked }: { full: string; compact: string; masked: boolean }) {
  const hidden = masked && full !== W.EMPTY_CELL;
  return (
    <td>
      <span className={styles.full} aria-hidden={hidden || undefined}>
        {full}
      </span>
      <span className={styles.compact} aria-hidden={hidden || undefined}>
        {compact}
      </span>
      {hidden ? <span className="visually-hidden">{HIDDEN_AMOUNTS.SPOKEN}</span> : null}
    </td>
  );
}

/** "$21,880 a year" / "for 4 years, Aug 2031 – Jul 2035" / "Based on today's balance of $32,410": read as one sentence. */
function SummaryCard({ summary: s }: { summary: Plan529Summary }) {
  return (
    <Card>
      <p className="visually-hidden">{s.spoken}</p>
      <div aria-hidden="true" className={styles.summary}>
        {s.detail !== null ? (
          <>
            <span className={`${styles.headline} num`}>{s.headline}</span>
            <span className={styles.muted}>{s.detail}</span>
          </>
        ) : (
          <span className={styles.body}>{s.headline}</span>
        )}
        <span className={`${styles.caption} num`}>{s.basis}</span>
      </div>
    </Card>
  );
}

/** Draws start, Years of draws, Growth, Added each month: each saves on its own. */
function Inputs({
  section,
  onOpenDrawStart,
  onStep,
  onDrag,
  onRelease,
  onType,
  onCommit,
}: {
  section: Section;
  onOpenDrawStart: () => void;
  onStep: (delta: -1 | 1) => void;
  onDrag: (bp: number) => void;
  onRelease: (bp: number) => void;
  onType: (text: string) => void;
  onCommit: () => void;
}) {
  const inputs = section.inputs!;
  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key !== "Enter") return;
    e.preventDefault();
    onCommit();
  };
  return (
    <ListCard>
      <NavigationRow
        title={W.DRAW_START_LABEL}
        trailing={inputs.drawStart}
        onClick={onOpenDrawStart}
        accessibilityLabel={inputs.drawStartSpoken}
        className={styles.drawStart}
      />
      <div className={styles.stepperRow}>
        <span className={styles.rowLabel} aria-hidden="true">
          {W.YEARS_LABEL}
        </span>
        <Stepper
          label={W.YEARS_LABEL}
          value={inputs.years}
          valueDescription={inputs.yearsSpoken}
          canDecrease={section.canFewerYears}
          canIncrease={section.canMoreYears}
          onStep={onStep}
        />
      </div>
      <div className={styles.inputRow}>
        <Slider
          label={W.GROWTH_LABEL}
          value={section.growthBp}
          min={0}
          max={PLAN529.GROWTH_MAX_BP}
          step={PLAN529.GROWTH_STEP_BP}
          valueText={inputs.growth}
          startLabel={inputs.growthMin}
          endLabel={inputs.growthMax}
          accessibleValue={inputs.growthSpoken}
          onValueChange={onDrag}
          onCommit={onRelease}
        />
      </div>
      <div className={styles.inputRow}>
        <MoneyField
          label={W.CONTRIBUTION_LABEL}
          aria-label={W.CONTRIBUTION_SPOKEN}
          value={section.contributionText}
          onValueChange={onType}
          onBlur={onCommit}
          onKeyDown={onKeyDown}
          enterKeyHint="done"
          placeholder={W.CONTRIBUTION_PLACEHOLDER}
          description={W.CONTRIBUTION_HELPER}
          error={section.contributionError ?? undefined}
        />
      </div>
    </ListCard>
  );
}

/**
 * The draw start month grid, in place of the settings (the panel's Close goes back). Tapping a month saves and returns;
 * before setup the example month is outlined as a hint, not selected, and the pick saves the default plan.
 */
export function DrawStartEditor({ account: a, onDone }: { account: Account; onDone: () => void }) {
  const today = thisMonth();
  const save = usePlanSave();
  const box = useRef<HTMLDivElement>(null);
  const plan = a.plan529 ?? null;
  const editor = plan529Section(true, plan, true, null, today, { ...NO_PLAN529_EDITS, drawStartOpen: true })!.editor!;
  useEffect(() => {
    const el = box.current;
    (el?.querySelector<HTMLElement>('[aria-pressed="true"]:not(:disabled)') ?? el?.querySelector<HTMLElement>("[data-hint]:not(:disabled)"))?.focus();
  }, []);
  return (
    <div ref={box}>
      <MonthGridPicker
        selected={editor.selected}
        initialYear={editor.initialYear}
        isEnabled={(m) => m >= editor.rangeStart && m <= editor.rangeEnd}
        hint={editor.hint}
        hintLabel={ACCOUNTS.exampleMonth}
        onPick={(m) => {
          onDone();
          save(a.id, (p) => (p ? { ...p, drawStartMonth: m } : defaultPlan(m)));
        }}
      />
    </div>
  );
}
