"use client";

import { forwardRef } from "react";
import { Icon, type IconName } from "../icons/Icon";
import styles from "./FilterChip.module.css";

export interface FilterChipProps {
  label: string;
  /** On: accent fill. For a toggle this is also `aria-pressed`; a menu chip says its value in [label] instead. */
  selected: boolean;
  onClick: () => void;
  /** Opens a picker (chevron, `aria-haspopup="dialog"`) instead of toggling. */
  menu?: boolean;
  icon?: IconName;
}

/** Twin of Android's filter chips (Transactions): pill, hairline; on = accent fill with on-accent text. */
export const FilterChip = forwardRef<HTMLButtonElement, FilterChipProps>(function FilterChip({ label, selected, onClick, menu, icon }, ref) {
  return (
    <button
      ref={ref}
      type="button"
      className={[styles.chip, selected && styles.on, "hit"].filter(Boolean).join(" ")}
      aria-pressed={menu ? undefined : selected}
      aria-haspopup={menu ? "dialog" : undefined}
      onClick={onClick}
    >
      {icon ? <Icon name={icon} size={16} /> : null}
      <span className={styles.text}>{label}</span>
      {menu ? <Icon name="ChevronDown" size={16} /> : null}
    </button>
  );
});
