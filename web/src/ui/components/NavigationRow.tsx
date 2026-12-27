"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type MouseEventHandler, type ReactNode } from "react";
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
  /** Muted value at the end ("3", "System"). Never money: use [amount]. */
  trailing?: string;
  /**
   * At large text (root font ≥ 20px) [trailing] moves to its own line under the subtitle (caption, muted) and the
   * chevron stays on the title's first line; inline otherwise. Twin of Android's `NavigationRow(stackTrailing = true)`
   * (a balance alert's "90%", "Below $2,500").
   */
  stackTrailing?: boolean;
  /**
   * Money the row is about ("$15.49", "about $84"; Upcoming's rows): ink and tabular like a transaction's amount,
   * before the chevron. At large text (root font ≥ 20px) it moves under the subtitle, so the title keeps the width.
   * Twin of Android's `NavigationRow(amount)`.
   */
  amount?: string;
  showChevron?: boolean;
  trailingIcon?: IconName;
  /** Action rows ("New category"): accent icon and title. */
  accent?: boolean;
  /** Irreversible actions ("Delete account"): danger icon and title. Wins over accent. */
  destructive?: boolean;
  /** The title is a word or so: a long [trailing] may take the rest of the line before it goes under it. */
  shortTitle?: boolean;
  /** Keyboard hint before the chevron ("M"). */
  shortcut?: string;
  className?: string;
  /** Screen readers: a name in place of title + subtitle (a masked subtitle: "Balance today, hidden"). */
  accessibilityLabel?: string;
}

export type NavigationRowProps = NavigationRowBase &
  (
    | { href: string; onClick?: MouseEventHandler<HTMLAnchorElement>; expanded?: undefined; controls?: undefined; heading?: undefined }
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
        /**
         * With [expanded]: a group heading inside a card (Accounts' "Cards and loans"), never the card's title. Wraps the
         * button in `<hN>` (WAI-ARIA accordion), draws the title in Space Grotesk 600 at 14 with space above, and at
         * large text moves [trailing] under the title. Twin of ExpandableNavigationRow(groupHeading = true).
         */
        heading?: 2 | 3 | 4 | 5 | 6;
      }
  );

/**
 * Twin of Android's NavigationRow: leading icon (or [leading] content), title (+ subtitle, or a [supporting] line),
 * muted trailing value, chevron. A link when it navigates (`href`), a button when it acts. One accessible name, read in
 * visual order ("Rules 3"). With [expanded] it is ExpandableNavigationRow's twin (see the props).
 */
export function NavigationRow(props: NavigationRowProps) {
  const { title, subtitle, icon, leading, supporting, trailing, amount, showChevron = true, accent, destructive, shortcut, shortTitle, className, accessibilityLabel, expanded } = props;
  const trailingIcon = expanded === undefined ? (props.trailingIcon ?? "ChevronRight") : expanded ? "ChevronUp" : "ChevronDown";
  const tone = destructive ? styles.destructive : accent ? styles.accent : undefined;
  // A group heading only when it expands (an accordion header); otherwise the prop is ignored.
  const heading = expanded !== undefined ? props.heading : undefined;
  // Large text with a supporting line: the leading content and the chevron sit on the title's first line.
  // A group heading at large text: its trailing count moves under the title, the chevron stays on line 1.
  const { probeRef, large } = useLargeText();
  const stackable = props.stackTrailing === true && heading === undefined;
  const probe = Boolean(supporting) || heading !== undefined || amount !== undefined || stackable;
  const stackTrailing = (heading !== undefined || stackable) && large && Boolean(trailing);
  const stackAmount = amount !== undefined && large;
  const { titleRef, wraps } = useTitleWraps(heading !== undefined);
  const classes = [
    styles.row,
    tone,
    shortTitle ? styles.shortTitle : null,
    supporting ? styles.withSupporting : null,
    amount !== undefined ? styles.withAmount : null,
    stackable ? styles.stackable : null,
    heading !== undefined ? styles.groupHeading : null,
    (supporting || stackTrailing) && large ? styles.topAligned : null,
    stackTrailing || wraps ? styles.padEnd : null,
    className,
  ]
    .filter(Boolean)
    .join(" ");
  const content = (
    <>
      {probe ? <span ref={probeRef} className={styles.remProbe} aria-hidden="true" /> : null}
      {leading ? (
        <span className={styles.leading} aria-hidden="true">
          {leading}
        </span>
      ) : icon ? (
        <Icon name={icon} size={20} className={styles.icon} />
      ) : null}
      <span className={styles.text}>
        <span ref={titleRef} className={styles.title}>
          {title}
        </span>
        {supporting ? <span className={styles.supporting}>{supporting}</span> : subtitle ? <span className={styles.subtitle}>{subtitle}</span> : null}
        {stackTrailing ? <span className={styles.trailing}>{trailing}</span> : null}
        {stackAmount ? <span className={`${styles.amount} ${styles.amountStacked} num`}>{amount}</span> : null}
      </span>
      {(trailing && !stackTrailing) || (amount !== undefined && !stackAmount) || showChevron || shortcut ? (
        <span className={styles.end}>
          {trailing && !stackTrailing ? <span className={styles.trailing}>{trailing}</span> : null}
          {amount !== undefined && !stackAmount ? <span className={`${styles.amount} num`}>{amount}</span> : null}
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
  const button = (
    <button type="button" onClick={props.onClick} className={classes} aria-label={accessibilityLabel} aria-expanded={expanded} aria-controls={props.controls}>
      {content}
    </button>
  );
  if (heading === undefined) return button;
  const H = `h${heading}` as const;
  return <H className={styles.headingWrap}>{button}</H>;
}

/** A group heading's title that wraps (a narrow card) gets bottom padding, as Android's groupHeading does. */
function useTitleWraps(enabled: boolean) {
  const titleRef = useRef<HTMLSpanElement>(null);
  const [wraps, setWraps] = useState(false);
  useEffect(() => {
    const el = titleRef.current;
    if (!enabled || !el) return;
    const read = () => {
      const line = parseFloat(getComputedStyle(el).lineHeight);
      setWraps(line > 0 && el.getBoundingClientRect().height > line * 1.5);
    };
    read();
    if (typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(read);
    ro.observe(el);
    return () => ro.disconnect();
  }, [enabled]);
  return { titleRef, wraps };
}
