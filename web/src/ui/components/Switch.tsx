"use client";

import * as RadixSwitch from "@radix-ui/react-switch";
import { useId } from "react";
import styles from "./Switch.module.css";

export interface SwitchProps {
  checked: boolean;
  onCheckedChange: (checked: boolean) => void;
  disabled?: boolean;
  /** Required when the switch has no visible label (use LabeledSwitch otherwise). */
  "aria-label"?: string;
  "aria-labelledby"?: string;
  "aria-describedby"?: string;
  id?: string;
}

/** A Radix switch (role="switch", Space toggles) in the QualitySpend palette: accent when on, muted outline off. */
export function Switch({ checked, onCheckedChange, disabled, ...aria }: SwitchProps) {
  return (
    <RadixSwitch.Root className={`${styles.root} hit`} checked={checked} onCheckedChange={onCheckedChange} disabled={disabled} {...aria}>
      <RadixSwitch.Thumb className={styles.thumb} />
    </RadixSwitch.Root>
  );
}

export interface LabeledSwitchProps {
  label: string;
  description?: string;
  checked: boolean;
  onCheckedChange: (checked: boolean) => void;
  disabled?: boolean;
}

/** Twin of QsLabeledSwitch: the label (and helper line) and the switch; clicking the label toggles it. */
export function LabeledSwitch({ label, description, checked, onCheckedChange, disabled }: LabeledSwitchProps) {
  const id = useId();
  return (
    <div className={styles.row}>
      <label htmlFor={id} className={styles.text}>
        <span id={`${id}-l`} className={styles.label}>
          {label}
        </span>
        {description ? (
          <span id={`${id}-d`} className={styles.description}>
            {description}
          </span>
        ) : null}
      </label>
      <Switch
        id={id}
        checked={checked}
        onCheckedChange={onCheckedChange}
        disabled={disabled}
        aria-labelledby={`${id}-l`}
        aria-describedby={description ? `${id}-d` : undefined} />
    </div>
  );
}
