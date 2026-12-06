import type { ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import styles from "./Chips.module.css";

/*
 * Status chips, as on Android (Chips.kt): read-only, never a touch target (the row is), always words, never color
 * alone. Needs review = accent-soft + dot; Pending = dashed + clock; Split / labels / Paid from = neutral.
 */

interface StaticChipProps {
  children: ReactNode;
  className: string | undefined;
  icon?: IconName;
  dot?: boolean;
}

function StaticChip({ children, className, icon, dot }: StaticChipProps) {
  return (
    <span className={[styles.chip, className].filter(Boolean).join(" ")}>
      {dot ? <span className={styles.dot} aria-hidden="true" /> : null}
      {icon ? <Icon name={icon} size={14} /> : null}
      <span className={styles.text}>{children}</span>
    </span>
  );
}

/** Category on a transaction row: ground + hairline. Uncategorized: dashed muted border, muted text. */
export function CategoryChip({ name, uncategorized = false }: { name: string; uncategorized?: boolean }) {
  return <StaticChip className={uncategorized ? styles.uncategorized : styles.category}>{name}</StaticChip>;
}

/** "Needs review": accent-soft fill, accent text, filled dot. Not orange. */
export function NeedsReviewChip({ large = false }: { large?: boolean }) {
  return (
    <StaticChip className={`${styles.needsReview} ${large ? styles.large : ""}`} dot>
      Needs review
    </StaticChip>
  );
}

/** "Pending": dashed muted border, clock icon, muted text. Pair with a muted amount. */
export function PendingChip() {
  return (
    <StaticChip className={styles.pending} icon="Clock">
      Pending
    </StaticChip>
  );
}

/**
 * "Suggested" on the rule/bank pick in a picker, or "Suggested: Dining out" on a review-queue row (the category isn't
 * filed until confirmed): neutral and muted, no dot, so it never reads as Needs review or as a filed category.
 */
export function SuggestedChip({ text = "Suggested" }: { text?: string }) {
  return <StaticChip className={styles.suggested}>{text}</StaticChip>;
}

/** "Split · 2". */
export function SplitChip({ parts }: { parts: number }) {
  return (
    <StaticChip className={styles.neutral} icon="Split">
      Split · {parts}
    </StaticChip>
  );
}

/** A label ("Kids") with the tag icon. */
export function LabelChip({ name }: { name: string }) {
  return (
    <StaticChip className={styles.neutral} icon="Tag">
      {name}
    </StaticChip>
  );
}

/** "Paid from Couch": paid from a savings goal (the server's chip text). */
export function PaidFromChip({ text }: { text: string }) {
  return (
    <StaticChip className={styles.neutral} icon="Savings">
      {text}
    </StaticChip>
  );
}

/** "Rolls over" next to a budget's category name. */
export function RollsOverChip() {
  return (
    <StaticChip className={`${styles.suggested} ${styles.compact}`} icon="Sync">
      Rolls over
    </StaticChip>
  );
}

/** A person's role or "You" on Family ("Owner", "You"): neutral, no icon (Android `RoleChip`). */
export function RoleChip({ text }: { text: string }) {
  return <StaticChip className={styles.neutral}>{text}</StaticChip>;
}
