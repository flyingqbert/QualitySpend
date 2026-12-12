"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useAllCategories } from "@/data/categories";
import { useAccounts, useLabels } from "@/data/transactions";
import { useUpcomingCharges, useUpcomingWriter, type UpcomingList } from "@/data/upcoming";
import { UPCOMING, upcomingDismissedMessage, upcomingIsFresh, upcomingRestoredMessage, upcomingSheetModel, type UpcomingSheetModel } from "@/display";
import { Button, Card, InfoNote, ListCard, NavigationRow, Sheet, SkeletonBlock, TransactionRow, useLargeText, useMediaQuery, useRovingList, useToast } from "@/ui";
import { lookups, toRowModel } from "../transactions/rowModel";
import { transactionHref } from "../split/splitNav";
import { UPCOMING_WEB } from "./strings";
import styles from "./Upcoming.module.css";

/**
 * The series panel and its writes, for whichever page hosts it (Overview's card, the Upcoming page): open a series,
 * "Not recurring" (closes the panel; the toast offers Undo), Undo and "Bring back". The writer updates the list at once
 * and rolls back; a failed write says `AppError.message` in a toast. [list] is the host's list: once the open series
 * leaves it (hidden elsewhere, or gone after a refetch) the panel closes for good, so it can't reopen by itself when the
 * series comes back.
 */
export function useUpcomingSeries(list: UpcomingList | undefined) {
  const writer = useUpcomingWriter();
  const toast = useToast();
  const [openId, setOpenId] = useState<string | null>(null);
  useEffect(() => {
    if (openId !== null && list && !list.items.some((i) => i.id === openId)) setOpenId(null);
  }, [openId, list]);

  const undo = useCallback(
    (id: string) =>
      void writer.restore(id).then((r) => {
        if (!r.ok) toast.show({ message: r.error.message });
      }),
    [writer, toast],
  );

  const notRecurring = useCallback(
    (id: string, merchant: string) => {
      setOpenId(null);
      toast.show({ message: upcomingDismissedMessage(merchant), actionLabel: UPCOMING.UNDO, onAction: () => undo(id) });
      void writer.dismiss(id).then((r) => {
        if (!r.ok) toast.show({ message: r.error.message });
      });
    },
    [writer, toast, undo],
  );

  const bringBack = useCallback(
    (id: string, merchant: string) =>
      void writer.restore(id).then((r) => toast.show({ message: r.ok ? upcomingRestoredMessage(merchant) : r.error.message })),
    [writer, toast],
  );

  return { openId, open: setOpenId, close: useCallback(() => setOpenId(null), []), notRecurring, bringBack };
}

/**
 * The series sheet (plan §3.3): a right-hand panel from 640px, a bottom sheet on phones. When it's next, the usual
 * amount, how often, the notes that apply, its newest charges (one opens the purchase) and "Not recurring" (an ink row:
 * Undo is in the toast, so it isn't destructive). Closes by itself when the series leaves the list.
 */
export function UpcomingSeriesSheet({
  list,
  today,
  id,
  onClose,
  onNotRecurring,
}: {
  list: UpcomingList | undefined;
  today: string;
  id: string | null;
  onClose: () => void;
  onNotRecurring: (id: string, merchant: string) => void;
}) {
  const item = id ? list?.items.find((i) => i.id === id) : undefined;
  const summary = item && list ? upcomingSheetModel(item, today, upcomingIsFresh(list, today)) : null;
  return (
    <Sheet open={summary !== null} onOpenChange={(o) => (o ? undefined : onClose())} title={summary?.title ?? ""} variant="panel">
      {summary && item ? <SeriesBody id={item.id} summary={summary} onNotRecurring={() => onNotRecurring(item.id, item.merchant)} /> : null}
    </Sheet>
  );
}

/** Recent charges a phone's sheet shows (the server sends up to 6). */
const PHONE_CHARGES = 4;

