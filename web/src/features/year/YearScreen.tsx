"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useState } from "react";
import { useSpendingYear } from "@/data/overview";
import { localToday } from "@/data/today";
import { YEAR_REVIEW, yearReview, yearSwitcher } from "@/display";
import { BackLink, PageHeader } from "@/shell/AppShell";
import { Card, ErrorState, InlineErrorBanner, MonthAmountGrid, MonthAmountGridSkeleton, SkeletonBlock, YearSwitcher } from "@/ui";
import { FIRST_YEAR, overviewHref, overviewMonth } from "../overview/month";
import { SpentCard } from "../spent/SpentCard";
import { yearHref } from "./yearHref";
import styles from "./YearScreen.module.css";

/** `?year=`: a year up to this one; anything else is this year. */
export function shownYear(param: string | null, thisYear: number): number {
  const year = param && /^\d{4}$/.test(param) ? Number(param) : thisYear;
  return year >= FIRST_YEAR && year <= thisYear ? year : thisYear;
}

/**
 * Year in review (`/year/?year=`, Android `feature/yearreview`), from Overview's calendar button: the year's total, then
 * a card per month, each opening Overview on it. `?month=` is the month Overview was on, for the way back.
 */
export function YearScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const today = localToday();
  const thisMonth = today.slice(0, 7);
  const year = shownYear(params.get("year"), Number(today.slice(0, 4)));
  const from = overviewMonth(params.get("month"), thisMonth);

  const query = useSpendingYear(year);
  // The first year with spending, from whichever year loaded last: it keeps the arrow back on while the next one loads.
  const [firstYear, setFirstYear] = useState<number | null>(null);
  const known = query.data?.firstYear ?? firstYear;
  if (known !== firstYear) setFirstYear(known);
  const switcher = yearSwitcher(year, known, today);
  const show = (y: number | null) => (y === null ? null : () => router.push(yearHref(y, from, thisMonth), { scroll: false }));

  const review = query.data ? yearReview(query.data, today) : null;
  return (
    <>
      <PageHeader
        title={YEAR_REVIEW.title}
        actions={
          <>
            <BackLink href={overviewHref(from, thisMonth)}>{YEAR_REVIEW.backLabel}</BackLink>
            <YearSwitcher title={switcher.title} previousLabel={switcher.previousLabel} nextLabel={switcher.nextLabel} onPrevious={show(switcher.previousYear)} onNext={show(switcher.nextYear)} />
          </>
        }
      />
      {review ? (
        <div className={styles.page}>
          {query.error ? <InlineErrorBanner message={query.error.readMessage} onRetry={() => void query.refetch()} /> : null}
          <SpentCard id="year-total" heading={review.heading} amount={review.total} caption={review.emptyText} />
          <MonthAmountGrid label={YEAR_REVIEW.title} months={review.months.map((m) => ({ ...m, href: m.canOpen ? overviewHref(m.month, thisMonth) : null }))} />
        </div>
      ) : query.error ? (
        <ErrorState message={query.error.readMessage} onRetry={() => void query.refetch()} retrying={query.isFetching} />
      ) : (
        <div role="status" aria-label={YEAR_REVIEW.loadingLabel} className={`${styles.page} ${styles.pulse}`}>
          <Card className={styles.totalSkeleton}>
            <SkeletonBlock width="7.5rem" height="0.75rem" />
            <SkeletonBlock width="11rem" height="2rem" shape="control" />
          </Card>
          <MonthAmountGridSkeleton />
        </div>
      )}
    </>
  );
}
