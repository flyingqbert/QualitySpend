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
  onCheckedChange: (checked: boolean) => void;
  disabled?: boolean;
  /** Keyboard hint after the label ("A"). */
  shortcut?: string;
}

/**
 * Twin of Android's CheckboxRow: an 18px box (32px hit area, 48px on touch) and its label; clicking the label toggles
 * it. A native checkbox, so Space toggles and the state is announced.
 */
export function CheckboxRow({ label, description, checked, onCheckedChange, disabled, shortcut }: CheckboxRowProps) {
  const id = useId();
  return (
    <div className={styles.row}>
      <span className={`${styles.boxWrap} hit`}>
        <input
          id={id}
          type="checkbox"
          className={styles.input}
          checked={checked}
          disabled={disabled}
          onChange={(e) => onCheckedChange(e.target.checked)}
          aria-describedby={description ? `${id}-d` : undefined}
        />
        <span className={styles.box} aria-hidden="true">
          {checked ? <Icon name="Check" size={14} /> : null}
        </span>
      </span>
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
    </div>
  );
}
