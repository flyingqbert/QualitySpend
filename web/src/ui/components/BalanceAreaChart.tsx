"use client";

import { useState, type KeyboardEvent, type PointerEvent } from "react";
import { useSize } from "./useSize";
import styles from "./BalanceAreaChart.module.css";

/** An axis tick: where it sits (same units as the chart's x or values) and what it says. */
export interface ChartTick {
  value: number;
  label: string;
}

/**
 * One band: its top at each x (stacked, so everything below it is included). It fills down to the band before it (the
 * first one to 0) with a 2px [line] on top. [fill] defaults to [line] at the theme's band opacity (22% light, 38% dark).
 */
export interface BalanceSeries {
  tops: readonly number[];
  line: string;
  fill?: string;
}

/** A dot at ([x], [value]): [filled] = solid in [color]; else hollow (surface inside, [color] ring). */
export interface BalanceMarker {
  x: number;
  value: number;
  color: string;
  filled: boolean;
}

export interface BalanceAreaChartProps {
  /** Each point's position, ascending and evenly spaced (years); also the slider's aria values. */
  x: readonly number[];
  /** Bottom band first. */
  series: readonly BalanceSeries[];
  yMax: number;
  yTicks: readonly ChartTick[];
  xTicks: readonly ChartTick[];
  /** Fewer x labels for large text (root font ≥ 20px), so they don't collide. */
  xTicksLarge: readonly ChartTick[];
  markers?: readonly BalanceMarker[];
  /** Room for value labels, in characters, when they're blank (Hide balances), so the plot doesn't jump on a peek. */
  yLabelChars?: number;
  /** The scrubbed index (null when not scrubbing). */
  scrub: number | null;
  onScrub: (index: number | null) => void;
  label: string;
  /** The id of the chart's description. */
  describedBy?: string;
  /** What the slider's value reads as (the scrubbed point's readout, else the chart's). */
  valueText: string;
}

/**
 * Twin of Android's `BalanceAreaChart`: hairline gridlines, 11px axis labels (they grow with the text size), stacked
 * bands with a top line, markers, and a scrub line and dot on the top band. It's a slider over [x]: dragging, hovering,
 * or ← / → (Page Up/Down, Home / End) while focused reports an index; Escape or blur clears it. Renders the size probe
 * and the chart as siblings, so the caller's layout is untouched.
 */
