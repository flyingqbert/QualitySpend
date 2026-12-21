"use client";

import { useLayoutEffect, useRef, type ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { SuggestedChip } from "./Chips";
import { Kbd } from "./Kbd";
import { moveFocus } from "./rovingFocus";
import styles from "./OptionRow.module.css";

export interface OptionRowProps {
  title: string;
  selected: boolean;
  /** Picking commits right away (no Done button, PLAN §2). */
  onSelect: () => void;
  /** The rule/bank pick: a neutral "Suggested" chip, not a selection. */
  suggested?: boolean;
  subtitle?: string;
  /** Action options ("New category"): accent icon and title. */
  icon?: IconName;
  /** Digit hint ("1"). */
  shortcut?: string;
  /** Can't be picked, and why, with a lock ("In use"). Arrow keys still reach it, so it can be read. */
  unavailable?: string;
  /** Screen readers: a name in place of the row's texts ("Bill: Phone, in use, fills in Phone"). */
  accessibilityLabel?: string;
}

/** Twin of Android's OptionRow: one option in a pick-one list; accent check + bold title when selected. */
export function OptionRow({ title, selected, onSelect, suggested, subtitle, icon, shortcut, unavailable, accessibilityLabel }: OptionRowProps) {
  return (
    <button
      type="button"
      role="radio"
      aria-checked={selected}
      aria-disabled={unavailable ? true : undefined}
      aria-label={accessibilityLabel}
      data-option=""
      onClick={unavailable ? undefined : onSelect}
      className={[styles.row, selected && styles.selected, icon && styles.action, unavailable && styles.unavailable].filter(Boolean).join(" ")}
    >
      {icon ? <Icon name={icon} size={20} /> : null}
      <span className={styles.text}>
        <span className={styles.title}>{title}</span>
        {subtitle ? <span className={styles.subtitle}>{subtitle}</span> : null}
      </span>
      <span className={styles.end}>
        {suggested ? <SuggestedChip /> : null}
        {shortcut ? <Kbd>{shortcut}</Kbd> : null}
        {unavailable ? (
          <span className={styles.why}>
            <Icon name="Lock" size={16} />
            {unavailable}
          </span>
        ) : (
          <span className={styles.check}>{selected ? <Icon name="Check" size={20} /> : null}</span>
        )}
      </span>
    </button>
  );
}

export interface OptionGroupProps {
  /** The group's accessible name ("Category"). */
  label: string;
  children: ReactNode;
  className?: string;
}

/**
 * A radiogroup of OptionRows inside a list card: one tab stop (the selected option, else the first), arrows move
 * between options, Space/Enter picks.
 */
export function OptionGroup({ label, children, className }: OptionGroupProps) {
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const options = Array.from(ref.current?.querySelectorAll<HTMLElement>("[data-option]") ?? []);
    const active = options.find((o) => o.getAttribute("aria-checked") === "true") ?? options.find((o) => o.getAttribute("aria-disabled") !== "true") ?? options[0];
    for (const o of options) o.tabIndex = o === active ? 0 : -1;
  });
  return (
    <div
      ref={ref}
      role="radiogroup"
      aria-label={label}
      className={[styles.group, className].filter(Boolean).join(" ")}
      onKeyDown={(e) => moveFocus(e, "[data-option]", "vertical")}
    >
      {children}
    </div>
  );
}
