"use client";

import { moveFocus } from "./rovingFocus";
import styles from "./SegmentedControl.module.css";

export interface SegmentedControlProps {
  /** The group's accessible name ("Budgets view"). */
  label: string;
  options: readonly string[];
  selectedIndex: number;
  onSelect: (index: number) => void;
  /** ids of the panels each option shows, when there are any. */
  controls?: readonly string[];
  className?: string;
}

/**
 * Twin of QsSegmentedControl: two or three views of one screen. Hairline pill track; the selected segment is
 * accent-soft with accent text. A tab list: one tab stop, arrows move and select (selection follows focus).
 */
export function SegmentedControl({ label, options, selectedIndex, onSelect, controls, className }: SegmentedControlProps) {
  return (
    <div
      role="tablist"
      aria-label={label}
      className={[styles.track, className].filter(Boolean).join(" ")}
      style={{ gridTemplateColumns: `repeat(${options.length}, minmax(0, 1fr))` }}
      onKeyDown={(e) => {
        const target = moveFocus(e, "[role=tab]", "horizontal");
        const index = Number(target?.dataset.index);
        if (target && !Number.isNaN(index)) onSelect(index);
      }}
    >
      {options.map((option, i) => {
        const selected = i === selectedIndex;
        return (
          <button
            key={option}
            type="button"
            role="tab"
            data-index={i}
            aria-selected={selected}
            aria-controls={controls?.[i]}
            tabIndex={selected ? 0 : -1}
            className={[styles.segment, selected && styles.selected].filter(Boolean).join(" ")}
            onClick={() => onSelect(i)}
          >
            {option}
          </button>
        );
      })}
    </div>
  );
}
