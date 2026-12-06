"use client";

import { useId, useMemo, useState, type KeyboardEvent, type PointerEvent } from "react";
import {
  chartDescription,
  chartPlot,
  chartReadout,
  chartReadoutSpoken,
  chartSeries,
  chartTable,
  chartValueAxis,
  chartYearTicks,
  type RetirementChartLike,
} from "@/display/retirement";
import { HIDDEN_AMOUNTS, type AmountVisibility } from "@/display/hiddenAmounts";
import { Button, Card, PeekAnnouncement, PeekButton } from "@/ui";
import type { Peek } from "./PersonCard";
import { RETIREMENT_WORDS as W } from "./strings";
import { personColor, PersonSwatch } from "./PersonSwatch";
import { useSize } from "./useSize";
import styles from "./Retirement.module.css";

export interface ChartPerson {
  name: string;
  position: number;
}

/**
 * The stacked balance-over-time chart (Android `RetirementBalanceChart`), drawn from the server's `projection.chart`:
 * one band per person in their color, a hollow dot where someone stops working and a filled one where withdrawals
 * start. It's a slider over the years: dragging across it, hovering, or ← / → (Home / End) while it has focus reads a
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
  const { ref, probeRef, width, rem, large } = useSize(640);
  const [scrub, setScrub] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);
  const [pressed, setPressed] = useState(false);
  const descId = useId();
  const tableId = useId();
  const series = useMemo(() => chartSeries(chart, people, visibility), [chart, people, visibility]);
  const axis = useMemo(() => chartValueAxis(chart, visibility), [chart, visibility]);
  const readout = chartReadout(chart, people, visibility);
  const readoutSpoken = chartReadoutSpoken(chart, people, visibility);
  const description = chartDescription(chart, people, visibility);
  const table = useMemo(() => chartTable(chart, people, visibility), [chart, people, visibility]);
  const masked = visibility === "hidden";
  const yearTicks = useMemo(() => chartYearTicks(chart, large ? 25 : 10), [chart, large]);
  const plot = useMemo(() => chartPlot(chart, series, axis, yearTicks), [chart, series, axis, yearTicks]);
  const years = chart.years;
  const at = scrub === null ? null : Math.min(scrub, years.length - 1);

  // Geometry in px: 11px labels (they grow with the text size).
  const font = (11 / 16) * rem;
  // Masked labels are "": keep room for a typical label ("$0.5M") so the plot doesn't jump on a peek.
  const longest = masked ? 5 : Math.max(...axis.ticks.map((t) => t.label.length));
  const left = longest * font * 0.62 + 8;
  const right = 6;
  const top = 8;
  const bottom = font * 1.3 + 8;
  const plotH = Math.round(Math.min(220, Math.max(140, width * 0.3)) + (large ? 30 : 0));
  const H = plotH + top + bottom;
  const plotW = Math.max(1, width - left - right);
  const X = (f: number) => left + f * plotW;
  const Y = (f: number) => top + (1 - f) * plotH;

  const indexAt = (clientX: number, box: DOMRect) => {
    const f = (clientX - box.left - left) / plotW;
    return Math.min(years.length - 1, Math.max(0, Math.round(f * (Math.max(years.at(-1)!, years[0]! + 1) - years[0]!))));
  };
  const onPointer = (e: PointerEvent<HTMLDivElement>, down = false) => {
    if (down) {
      setPressed(true);
      e.currentTarget.setPointerCapture?.(e.pointerId);
    }
    if (down || pressed || e.pointerType === "mouse") setScrub(indexAt(e.clientX, e.currentTarget.getBoundingClientRect()));
  };
  const onKey = (e: KeyboardEvent<HTMLDivElement>) => {
    const last = years.length - 1;
    const now = at ?? -1;
    const next =
      e.key === "ArrowRight" || e.key === "ArrowUp"
        ? Math.min(last, now + 1)
        : e.key === "ArrowLeft" || e.key === "ArrowDown"
          ? Math.max(0, now < 0 ? 0 : now - 1)
          : e.key === "PageUp"
            ? Math.min(last, Math.max(0, now) + 5)
            : e.key === "PageDown"
              ? Math.max(0, now - 5)
              : e.key === "Home"
                ? 0
                : e.key === "End"
                  ? last
                  : e.key === "Escape"
                    ? null
                    : undefined;
    if (next === undefined) return;
    e.preventDefault();
    setScrub(next);
  };

  const bandPath = (i: number) => {
    const tops = plot.tops[i]!;
    const below = i === 0 ? years.map(() => 0) : plot.tops[i - 1]!;
    const up = years.map((yr, k) => `${k === 0 ? "M" : "L"}${X(plot.x(yr)).toFixed(1)} ${Y(tops[k]!).toFixed(1)}`).join(" ");
    const down = [...years.keys()].reverse().map((k) => `L${X(plot.x(years[k]!)).toFixed(1)} ${Y(below[k]!).toFixed(1)}`).join(" ");
    return { area: `${up} ${down} Z`, line: up };
  };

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
      <span ref={probeRef} className={styles.remProbe} aria-hidden="true" />
      <div
        ref={ref}
        className={styles.chart}
        role="slider"
        tabIndex={0}
        aria-label={W.chartLabel}
        aria-describedby={descId}
        aria-valuemin={years[0]}
        aria-valuemax={years.at(-1)}
        aria-valuenow={at === null ? years[0] : years[at]}
        aria-valuetext={valueSpoken}
        aria-orientation="horizontal"
        onKeyDown={onKey}
        onBlur={() => setScrub(null)}
        onPointerDown={(e) => onPointer(e, true)}
        onPointerMove={(e) => onPointer(e)}
        onPointerUp={(e) => {
          setPressed(false);
          if (e.pointerType !== "mouse") setScrub(null);
        }}
        onPointerLeave={() => {
          if (!pressed) setScrub(null);
        }}
        onPointerCancel={() => {
          setPressed(false);
          setScrub(null);
        }}
      >
        <svg width={width} height={H} viewBox={`0 0 ${width} ${H}`} aria-hidden="true" className={styles.chartSvg} style={{ fontSize: `${font}px` }}>
          {plot.ticks.map((t, i) => (
            <g key={i}>
              <line x1={left} x2={width - right} y1={Y(t.y)} y2={Y(t.y)} className={styles.grid} />
              <text x={left - 6} y={Y(t.y)} textAnchor="end" dominantBaseline="central" className={styles.axis}>
                {t.label}
              </text>
            </g>
          ))}
          {plot.years.map((t, i) => {
            const cx = X(t.x);
            const anchor = i === 0 ? "start" : cx + font * 1.3 > width ? "end" : "middle";
            return (
              <text key={t.year} x={anchor === "end" ? width : cx} y={H - 2} textAnchor={anchor} className={styles.axis}>
                {t.year}
              </text>
            );
          })}
          {people.map((p, i) => {
            const { area, line } = bandPath(i);
            return (
              <g key={p.name + i} style={{ color: personColor(p.position) }}>
                <path d={area} className={styles.band} />
                <path d={line} className={styles.bandLine} />
              </g>
            );
          })}
          {plot.markers.map((m, i) => (
            <circle key={i} cx={X(m.x)} cy={Y(m.y)} r={4} className={m.stop ? styles.markerStop : styles.markerDraw} style={{ color: personColor(m.position) }} />
          ))}
          {at !== null ? (
            <g>
              <line x1={X(plot.x(years[at]!))} x2={X(plot.x(years[at]!))} y1={top} y2={top + plotH} className={styles.scrubLine} />
              <circle cx={X(plot.x(years[at]!))} cy={Y(plot.tops.at(-1)![at]!)} r={3.5} className={styles.scrubDot} />
            </g>
          ) : null}
        </svg>
      </div>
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
