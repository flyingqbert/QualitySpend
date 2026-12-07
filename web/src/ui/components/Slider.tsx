"use client";

import { useEffect, useId, useRef } from "react";
import styles from "./Slider.module.css";

export interface SliderProps {
  label: string;
  value: number;
  min: number;
  max: number;
  step: number;
  /** The value as shown next to the label ("7%"). */
  valueText: string;
  /** Muted words after the value ("of 15%"). */
  valueNote?: string;
  /** What assistive tech reads for the value ("7% a year"). */
  accessibleValue: string;
  /** Every move (dragging, each arrow key). */
  onValueChange: (value: number) => void;
  /** Under the track at each end ("0%", "12%"); they drop with large text (the value says it), as Android. */
  startLabel?: string;
  endLabel?: string;
  /** The value let go (pointer up, or a key press): Android's `onValueChangeFinished`. */
  onCommit: (value: number) => void;
}

/**
 * Twin of QsSlider: label and value on one row, a 4px hairline track with the accent fill and a 20px thumb, on a 48px
 * tall native range input (keyboard: arrows, Page Up/Down, Home/End). No gradients: the fill is its own bar.
 */
export function Slider({ label, value, min, max, step, valueText, valueNote, accessibleValue, startLabel, endLabel, onValueChange, onCommit }: SliderProps) {
  const id = useId();
  const ref = useRef<HTMLInputElement>(null);
  const commit = useRef(onCommit);
  commit.current = onCommit;
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    // The native `change` event fires once a drag is let go (and per key press); React's onChange is every move.
    const h = () => commit.current(Number(el.value));
    el.addEventListener("change", h);
    return () => el.removeEventListener("change", h);
  }, []);
  const fill = max > min ? ((value - min) / (max - min)) * 100 : 0;
  return (
    <div className={[styles.slider, startLabel || endLabel ? styles.withEnds : null].filter(Boolean).join(" ")}>
      <div className={styles.head}>
        <label htmlFor={id} className={styles.label}>
          {label}
        </label>
        <span className={`${styles.value} num`} aria-hidden="true">
          <strong>{valueText}</strong>
          {valueNote ? <span className={styles.note}> {valueNote}</span> : null}
        </span>
      </div>
      <div className={styles.control}>
        <span className={styles.track} aria-hidden="true">
          <span className={styles.fill} style={{ width: `${fill}%` }} />
        </span>
        <input
          ref={ref}
          id={id}
          type="range"
          className={styles.input}
          min={min}
          max={max}
          step={step}
          value={value}
          aria-valuetext={accessibleValue}
          onChange={(e) => onValueChange(Number(e.target.value))}
        />
      </div>
      {startLabel || endLabel ? (
        <div className={styles.ends} aria-hidden="true">
          <span>{startLabel}</span>
          <span>{endLabel}</span>
        </div>
      ) : null}
    </div>
  );
}
