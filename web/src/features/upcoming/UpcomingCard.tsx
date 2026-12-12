"use client";

import { UPCOMING, type UpcomingCardModel, type UpcomingRowModel } from "@/display";
import { Button, ButtonLink, NavigationRow, SkeletonBlock } from "@/ui";
import { UPCOMING_WEB } from "./strings";
import styles from "./Upcoming.module.css";

/** A series row (card and page): merchant, subtitle, amount; one accessible name (the shared spoken sentence). */
export function UpcomingRow({ row, onOpen }: { row: UpcomingRowModel; onOpen: (id: string) => void }) {
  return (
    <NavigationRow
      title={row.merchant}
      subtitle={row.subtitle}
      amount={row.amount}
      accessibilityLabel={row.accessibilityText}
      onClick={() => onOpen(row.id)}
    />
  );
}

/**
 * Overview › Upcoming (plan §3.1), after Top categories: "About $2,356 in the next 30 days", then the server's card rows
 * (at most 1 Late, 4 in all). A row opens the series panel; "See all" opens `/upcoming/`. No warning color for Late: the
 * subtitle's first word says it. In a narrow card or at large text the header stacks (the Saving card's pattern) and
 * each amount moves under its subtitle.
 */
export function UpcomingCard({ card, onOpen, onRetry, retrying }: { card: UpcomingCardModel; onOpen: (id: string) => void; onRetry: () => void; retrying: boolean }) {
  return (
    <section className={styles.card} aria-labelledby="overview-upcoming">
      <div className={styles.head}>
        <div className={styles.headText}>
          <h2 id="overview-upcoming" className={styles.cardTitle}>
            {UPCOMING.TITLE}
          </h2>
          {card.total ? <p className={`${styles.caption} num`}>{card.total}</p> : null}
        </div>
        <ButtonLink href="/upcoming/" variant="text" aria-label={UPCOMING.SEE_ALL_LABEL}>
          {UPCOMING.SEE_ALL}
        </ButtonLink>
      </div>
      {card.error ? (
        <div className={styles.error}>
          <p role="status">{card.error}</p>
          <Button variant="text" onClick={onRetry} loading={retrying} aria-label={UPCOMING_WEB.retryA11y} className={styles.pullLeft}>
            {UPCOMING.TRY_AGAIN}
          </Button>
        </div>
      ) : null}
      {card.refetching ? (
        <div role="status" aria-label={UPCOMING_WEB.loading} className={`${styles.placeholder} ${styles.pulse}`}>
          <span className={styles.placeholderText} aria-hidden="true">
            <SkeletonBlock width="8.75rem" height="0.75rem" />
            <SkeletonBlock width="6rem" height="0.625rem" strong={false} />
          </span>
          <SkeletonBlock width="3.5rem" height="0.75rem" />
        </div>
      ) : null}
      {card.rows.length ? (
        <ul className={styles.rows}>
          {card.rows.map((r) => (
            <li key={r.id}>
              <UpcomingRow row={r} onOpen={onOpen} />
            </li>
          ))}
        </ul>
      ) : null}
      {card.emptyText ? <p className={styles.emptyLine}>{card.emptyText}</p> : null}
    </section>
  );
}
