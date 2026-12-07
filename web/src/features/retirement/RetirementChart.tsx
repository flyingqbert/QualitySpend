"use client";

import { useId, useMemo, useState } from "react";
import {
  chartDescription,
  chartReadout,
  chartReadoutSpoken,
  chartSeries,
  chartTable,
  chartValueAxis,
  chartYearTicks,
  type RetirementChartLike,
} from "@/display/retirement";
import { HIDDEN_AMOUNTS, type AmountVisibility } from "@/display/hiddenAmounts";
import { BalanceAreaChart, Button, Card, PeekAnnouncement, PeekButton, type BalanceMarker, type BalanceSeries, type ChartTick } from "@/ui";
import type { Peek } from "./PersonCard";
import { RETIREMENT_WORDS as W } from "./strings";
import { personColor, PersonSwatch } from "./PersonSwatch";
import styles from "./Retirement.module.css";

export interface ChartPerson {
  name: string;
  position: number;
}

/**
 * The stacked balance-over-time chart (Android `RetirementBalanceChart`), drawn from the server's `projection.chart`
 * with `BalanceAreaChart`: one band per person in their color, a hollow dot where someone stops working and a filled
 * one where withdrawals start. It's a slider over the years: dragging across it, hovering, or ← / → (Home / End) while it has focus reads a
 * year above it ("2041 · Matt $2.39M · Kelly $1.26M · together $3.65M"), which is also its value for screen readers.
 * "Show as table" is the same data as a <table>.
 */
export function RetirementChart({
  chart,
  people,
  visibility,
  peek,
}: {
  chart: RetirementChartLike;
  people: readonly ChartPerson[];
  /** Hide balances: readout, scrub readouts, value-axis labels ("", gridlines stay) and the table's amounts. */
  visibility: AmountVisibility;
  /** The Eye on the readout line (chart and table are one group). */
  peek?: Peek;
}) {
  const [scrub, setScrub] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);
  const descId = useId();
  const tableId = useId();
  const series = useMemo(() => chartSeries(chart, people, visibility), [chart, people, visibility]);
  const axis = useMemo(() => chartValueAxis(chart, visibility), [chart, visibility]);
  const readout = chartReadout(chart, people, visibility);
  const readoutSpoken = chartReadoutSpoken(chart, people, visibility);
  const description = chartDescription(chart, people, visibility);
  const table = useMemo(() => chartTable(chart, people, visibility), [chart, people, visibility]);
  const masked = visibility === "hidden";
  const bands = useMemo<BalanceSeries[]>(() => series.tops.map((tops, i) => ({ tops, line: personColor(people[i]!.position) })), [series, people]);
  const markers = useMemo<BalanceMarker[]>(
    () => series.markers.map((m) => ({ x: m.year, value: m.valueCents, color: personColor(m.position), filled: !m.stop })),
    [series],
  );
  const yTicks = useMemo<ChartTick[]>(() => axis.ticks.map((t) => ({ value: t.valueCents, label: t.label })), [axis]);
  const xTicks = useMemo<ChartTick[]>(() => chartYearTicks(chart).map((yr) => ({ value: yr, label: String(yr) })), [chart]);
  const xTicksLarge = useMemo<ChartTick[]>(() => chartYearTicks(chart, 25).map((yr) => ({ value: yr, label: String(yr) })), [chart]);
  const years = chart.years;
  const at = scrub === null ? null : Math.min(scrub, years.length - 1);

  const value = at === null ? readout : series.scrubReadouts[at]!;
  const valueSpoken = at === null ? readoutSpoken : series.scrubSpoken[at]!;
  return (
    <Card as="section" aria-labelledby={`${descId}-h`} className={styles.chartCard}>
      <h2 id={`${descId}-h`} className="visually-hidden">
        {W.chartLabel}
      </h2>
      {peek ? (
        <div className={styles.readoutLine}>
          <p className={`${styles.readout} num`} aria-hidden="true">
            {value}
          </p>
          <PeekButton peeking={peek.peeking} onClick={peek.onToggle} className={styles.readoutEye} />
        </div>
      ) : (
        <p className={`${styles.readout} num`} aria-hidden="true">
          {value}
        </p>
      )}
      {peek ? <PeekAnnouncement text={peek.peeking ? description : null} /> : null}
      <BalanceAreaChart
        x={years}
        series={bands}
        yMax={axis.maxCents}
        yTicks={yTicks}
        xTicks={xTicks}
        xTicksLarge={xTicksLarge}
        markers={markers}
        // Masked labels are "": keep room for a typical label ("$0.5M") so the plot doesn't jump on a peek.
        yLabelChars={masked ? 5 : undefined}
        scrub={at}
        onScrub={setScrub}
        label={W.chartLabel}
        describedBy={descId}
        valueText={valueSpoken}
      />
      <p id={descId} className="visually-hidden">
        {description}
      </p>
      <div className={styles.chartFoot}>
        <ul className={styles.key} aria-label="Key">
          {people.map((p) => (
            <li key={p.position}>
              <PersonSwatch position={p.position} />
              {p.name}
            </li>
          ))}
          <li>
            <svg width="10" height="10" aria-hidden="true">
              <circle cx="5" cy="5" r="3.5" className={styles.keyStop} />
            </svg>
            {W.chartStops}
          </li>
          <li>
            <svg width="10" height="10" aria-hidden="true">
              <circle cx="5" cy="5" r="4" className={styles.keyDraw} />
            </svg>
            {W.chartDraws}
          </li>
        </ul>
        <span className={styles.chartHint}>{W.chartHint}</span>
        <Button variant="text" size="small" className={styles.textAction} aria-expanded={showTable} aria-controls={tableId} onClick={() => setShowTable((s) => !s)}>
          {showTable ? W.hideTable : W.showTable}
        </Button>
      </div>
      <div id={tableId} hidden={!showTable}>
        {showTable ? (
          <table className={styles.table}>
            <caption className="visually-hidden">{W.tableCaption}</caption>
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
              {table.rows.map((row) => (
                <tr key={row[0]}>
                  {row.map((cell, i) =>
                    i === 0 ? (
                      <th key={i} scope="row" className={styles.cellStart}>
                        {cell}
                      </th>
                    ) : masked ? (
                      // A masked cell is read as "hidden", never the bullets.
                      <td key={i}>
                        <span aria-hidden="true">{cell}</span>
                        <span className="visually-hidden">{HIDDEN_AMOUNTS.SPOKEN}</span>
                      </td>
                    ) : (
                      <td key={i}>{cell}</td>
                    ),
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        ) : null}
      </div>
    </Card>
  );
}
