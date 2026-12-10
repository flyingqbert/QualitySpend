"use client";

import { useChartScrub } from "./useChartScrub";
import { useSize } from "./useSize";
import styles from "./SpendingChart.module.css";

export interface SpendingChartProps {
  /** One per day from the 1st: a running total, or each day's amount with [bars]. */
  values: readonly number[];
  /** Days across the chart (it can be longer than [values]: the rest of the month). */
  days: number;
  dayTicks: readonly number[];
  bars?: boolean;
  /** The month compared with: a dashed muted line. */
  compareTo?: readonly number[];
  /** The scrubbed day, 1-based (null when not scrubbing). */
  scrub: number | null;
  onScrub: (day: number | null) => void;
  label: string;
  /** What the slider's value reads as (the scrubbed day's readout, else the chart's description). */
  valueText: string;
}

/**
 * Twin of Android's `SpendingChart`: a month of spending, one slot per day. A running total is an accent line over
 * accent-soft that stops at the last value, against a dashed line; [bars] draws one accent bar a day, below the
 * baseline when negative. No value axis: the caller's headline reads the scrubbed day. A slider over the days that
 * have something to read.
 */
export function SpendingChart({ values, days, dayTicks, bars = false, compareTo = [], scrub, onScrub, label, valueText }: SpendingChartProps) {
  const { ref, probeRef, width, rem } = useSize(480);
  const lastDay = Math.max(values.length, bars ? 0 : compareTo.length);
  const scrubProps = useChartScrub({
    count: lastDay,
    at: scrub === null ? null : scrub - 1,
    onScrub: (i) => onScrub(i === null ? null : i + 1),
    indexAt: (clientX, box) => Math.min(lastDay - 1, Math.max(0, Math.floor(((clientX - box.left) / box.width) * days))),
  });

  const font = (11 / 16) * rem;
  const top = 10;
  const plotH = Math.round(Math.min(130, Math.max(92, width * 0.24)));
  const bottom = top + plotH;
  const H = Math.round(bottom + font * 1.3 + 8);
  const shown = bars ? values : [...values, ...compareTo];
  const hi = Math.max(0, ...shown);
  const lo = Math.min(0, ...shown);
  const range = Math.max(1, hi - lo);
  const slot = width / days;
  const X = (day: number) => (day - 0.5) * slot;
  const Y = (v: number) => top + ((hi - v) / range) * plotH;
  const zero = Y(0);
  const line = (v: readonly number[]) => v.map((t, i) => `${i === 0 ? "M" : "L"}${X(i + 1).toFixed(1)} ${Y(t).toFixed(1)}`).join("");
  const barW = Math.min(slot * 0.7, 14);
  const dot = scrub ?? values.length;

  return (
    <>
      <span ref={probeRef} className={styles.remProbe} aria-hidden="true" />
      <div
        ref={ref}
        className={styles.chart}
        role="slider"
        tabIndex={0}
        aria-label={label}
        aria-valuemin={1}
        aria-valuemax={lastDay}
        aria-valuenow={scrub ?? values.length}
        aria-valuetext={valueText}
        aria-orientation="horizontal"
        {...scrubProps}
      >
        <svg width={width} height={H} viewBox={`0 0 ${width} ${H}`} aria-hidden="true" className={styles.svg} style={{ fontSize: `${font}px` }}>
          <line x1={0} x2={width} y1={zero} y2={zero} className={styles.base} />
          {dayTicks.map((d, i) => {
            const edge = i === 0 ? "start" : i === dayTicks.length - 1 ? "end" : "middle";
            return (
              <text key={d} x={edge === "start" ? 0 : edge === "end" ? width : X(d)} y={H - 2} textAnchor={edge} className={styles.axis}>
                {d}
              </text>
            );
          })}
          {bars ? (
            <>
              {values.map((v, i) =>
                v === 0 ? null : (
                  <rect key={i} x={X(i + 1) - barW / 2} y={Math.min(Y(v), zero)} width={barW} height={Math.max(1, Math.abs(Y(v) - zero))} rx={1.5} className={styles.bar} />
                ),
              )}
              {scrub !== null ? <circle cx={X(scrub)} cy={Math.min(Y(values[scrub - 1]!), zero) - 6} r={3} className={styles.barDot} /> : null}
            </>
          ) : (
            <>
              <path d={`${line(values)}L${X(values.length).toFixed(1)} ${zero}L${X(1).toFixed(1)} ${zero}Z`} className={styles.area} />
              {compareTo.length > 0 ? <path d={line(compareTo)} className={styles.compare} /> : null}
              <path d={line(values)} className={styles.line} />
              {scrub !== null ? <line x1={X(scrub)} x2={X(scrub)} y1={top - 4} y2={bottom} className={styles.scrubLine} /> : null}
              {dot <= values.length ? <circle cx={X(dot)} cy={Y(values[dot - 1]!)} r={5} className={styles.dot} /> : null}
            </>
          )}
        </svg>
      </div>
    </>
  );
}

/** A line's mark in the chart's key: solid accent, or dashed muted for the month compared with. */
export function LineMark({ dashed = false }: { dashed?: boolean }) {
  return (
    <svg width="14" height="4" viewBox="0 0 14 4" aria-hidden="true" className={styles.mark}>
      <line x1="0" x2="14" y1="2" y2="2" className={dashed ? styles.compare : styles.line} />
    </svg>
  );
}
