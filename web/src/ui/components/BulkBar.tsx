"use client";

import type { KeyboardEvent, ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { moveFocus } from "./rovingFocus";
import styles from "./BulkBar.module.css";

export interface BulkBarProps {
  /** "3 selected" (also the toolbar's name). */
  count: string;
  /** Muted, after the count and a "·" ("$86.42 · $212.63 · $41.07", or the total "$412.30"). */
  detail?: string | null;
  /** "Select all 214 matching" and the like, after the count. */
  extra?: ReactNode;
  /** The actions (`BulkBarButton`s). */
  children: ReactNode;
  /** Esc anywhere in the bar. */
  onEscape?: () => void;
}

/**
 * Web-only (PLAN §5): the bar that stands in for the filter row while rows are selected (wireframe 3). Inverse surface
 * (the toast's token pair), a `toolbar`: Arrow Left/Right move between its buttons.
 */
export function BulkBar({ count, detail, extra, children, onEscape }: BulkBarProps) {
  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === "Escape" && onEscape && !e.defaultPrevented) {
      e.preventDefault();
      onEscape();
      return;
    }
    if (e.key === "ArrowLeft" || e.key === "ArrowRight") moveFocus(e, "button", "horizontal");
  };
  return (
    <div role="toolbar" aria-label={count} className={styles.bar} onKeyDown={onKeyDown}>
      <div className={styles.summary}>
        <span>
          <span className={styles.count}>{count}</span>
          {detail ? <span className={`${styles.detail} num`}> · {detail}</span> : null}
        </span>
        {extra}
      </div>
      <div className={styles.actions}>{children}</div>
    </div>
  );
}

export interface BulkBarButtonProps {
  children: string;
  onClick: () => void;
  icon?: IconName;
  /** Keyboard hint after the label (a `<Kbd>`). */
  shortcut?: ReactNode;
  /** Borderless ("Clear"). */
  quiet?: boolean;
  /** Borderless in the link color ("Select all 214 matching"), like the toast's Undo. */
  link?: boolean;
  disabled?: boolean;
}

/** A button on the bulk bar's inverse surface. */
export function BulkBarButton({ children, onClick, icon, shortcut, quiet, link, disabled }: BulkBarButtonProps) {
  return (
    <button type="button" className={[styles.button, (quiet || link) && styles.quiet, link && styles.link].filter(Boolean).join(" ")} onClick={onClick} disabled={disabled}>
      {icon ? <Icon name={icon} size={16} /> : null}
      <span>{children}</span>
      {shortcut ? <span className={styles.shortcut}>{shortcut}</span> : null}
    </button>
  );
}
