"use client";

import Link from "next/link";
import type { MouseEventHandler, ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { Kbd } from "./Kbd";
import { useLargeText } from "./useSize";
import styles from "./NavigationRow.module.css";

interface NavigationRowBase {
  title: string;
  subtitle?: string;
  icon?: IconName;
  /** In place of [icon]: any leading content (an icon tile). Decorative: give the row an [accessibilityLabel]. */
  leading?: ReactNode;
  /**
   * In place of [subtitle]: any second line (a status line with its icon). With it, large text (root font ≥ 20px)
   * top-aligns the leading content and the chevron on the title's first line, as Android's ExpandableNavigationRow at 1.5×.
   */
  supporting?: ReactNode;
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
         * `aria-controls`); the chevron points down when closed, up when open. The controlled element must stay in the
         * document (`hidden` while closed) so `aria-controls` always points at something.
         */
        expanded?: boolean;
        controls?: string;
      }
  );

/**
 * Twin of Android's NavigationRow: leading icon (or [leading] content), title (+ subtitle, or a [supporting] line),
 * muted trailing value, chevron. A link when it navigates (`href`), a button when it acts. One accessible name, read in
 * visual order ("Rules 3"). With [expanded] it is ExpandableNavigationRow's twin (see the props).
 */
export function NavigationRow(props: NavigationRowProps) {
  const { title, subtitle, icon, leading, supporting, trailing, showChevron = true, accent, destructive, shortcut, className, accessibilityLabel, expanded } = props;
  const trailingIcon = expanded === undefined ? (props.trailingIcon ?? "ChevronRight") : expanded ? "ChevronUp" : "ChevronDown";
  const tone = destructive ? styles.destructive : accent ? styles.accent : undefined;
  // Large text with a supporting line: the leading content and the chevron sit on the title's first line.
  const { probeRef, large } = useLargeText();
  const classes = [styles.row, tone, supporting ? styles.withSupporting : null, supporting && large ? styles.topAligned : null, className]
    .filter(Boolean)
    .join(" ");
  const content = (
    <>
      {supporting ? <span ref={probeRef} className={styles.remProbe} aria-hidden="true" /> : null}
      {leading ? (
        <span className={styles.leading} aria-hidden="true">
          {leading}
        </span>
      ) : icon ? (
        <Icon name={icon} size={20} className={styles.icon} />
      ) : null}
      <span className={styles.text}>
        <span className={styles.title}>{title}</span>
        {supporting ? <span className={styles.supporting}>{supporting}</span> : subtitle ? <span className={styles.subtitle}>{subtitle}</span> : null}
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
      <Link href={props.href} onClick={props.onClick} className={classes} aria-label={accessibilityLabel}>
        {content}
      </Link>
    );
  }
  return (
    <button type="button" onClick={props.onClick} className={classes} aria-label={accessibilityLabel} aria-expanded={expanded} aria-controls={props.controls}>
      {content}
    </button>
  );
}
