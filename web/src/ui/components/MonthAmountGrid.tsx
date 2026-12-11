import Link from "next/link";
import { SkeletonBlock } from "./Skeleton";
import styles from "./MonthAmountGrid.module.css";

export interface MonthAmountCard {
  /** "2026-11" (the key). */
  month: string;
  /** "November". */
  name: string;
  /** "$2,219"; null for a month that hasn't started. */
  amount: string | null;
  /** "so far". */
  note: string | null;
  /** The card's one accessible name, with the exact amount. */
  accessibilityText: string;
  /** Where the card goes; null = it can't be opened. */
  href: string | null;
}

/**
 * Twin of Android's MonthAmountGrid: a year as neutral month cards, two to four a row (fewer at a large text size, so
 * nothing clips). Each opens its month; one that hasn't started is muted on the ground color, without a link.
 */
export function MonthAmountGrid({ label, months }: { label: string; months: readonly MonthAmountCard[] }) {
  return (
    <div className={styles.container}>
      <ul className={styles.grid} aria-label={label}>
        {months.map((m) => (
          <li key={m.month}>
            {m.href ? (
              <Link href={m.href} className={`${styles.card} ${styles.link}`} aria-label={m.accessibilityText}>
                <CardText m={m} />
              </Link>
            ) : (
              <div className={`${styles.card} ${styles.off}`}>
                <span className="visually-hidden">{m.accessibilityText}</span>
                <CardText m={m} />
              </div>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}

function CardText({ m }: { m: MonthAmountCard }) {
  return (
    <span className={styles.text} aria-hidden="true">
      <span className={styles.name}>{m.name}</span>
      {m.amount ? <span className={`${styles.amount} num`}>{m.amount}</span> : null}
      {m.note ? <span className={styles.note}>{m.note}</span> : null}
    </span>
  );
}

/** [MonthAmountGrid] while it loads (decorative; the caller labels the whole skeleton). */
export function MonthAmountGridSkeleton() {
  return (
    <div className={styles.container} aria-hidden="true">
      <div className={styles.grid}>
        {Array.from({ length: 12 }, (_, i) => (
          <div key={i} className={`${styles.card} ${styles.skeleton}`}>
            <SkeletonBlock width={i % 2 === 0 ? "3.5rem" : "2.75rem"} height="0.625rem" strong={false} />
            <SkeletonBlock width="4rem" height="0.75rem" />
          </div>
        ))}
      </div>
    </div>
  );
}
