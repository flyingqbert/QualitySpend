"use client";

import { useState } from "react";
import { monthShort, monthTitle } from "@/display/dates";
import { Icon } from "../icons/Icon";
import { IconButton } from "./IconButton";
import { Sheet } from "./Sheet";
import styles from "./MonthPicker.module.css";

const pad = (n: number) => String(n).padStart(2, "0");
const ym = (year: number, month: number) => `${year}-${pad(month)}`;

export interface MonthGridPickerProps {
  /** YYYY-MM, or null. */
  selected: string | null;
  onPick: (month: string) => void;
  /** The year shown first (the selected month's by default). */
  initialYear?: number;
  /** Months that can be picked; the rest are dimmed and disabled. */
  isEnabled?: (month: string) => boolean;
  /** A suggestion, not a choice (the 529 example's draw start): an accent outline, read as "August 2036, [hintLabel]". */
  hint?: string | null;
  hintLabel?: string;
}

/**
 * Twin of MonthGridPicker: a year stepper (‹ 2026 ›) over a 4 × 3 grid of months. Picking a month picks it (no Done
 * button). A year arrow jumps to the nearest year with a pickable month, and is off when there's none that way. The
 * selected month has an accent-soft fill, accent border, a check and bold text; it's read as "November 2026, selected".
 */
export function MonthGridPicker({ selected, onPick, initialYear, isEnabled = () => true, hint = null, hintLabel }: MonthGridPickerProps) {
  const [year, setYear] = useState(initialYear ?? Number((selected ?? "").slice(0, 4)));
  const hasEnabled = (y: number) => Array.from({ length: 12 }, (_, i) => ym(y, i + 1)).some(isEnabled);
  const nearest = (dir: -1 | 1): number | null => {
    for (let y = year + dir, i = 0; i < 50; y += dir, i++) if (hasEnabled(y)) return y;
    return null;
  };
  const prev = nearest(-1);
  const next = nearest(1);
  return (
    <div className={styles.picker}>
      <div className={styles.stepper}>
        <IconButton icon="ChevronLeft" label="Previous year" disabled={prev === null} onClick={() => prev !== null && setYear(prev)} />
        <span className={styles.year} aria-live="polite">
          {year}
        </span>
        <IconButton icon="ChevronRight" label="Next year" disabled={next === null} onClick={() => next !== null && setYear(next)} />
      </div>
      <ul className={styles.grid}>
        {Array.from({ length: 12 }, (_, i) => {
          const m = ym(year, i + 1);
          const on = m === selected;
          const enabled = isEnabled(m);
          const hinted = m === hint && !on;
          return (
            <li key={m}>
              <button
                type="button"
                className={`${styles.month} ${on ? styles.selected : ""} ${hinted ? styles.hinted : ""}`}
                disabled={!enabled}
                aria-pressed={on}
                aria-label={hinted && hintLabel ? `${monthTitle(m)}, ${hintLabel}` : monthTitle(m)}
                data-hint={hinted ? "" : undefined}
                onClick={() => onPick(m)}
              >
                {on ? <Icon name="Check" size={14} /> : null}
                {monthShort(m).slice(0, 3)}
              </button>
            </li>
          );
        })}
      </ul>
    </div>
  );
}

export interface MonthSwitcherProps {
  /** YYYY-MM on screen. */
  month: string;
  /** The months that can be shown, newest first (Overview: this month and the 11 before). */
  options: readonly string[];
  onChange: (month: string) => void;
}

/**
 * The month control in a page header (wireframe 1: ‹ Nov 2026 ▾ ›): arrows step through [options]; the month opens
 * "Show month" with the grid picker. Arrows are off at either end.
 */
export function MonthSwitcher({ month, options, onChange }: MonthSwitcherProps) {
  const [open, setOpen] = useState(false);
  const i = options.indexOf(month);
  const newer = i > 0 ? options[i - 1]! : null;
  const older = i >= 0 && i < options.length - 1 ? options[i + 1]! : null;
  return (
    <div className={styles.switcher}>
      <IconButton
        icon="ChevronLeft"
        outlined
        label={older ? `Previous month, ${monthTitle(older)}` : "Previous month"}
        disabled={!older}
        onClick={() => older && onChange(older)}
      />
      <button type="button" className={styles.current} aria-label={`Month: ${monthTitle(month)}. Change month`} aria-haspopup="dialog" onClick={() => setOpen(true)}>
        <span className="num">{monthShort(month)}</span>
        <Icon name="ChevronDown" size={16} />
      </button>
      <IconButton
        icon="ChevronRight"
        outlined
        label={newer ? `Next month, ${monthTitle(newer)}` : "Next month"}
        disabled={!newer}
        onClick={() => newer && onChange(newer)}
      />
      <Sheet open={open} onOpenChange={setOpen} title="Show month">
        <MonthGridPicker
          selected={month}
          isEnabled={(m) => options.includes(m)}
          onPick={(m) => {
            setOpen(false);
            if (m !== month) onChange(m);
          }}
        />
      </Sheet>
    </div>
  );
}

export interface YearSwitcherProps {
  /** "2026". */
  title: string;
  /** "Previous year, 2025". */
  previousLabel: string;
  nextLabel: string;
  /** null = that arrow is off. */
  onPrevious: (() => void) | null;
  onNext: (() => void) | null;
}

/** [MonthSwitcher] for years (Year in review): ‹ 2026 ›, the year read out when it changes. */
export function YearSwitcher({ title, previousLabel, nextLabel, onPrevious, onNext }: YearSwitcherProps) {
  return (
    <div className={styles.switcher}>
      <IconButton icon="ChevronLeft" outlined label={previousLabel} disabled={!onPrevious} onClick={() => onPrevious?.()} />
      <span className={`${styles.year} num`} aria-live="polite">
        {title}
      </span>
      <IconButton icon="ChevronRight" outlined label={nextLabel} disabled={!onNext} onClick={() => onNext?.()} />
    </div>
  );
}
