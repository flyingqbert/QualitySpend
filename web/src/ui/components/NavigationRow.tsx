"use client";

import type { MouseEventHandler } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { Kbd } from "./Kbd";
import styles from "./NavigationRow.module.css";

interface NavigationRowBase {
  title: string;
  subtitle?: string;
  icon?: IconName;
  /** Muted value at the end ("3", "System"). */
  trailing?: string;
  showChevron?: boolean;
  trailingIcon?: IconName;
  /** Action rows ("New category"): accent icon and title. */
  accent?: boolean;
  /** Irreversible actions ("Delete account"): danger icon and title. Wins over accent. */
  destructive?: boolean;
  /** Keyboard hint before the chevron ("M"). */
  shortcut?: string;
  className?: string;
  /** Screen readers: a name in place of title + subtitle (a masked subtitle: "Balance today, hidden"). */
  accessibilityLabel?: string;
}

export type NavigationRowProps = NavigationRowBase &
  (
    | { href: string; onClick?: MouseEventHandler<HTMLAnchorElement>; expanded?: undefined; controls?: undefined }
    | {
        href?: undefined;
        onClick: MouseEventHandler<HTMLButtonElement>;
        /**
         * Twin of ExpandableNavigationRow: the row opens and closes the element [controls] names (`aria-expanded`,
         * `aria-controls`); the chevron points down when closed, up when open.
         */
        expanded?: boolean;
        controls?: string;
      }
  );

/**
 * Twin of Android's NavigationRow: leading icon, title (+ subtitle), muted trailing value, chevron. A link when it
 * navigates (`href`), a button when it acts. One accessible name, read in visual order ("Rules 3").
 */
export function NavigationRow(props: NavigationRowProps) {
  const { title, subtitle, icon, trailing, showChevron = true, accent, destructive, shortcut, className, accessibilityLabel, expanded } = props;
  const trailingIcon = expanded === undefined ? (props.trailingIcon ?? "ChevronRight") : expanded ? "ChevronUp" : "ChevronDown";
  const tone = destructive ? styles.destructive : accent ? styles.accent : undefined;
  const classes = [styles.row, tone, className].filter(Boolean).join(" ");
  const content = (
    <>
      {icon ? <Icon name={icon} size={20} className={styles.icon} /> : null}
      <span className={styles.text}>
        <span className={styles.title}>{title}</span>
        {subtitle ? <span className={styles.subtitle}>{subtitle}</span> : null}
      </span>
      {trailing || showChevron || shortcut ? (
        <span className={styles.end}>
          {trailing ? <span className={styles.trailing}>{trailing}</span> : null}
          {shortcut ? <Kbd>{shortcut}</Kbd> : null}
          {showChevron ? <Icon name={trailingIcon} size={18} className={styles.chevron} /> : null}
        </span>
      ) : null}
    </>
  );
  if (props.href !== undefined) {
    return (
      <a href={props.href} onClick={props.onClick} className={classes} aria-label={accessibilityLabel}>
        {content}
      </a>
    );
  }
  return (
    <button type="button" onClick={props.onClick} className={classes} aria-label={accessibilityLabel} aria-expanded={expanded} aria-controls={props.controls}>
      {content}
    </button>
  );
}