function SeriesBody({ id, summary, onNotRecurring }: { id: string; summary: UpcomingSheetModel; onNotRecurring: () => void }) {
  const router = useRouter();
  const charges = useUpcomingCharges(id);
  const categories = useAllCategories();
  const labels = useLabels();
  const accounts = useAccounts();
  const lk = useMemo(() => lookups(categories.data, labels.data, accounts.data), [categories.data, labels.data, accounts.data]);
  const openCharge = useCallback((tx: string) => router.push(transactionHref(tx)), [router]);
  const roving = useRovingList<HTMLDivElement>({ currentId: null, onOpen: openCharge });
  // Phones: the newest 4, so "Not recurring" is in reach without scrolling the sheet at normal text size.
  const phone = useMediaQuery("(max-width: 639px)");
  const shown = charges.data ? (phone ? charges.data.slice(0, PHONE_CHARGES) : charges.data) : null;
  return (
    <div className={styles.sheet}>
      <Summary m={summary} />
      <h3 className={styles.sectionHeader} id={`charges-${id}`}>
        {UPCOMING.RECENT_CHARGES}
      </h3>
      {shown ? (
        <div ref={roving.ref} onKeyDown={roving.onKeyDown} onFocus={roving.onFocus}>
          <ListCard as="ul" aria-labelledby={`charges-${id}`}>
            {shown.map((t) => (
              <TransactionRow key={t.id} model={toRowModel(t, lk)} onOpen={openCharge} />
            ))}
          </ListCard>
        </div>
      ) : charges.error ? (
        <Card padding="none">
          <div className={styles.chargesError}>
            <p role="status">{charges.error.readMessage}</p>
            <Button variant="text" onClick={() => void charges.refetch()} loading={charges.isFetching} aria-label={UPCOMING_WEB.chargesRetryA11y} className={styles.pullLeft}>
              {UPCOMING.TRY_AGAIN}
            </Button>
          </div>
        </Card>
      ) : (
        <ListCard role="status" aria-label={UPCOMING_WEB.chargesLoading} className={styles.pulse}>
          {["8.75rem", "6.875rem", "8.75rem"].map((w, i) => (
            <div key={i} className={styles.chargeSkeleton} aria-hidden="true">
              <SkeletonBlock width={w} height="0.75rem" />
              <SkeletonBlock width="3.5rem" height="0.75rem" />
            </div>
          ))}
        </ListCard>
      )}
      <ListCard className={styles.notRecurring}>
        <NavigationRow
          icon="Close"
          title={UPCOMING.NOT_RECURRING}
          subtitle={UPCOMING.NOT_RECURRING_SUBTITLE}
          showChevron={false}
          accessibilityLabel={`${UPCOMING.NOT_RECURRING_LABEL}. ${UPCOMING.NOT_RECURRING_SUBTITLE}`}
          onClick={onNotRecurring}
        />
      </ListCard>
    </div>
  );
}

/** Next charge, Usually, How often and the notes; read as one sentence (the shared spoken summary). */
function Summary({ m }: { m: UpcomingSheetModel }) {
  const { probeRef, large } = useLargeText();
  const line = (label: string, value: string, money = false) => (
    <div className={`${styles.line} ${large ? styles.stacked : ""}`}>
      <span className={styles.label}>{label}</span>
      <span className={`${styles.value} ${money ? "num" : ""}`}>{value}</span>
    </div>
  );
  return (
    <Card>
      <span ref={probeRef} className={styles.remProbe} aria-hidden="true" />
      <p className="visually-hidden">{m.accessibilityText}</p>
      <div className={styles.summary} aria-hidden="true">
        {line(UPCOMING.NEXT_CHARGE, m.nextCharge)}
        {line(UPCOMING.USUALLY, m.usually, true)}
        {m.howOften ? line(UPCOMING.HOW_OFTEN, m.howOften) : null}
        {m.rangeNote ? <p className={styles.helper}>{m.rangeNote}</p> : null}
        {m.lateNote ? <InfoNote icon="Clock">{m.lateNote}</InfoNote> : null}
        {m.unknownNote ? <InfoNote icon="Calendar">{m.unknownNote}</InfoNote> : null}
        {m.pendingNote ? <p className={styles.helper}>{m.pendingNote}</p> : null}
      </div>
    </Card>
  );
}
