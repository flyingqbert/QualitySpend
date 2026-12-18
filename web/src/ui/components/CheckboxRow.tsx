"use client";

import { useId } from "react";
import { Icon } from "../icons/Icon";
import { Kbd } from "./Kbd";
import styles from "./CheckboxRow.module.css";

export interface CheckboxRowProps {
  label: string;
  /** Helper line under the label ("Creates a rule for future purchases."). */
  description?: string;
  checked: boolean;
  /** Absent: a plain, read-only row (no box): what a family member sees. */
  onCheckedChange?: (checked: boolean) => void;
  disabled?: boolean;
  /** Keyboard hint after the label ("A"). */
  shortcut?: string;
  /** A right-aligned tabular amount ("$612,400.12"); it moves under the text when large text doesn't fit it. */
  amount?: string | null;
  /** In a ListCard: the card's side padding. */
  inCard?: boolean;
  /** Replaces the label + description as the accessible name ("401(k) ••3318, Fidelity, $612,400.12, counted for Kelly"). */
  accessibilityLabel?: string;
}

/**
 * Twin of Android's CheckboxRow: an 18px box (32px hit area, 48px on touch) and its label; clicking the label toggles
 * it. A native checkbox, so Space toggles and the state is announced.
 */
export function CheckboxRow({ label, description, checked, onCheckedChange, disabled, shortcut, amount, inCard, accessibilityLabel }: CheckboxRowProps) {
  const id = useId();
  const rowClass = [styles.row, inCard && styles.inCard].filter(Boolean).join(" ");
  if (!onCheckedChange) {
    // Read-only: one sentence for screen readers, the same layout without the box.
    return (
      <div className={rowClass}>
        {accessibilityLabel ? <span className="visually-hidden">{accessibilityLabel}</span> : null}
        <span className={styles.body} aria-hidden={accessibilityLabel ? true : undefined}>
          <span className={styles.text}>
            <span className={styles.label}>{label}</span>
            {description ? <span className={styles.description}>{description}</span> : null}
          </span>
          {amount ? <span className={`${styles.amount} num`}>{amount}</span> : null}
        </span>
      </div>
    );
  }
  return (
    <div className={rowClass}>
      <span className={`${styles.boxWrap} hit`}>
        <input
          id={id}
          type="checkbox"
          className={styles.input}
          checked={checked}
          disabled={disabled}
          onChange={(e) => onCheckedChange(e.target.checked)}
          aria-label={accessibilityLabel}
          aria-describedby={description && !accessibilityLabel ? `${id}-d` : undefined}
        />
        <span className={styles.box} aria-hidden="true">
          {checked ? <Icon name="Check" size={14} /> : null}
        </span>
      </span>
      <span className={styles.body}>
      <span className={styles.text}>
        <label htmlFor={id} className={styles.label}>
          {label}
          {shortcut ? (
            <>
              {" "}
              <Kbd>{shortcut}</Kbd>
            </>
          ) : null}
        </label>
        {description ? (
          <span id={`${id}-d`} className={styles.description}>
            {description}
          </span>
        ) : null}
      </span>
      {amount ? (
        <label htmlFor={id} className={`${styles.amount} num`} aria-hidden={accessibilityLabel ? true : undefined}>
          {amount}
        </label>
      ) : null}
      </span>
    </div>
  );
}
