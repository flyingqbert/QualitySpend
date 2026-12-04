"use client";

import type { ReactNode } from "react";
import { IconButton } from "./IconButton";
import styles from "./CaptionStepper.module.css";

export interface CaptionStepperProps {
  /** The caption (the caller's own element: its live region or aria-hidden choice stays with it). */
  caption: ReactNode;
  onPrev: () => void;
  onNext: () => void;
  /** "Previous month", "Previous category". */
  prevLabel: string;
  nextLabel: string;
  prevDisabled?: boolean;
  nextDisabled?: boolean;
}

/**
 * A caption with ‹ › steppers, for picking from a chart whose marks are narrower than a finger (Bills' months, the
 * spending bar's pieces). Touch only: the buttons are 48px IconButtons shown under `(pointer: coarse)` and
 * `display: none` otherwise (a mouse points at the mark; a keyboard has the chart's own keys), so they're out of the
 * accessibility tree and the tab order on a fine pointer. The caption centers between them on touch.
 */
export function CaptionStepper({ caption, onPrev, onNext, prevLabel, nextLabel, prevDisabled = false, nextDisabled = false }: CaptionStepperProps) {
  return (
    <div className={styles.row}>
      <IconButton icon="ChevronLeft" label={prevLabel} className={styles.step} disabled={prevDisabled} onClick={onPrev} />
      <div className={styles.caption}>{caption}</div>
      <IconButton icon="ChevronRight" label={nextLabel} className={styles.step} disabled={nextDisabled} onClick={onNext} />
    </div>
  );
}
