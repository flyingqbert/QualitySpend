"use client";

import { useId, useState } from "react";
import { useSyncAll } from "@/data/overview";
import { useUpcoming } from "@/data/upcoming";
import { overviewSyncOutcome, UPCOMING, upcomingScreen, type UpcomingScreenModel } from "@/display";
import { BackLink, PageHeader } from "@/shell/AppShell";
import { Button, EmptyState, ErrorState, IconButton, InfoNote, InlineErrorBanner, ListCard, NavigationRow, SkeletonList, useMediaQuery, useToast } from "@/ui";
import { OVERVIEW } from "../overview/strings";
import { UpcomingRow } from "./UpcomingCard";
import { UpcomingSeriesSheet, useUpcomingSeries } from "./UpcomingSheet";
import { UPCOMING_WEB } from "./strings";
import styles from "./Upcoming.module.css";

/**
 * Upcoming (plan §3.2; Android `UpcomingScreen`), from Overview's "See all": Late, Next 30 days (with its total), Later,
 * Date unknown, then the hidden merchants and where the list comes from. Empty sections are left out. One column (720px
 * at most); a row opens the series panel. Sync now stands in for Android's pull to refresh. The list refetches on focus
 * and when the local date moves past the list's (`useUpcoming`); until then a stale list reads absolute dates, no total.
 */
export function UpcomingScreen() {
  const { query, today } = useUpcoming();
  const series = useUpcomingSeries(query.data);
  const sync = useSyncAll();
  const toast = useToast();
  // Phones: Sync now is an icon button, so it stays on Back's line even at large text.
  const phone = useMediaQuery("(max-width: 639px)");
  const model = upcomingScreen({ value: query.data, readError: query.error?.readMessage ?? null }, today);

  const runSync = () =>
    sync.mutate(undefined, {
      onSuccess: (o) => toast.show({ message: overviewSyncOutcome(o) }),
      onError: (e) => toast.show({ message: e.readMessage }),
    });

  return (
    <>
      <PageHeader
        title={UPCOMING.TITLE}
        actions={
          <>
            <BackLink href="/">{UPCOMING_WEB.back}</BackLink>
            {phone ? (
              <IconButton icon="Sync" label={sync.isPending ? OVERVIEW.syncing : OVERVIEW.syncNow} outlined onClick={runSync} disabled={sync.isPending} />
            ) : (
              <Button icon="Sync" onClick={runSync} loading={sync.isPending} loadingText={OVERVIEW.syncing}>
                {OVERVIEW.syncNow}
              </Button>
            )}
          </>
        }
      />
      <Body model={model} retrying={query.isFetching} onRetry={() => void query.refetch()} onOpen={series.open} onBringBack={series.bringBack} />
      <UpcomingSeriesSheet list={query.data} today={today} id={series.openId} onClose={series.close} onNotRecurring={series.notRecurring} />
    </>
  );
}

function Body({
  model: m,
  retrying,
  onRetry,
  onOpen,
  onBringBack,
}: {
  model: UpcomingScreenModel;
  retrying: boolean;
  onRetry: () => void;
  onOpen: (id: string) => void;
  onBringBack: (id: string, merchant: string) => void;
}) {
  if (m.loading) {
    return (
      <div className={styles.page}>
        <SkeletonList rows={6} label={UPCOMING_WEB.loading} />
      </div>
    );
  }
  if (m.error) {
    return (
      <div className={styles.page}>
        <ErrorState message={m.error} onRetry={onRetry} retrying={retrying} />
      </div>
    );
  }
  return (
    <div className={styles.page}>
      {m.staleError ? <InlineErrorBanner message={m.staleError} onRetry={onRetry} /> : null}
      {m.empty ? <EmptyState icon="Calendar" title={UPCOMING.EMPTY_TITLE} body={UPCOMING.EMPTY_BODY} /> : null}
      {m.sections.map((s) => (
        <section key={s.section} className={styles.section} aria-labelledby={`upcoming-${s.section}`}>
          <h2 id={`upcoming-${s.section}`} className={`${styles.sectionHeader} num`}>
            {s.title}
          </h2>
          <ListCard as="ul" className={styles.list}>
            {s.rows.map((r) => (
              <li key={r.id}>
                <UpcomingRow row={r} onOpen={onOpen} />
              </li>
            ))}
          </ListCard>
        </section>
      ))}
      {m.dismissed.length ? <Dismissed rows={m.dismissed} onBringBack={onBringBack} /> : null}
      {!m.empty ? (
        <div className={styles.note}>
          <InfoNote icon="Tag">{UPCOMING.INFO_NOTE}</InfoNote>
        </div>
      ) : null}
    </div>
  );
}

/** "Not recurring · 2": opens in place to the hidden merchants, each with "Bring back". */
function Dismissed({ rows, onBringBack }: { rows: { id: string; merchant: string }[]; onBringBack: (id: string, merchant: string) => void }) {
  const [open, setOpen] = useState(false);
  const listId = useId();
  return (
    <ListCard>
      <NavigationRow
        title={UPCOMING.NOT_RECURRING}
        trailing={String(rows.length)}
        expanded={open}
        controls={listId}
        accessibilityLabel={UPCOMING_WEB.hiddenA11y(rows.length)}
        onClick={() => setOpen((o) => !o)}
      />
      <ul id={listId} hidden={!open} className={`${styles.list} ${styles.hiddenList}`}>
        {rows.map((r) => (
          <li key={r.id} className={styles.hiddenRow}>
            <span>{r.merchant}</span>
            <Button variant="text" onClick={() => onBringBack(r.id, r.merchant)} aria-label={UPCOMING_WEB.bringBackA11y(r.merchant)}>
              {UPCOMING.BRING_BACK}
            </Button>
          </li>
        ))}
      </ul>
    </ListCard>
  );
}