export function BalanceAreaChart({ x, series, yMax, yTicks, xTicks, xTicksLarge, markers = [], yLabelChars, scrub, onScrub, label, describedBy, valueText }: BalanceAreaChartProps) {
  const { ref, probeRef, width, rem, large } = useSize(640);
  const [pressed, setPressed] = useState(false);
  const shownX = large ? xTicksLarge : xTicks;
  const at = scrub === null ? null : Math.min(scrub, x.length - 1);

  // Geometry in px: 11px labels (they grow with the text size).
  const font = (11 / 16) * rem;
  const longest = yLabelChars ?? Math.max(...yTicks.map((t) => t.label.length));
  const left = longest * font * 0.62 + 8;
  const right = 6;
  const top = 8;
  const bottom = font * 1.3 + 8;
  const plotH = Math.round(Math.min(220, Math.max(140, width * 0.3)) + (large ? 30 : 0));
  const H = plotH + top + bottom;
  const plotW = Math.max(1, width - left - right);
  const x0 = x[0]!;
  const x1 = Math.max(x.at(-1)!, x0 + 1);
  const fx = (v: number) => (v - x0) / (x1 - x0);
  const X = (f: number) => left + f * plotW;
  const Y = (f: number) => top + (1 - f) * plotH;
  const fy = (v: number) => v / yMax;

  // The nearest point; a tie goes to the later one (as rounding half up would).
  const indexAt = (clientX: number, box: DOMRect) => {
    const v = x0 + ((clientX - box.left - left) / plotW) * (x1 - x0);
    let best = 0;
    for (let k = 1; k < x.length; k++) if (Math.abs(x[k]! - v) <= Math.abs(x[best]! - v)) best = k;
    return best;
  };
  const onPointer = (e: PointerEvent<HTMLDivElement>, down = false) => {
    if (down) {
      setPressed(true);
      e.currentTarget.setPointerCapture?.(e.pointerId);
    }
    if (down || pressed || e.pointerType === "mouse") onScrub(indexAt(e.clientX, e.currentTarget.getBoundingClientRect()));
  };
  const onKey = (e: KeyboardEvent<HTMLDivElement>) => {
    const last = x.length - 1;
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
    onScrub(next);
  };

  const bandPath = (i: number) => {
    const tops = series[i]!.tops;
    const below = i === 0 ? x.map(() => 0) : series[i - 1]!.tops;
    const up = x.map((v, k) => `${k === 0 ? "M" : "L"}${X(fx(v)).toFixed(1)} ${Y(fy(tops[k]!)).toFixed(1)}`).join(" ");
    const down = [...x.keys()].reverse().map((k) => `L${X(fx(x[k]!)).toFixed(1)} ${Y(fy(below[k]!)).toFixed(1)}`).join(" ");
    return { area: `${up} ${down} Z`, line: up };
  };

  return (
    <>
      <span ref={probeRef} className={styles.remProbe} aria-hidden="true" />
      <div
        ref={ref}
        className={styles.chart}
        role="slider"
        tabIndex={0}
        aria-label={label}
        aria-describedby={describedBy}
        aria-valuemin={x[0]}
        aria-valuemax={x.at(-1)}
        aria-valuenow={at === null ? x[0] : x[at]}
        aria-valuetext={valueText}
        aria-orientation="horizontal"
        onKeyDown={onKey}
        onBlur={() => onScrub(null)}
        onPointerDown={(e) => onPointer(e, true)}
        onPointerMove={(e) => onPointer(e)}
        onPointerUp={(e) => {
          setPressed(false);
          if (e.pointerType !== "mouse") onScrub(null);
        }}
        onPointerLeave={() => {
          if (!pressed) onScrub(null);
        }}
        onPointerCancel={() => {
          setPressed(false);
          onScrub(null);
        }}
      >
        <svg width={width} height={H} viewBox={`0 0 ${width} ${H}`} aria-hidden="true" className={styles.chartSvg} style={{ fontSize: `${font}px` }}>
          {yTicks.map((t, i) => (
            <g key={i}>
              <line x1={left} x2={width - right} y1={Y(fy(t.value))} y2={Y(fy(t.value))} className={styles.grid} />
              <text x={left - 6} y={Y(fy(t.value))} textAnchor="end" dominantBaseline="central" className={styles.axis}>
                {t.label}
              </text>
            </g>
          ))}
          {shownX.map((t, i) => {
            const cx = X(fx(t.value));
            const anchor = i === 0 ? "start" : cx + font * 1.3 > width ? "end" : "middle";
            return (
              <text key={t.label} x={anchor === "end" ? width : cx} y={H - 2} textAnchor={anchor} className={styles.axis}>
                {t.label}
              </text>
            );
          })}
          {series.map((s, i) => {
            const { area, line } = bandPath(i);
            return (
              <g key={i} style={{ color: s.line }}>
                <path d={area} className={styles.band} style={s.fill ? { fill: s.fill, fillOpacity: 1 } : undefined} />
                <path d={line} className={styles.bandLine} />
              </g>
            );
          })}
          {markers.map((m, i) => (
            <circle key={i} cx={X(fx(m.x))} cy={Y(fy(m.value))} r={4} className={m.filled ? styles.markerDraw : styles.markerStop} style={{ color: m.color }} />
          ))}
          {at !== null && series.length > 0 ? (
            <g>
              <line x1={X(fx(x[at]!))} x2={X(fx(x[at]!))} y1={top} y2={top + plotH} className={styles.scrubLine} />
              <circle cx={X(fx(x[at]!))} cy={Y(fy(series.at(-1)!.tops[at]!))} r={3.5} className={styles.scrubDot} />
            </g>
          ) : null}
        </svg>
      </div>
    </>
  );
}
