"use client";

import { useLayoutEffect, useRef } from "react";
import { Icon } from "../icons/Icon";
import styles from "./CheckboxRow.module.css";

export interface CheckboxProps {
  /** The accessible name ("Select Chipotle, $23.85"); there's no visible label. */
  label: string;
  checked: boolean;
  /** Some but not all (a header box over a partly selected list). */
  indeterminate?: boolean;
  /** [shift]: Shift was held (shift-click extends a range). */
  onCheckedChange: (checked: boolean, shift: boolean) => void;
  className?: string;
}

/**
 * CheckboxRow's box on its own, for row selection (bulk): a native checkbox, so Space toggles and the state is
 * announced. Clicks on it never reach the row it sits in (they don't open the row).
 */
export function Checkbox({ label, checked, indeterminate = false, onCheckedChange, className }: CheckboxProps) {
  const input = useRef<HTMLInputElement>(null);
  useLayoutEffect(() => {
    if (input.current) input.current.indeterminate = indeterminate;
  }, [indeterminate]);
  return (
    <span className={[styles.boxWrap, styles.bare, "hit", className].filter(Boolean).join(" ")} onClick={(e) => e.stopPropagation()}>
      <input
        ref={input}
        type="checkbox"
        className={styles.input}
        aria-label={label}
        checked={checked}
        onChange={(e) => onCheckedChange(e.target.checked, (e.nativeEvent as MouseEvent).shiftKey === true)}
      />
      <span className={styles.box} aria-hidden="true">
        {checked ? <Icon name="Check" size={14} /> : indeterminate ? <span className={styles.dash} /> : null}
      </span>
    </span>
  );
}
