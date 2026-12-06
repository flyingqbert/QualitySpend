"use client";

import { percent, RETIREMENT, type RetirementIncomeDisplay } from "@/display/retirement";
import { Button, PeekAnnouncement, PeekButton, Slider } from "@/ui";
import type { Peek } from "./PersonCard";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./Retirement.module.css";

/**
 * The dock (Android `RetirementDock`, a sticky right column on wide screens): both income views from when everyone
 * draws (after tax large, before tax small), the "28% tax" link and the two return sliders. Dragging shows the
 * server's preview of the new returns; letting go saves.
 */
export function RetirementDock({
  income,
  roiBeforeBp,
  roiAfterBp,
  onTax,
  onDrag,
  onRelease,
  peek,
  children,
}: {
  income: RetirementIncomeDisplay;
  roiBeforeBp: number;
  roiAfterBp: number;
  onTax: () => void;
  onDrag: (change: { roiBeforeBp?: number; roiAfterBp?: number }) => void;
  onRelease: (change: { roiBeforeBp?: number; roiAfterBp?: number }) => void;
  /** Hide balances: the Eye at the end of the tax line. */
  peek?: Peek;
  children?: React.ReactNode;
}) {
  return (
    <aside className={styles.dock} aria-labelledby="retirement-income">
      <h2 id="retirement-income" className="visually-hidden">
        {W.income}
      </h2>
      <p className={styles.taxLine}>
        <span>{income.fromPrefix}</span>{" "}
        <Button variant="text" size="small" className={styles.taxLink} aria-label={income.taxLinkDescription} onClick={onTax}>
          {income.taxLink}
        </Button>
        {peek ? <PeekButton peeking={peek.peeking} onClick={peek.onToggle} className={styles.dockEye} /> : null}
      </p>
      {/* The amounts as said ("Spend it down hidden a month after tax, …"); the columns are what's seen. */}
      <p className="visually-hidden">{income.amountsDescription}</p>
      {peek ? <PeekAnnouncement text={peek.peeking ? income.amountsDescription : null} /> : null}
      <div className={styles.incomes} aria-hidden="true">
        <div>
          <p className={styles.incomeLabel}>{W.spendDown}</p>
          <p className={`${styles.incomeAmount} num`}>{income.spendDownAfterTax}</p>
          <p className={`${styles.incomeBefore} num`}>{income.spendDownBeforeTax}</p>
        </div>
        <div>
          <p className={styles.incomeLabel}>{W.keepPrincipal}</p>
          <p className={`${styles.incomeAmount} num`}>{income.keepPrincipalAfterTax}</p>
          <p className={`${styles.incomeBefore} num`}>{income.keepPrincipalBeforeTax}</p>
        </div>
      </div>
      <p className="visually-hidden" aria-live="polite">
        {income.liveDescription}
      </p>
      <hr className={styles.rule} />
      <Slider
        label={W.beforeRetirement}
        value={roiBeforeBp}
        min={0}
        max={RETIREMENT.ROI_BEFORE_MAX_BP}
        step={RETIREMENT.ROI_STEP_BP}
        valueText={percent(roiBeforeBp)}
        valueNote={W.returnOf(percent(RETIREMENT.ROI_BEFORE_MAX_BP))}
        accessibleValue={W.returnValue(percent(roiBeforeBp))}
        onValueChange={(v) => onDrag({ roiBeforeBp: v })}
        onCommit={(v) => onRelease({ roiBeforeBp: v })}
      />
      <Slider
        label={W.afterRetirement}
        value={roiAfterBp}
        min={0}
        max={RETIREMENT.ROI_AFTER_MAX_BP}
        step={RETIREMENT.ROI_STEP_BP}
        valueText={percent(roiAfterBp)}
        valueNote={W.returnOf(percent(RETIREMENT.ROI_AFTER_MAX_BP))}
        accessibleValue={W.returnValue(percent(roiAfterBp))}
        onValueChange={(v) => onDrag({ roiAfterBp: v })}
        onCommit={(v) => onRelease({ roiAfterBp: v })}
      />
      {children}
    </aside>
  );
}
