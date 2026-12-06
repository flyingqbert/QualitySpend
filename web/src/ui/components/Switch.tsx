"use client";

import * as RadixSwitch from "@radix-ui/react-switch";
import { useId } from "react";
import { Icon, type IconName } from "../icons/Icon";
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
  /** Screen readers: a fuller name than the visible label ("Show Checking ••0000 in QualitySpend"). */
  accessibilityLabel?: string;
  /** A visible line under the description saying why it's disabled ("Keep at least one account shown"). */
  note?: string;
  /** A leading icon, lined up with NavigationRow icons when the switch sits in a ListCard ("Hide balances"). */
  icon?: IconName;
  /** Row padding when it sits in a ListCard. */
  className?: string;
}

/** Twin of QsLabeledSwitch: the label (and helper line) and the switch; clicking the label toggles it. */
export function LabeledSwitch({ label, description, checked, onCheckedChange, disabled, accessibilityLabel, note, icon, className }: LabeledSwitchProps) {
  const id = useId();
  const describedBy = [description && `${id}-d`, note && `${id}-n`].filter(Boolean).join(" ") || undefined;
  return (
    <div className={[styles.row, className].filter(Boolean).join(" ")}>
      {icon ? <Icon name={icon} size={20} className={styles.icon} /> : null}
      <label htmlFor={id} className={styles.text}>
        <span id={`${id}-l`} className={styles.label}>
          {label}
        </span>
        {description ? (
          <span id={`${id}-d`} className={styles.description}>
            {description}
          </span>
        ) : null}
        {note ? (
          <span id={`${id}-n`} className={styles.note}>
            <Icon name="Lock" size={14} className={styles.noteIcon} />
            {note}
          </span>
        ) : null}
      </label>
      <Switch
        id={id}
        checked={checked}
        onCheckedChange={onCheckedChange}
        disabled={disabled}
        {...(accessibilityLabel ? { "aria-label": accessibilityLabel } : { "aria-labelledby": `${id}-l` })}
        aria-describedby={describedBy} />
    </div>
  );
}
