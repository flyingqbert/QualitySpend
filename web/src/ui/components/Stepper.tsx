"use client";

import { IconButton } from "./IconButton";
import styles from "./Stepper.module.css";

export interface StepperProps {
  /** What's stepped ("Age"): the buttons say "Decrease Age" / "Increase Age". */
  label: string;
  /** As shown ("60", "40 yrs"). */
  value: string;
  /** As read ("60 years old"). */
  valueDescription: string;
  canDecrease: boolean;
  canIncrease: boolean;
  onStep: (delta: -1 | 1) => void;
}

/** Twin of QsStepper: − value +, 48px buttons; the value is announced politely when it changes. */
export function Stepper({ label, value, valueDescription, canDecrease, canIncrease, onStep }: StepperProps) {
  return (
    <div className={styles.stepper} role="group" aria-label={label}>
      <IconButton icon="Minus" label={`Decrease ${label}`} outlined disabled={!canDecrease} onClick={() => onStep(-1)} className={styles.button} />
      <span className={`${styles.value} num`}>
        <span aria-hidden="true">{value}</span>
        <span className="visually-hidden" aria-live="polite">
          {valueDescription}
        </span>
      </span>
      <IconButton icon="Plus" label={`Increase ${label}`} outlined disabled={!canIncrease} onClick={() => onStep(1)} className={styles.button} />
    </div>
  );
}
