"use client";

import { useQueryClient } from "@tanstack/react-query";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState, type FocusEvent, type KeyboardEvent } from "react";
import { txKeys, useAccounts, useCategories, useLabels, useReviewQueue, useTransaction, useTransactions } from "@/data/transactions";
import { EMPTY_FILTER, type Txn } from "@/data/txnFilter";
import {
  filedByMerchantRule,
  isSplit,
  REVIEW_CAUGHT_UP_BODY,
  REVIEW_CAUGHT_UP_TITLE,
  reviewedAnnouncement,
  reviewNextLine,
  reviewPosition,
  reviewQueueCount,
} from "@/display";
import { PageHeader } from "@/shell/AppShell";
import {
  Button,
  EmptyState,
  ErrorState,
  focusRow,
  InlineErrorBanner,
  Kbd,
  ListCard,
  Sheet,
  SkeletonList,
  SplitPane,
  TransactionRow,
  useMediaQuery,
  useRovingList,
} from "@/ui";
import { categoryUsage, lookups, toRowModel } from "../transactions/rowModel";
import { TransactionDetail, type ReviewMode } from "../transactions/TransactionDetail";
import { inShortcutScope, reviewKey, SHORTCUT_SCOPE } from "@/ui/keys";
import { useShortcuts } from "@/ui/shortcuts";
import { nextInQueue, previousInQueue } from "./queueOrder";
import styles from "./ReviewScreen.module.css";

type KeyHandler = (e: KeyboardEvent<HTMLElement>) => boolean;

/**
 * Review (PLAN §2–3, wireframe 2): the needs-review queue beside the detail (≥ 1200px; a sheet below). The first row is
 * open on arrival, so categorizing is 2 clicks (category, Mark reviewed) or a digit + Enter; a suggestion confirms in 1
 * (`C`). Mark reviewed opens the next row at once, announces one sentence and moves focus to the new heading; an empty
 * queue is "All caught up". `?id=` is the open row.
 */
export function ReviewScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const qc = useQueryClient();
  const split = useMediaQuery("(min-width: 1200px)");
  // Accounts › Keyboard shortcuts off: no single-key shortcuts and no key hints (WCAG 2.1.4).
  const [shortcuts] = useShortcuts();

  const queue = useReviewQueue();
  const recent = useTransactions(EMPTY_FILTER);
  const categories = useCategories();
  const labels = useLabels();
  const accounts = useAccounts();
  const lk = useMemo(() => lookups(categories.data, labels.data, accounts.data), [categories.data, labels.data, accounts.data]);

  // Rows being reviewed leave the queue at once (before the optimistic patch lands), and come back on failure or Undo.
  const [leaving, setLeaving] = useState<ReadonlySet<string>>(() => new Set());
  // The same set, current between renders: a second Enter before the re-render must not review the row again.
  const leavingNow = useRef(new Set<string>());
  const rows = useMemo(() => (queue.data?.pages.flatMap((p) => p.items) ?? []).filter((t) => !leaving.has(t.id)), [queue.data, leaving]);
  // Like Android: the picker ranks categories by recent use, not by what's waiting for review.
  const recentRows = useMemo(() => recent.data?.pages.flatMap((p) => p.items), [recent.data]);
  const usage = useMemo(() => categoryUsage(recentRows ?? rows), [recentRows, rows]);

  // The open row. `selected` is the one source of truth: set at once on advance, and the URL follows. The URL only
  // sets it on load and on outside navigation (back/forward, a link): echoes of the ids written here are skipped, so
  // a late echo of an older id (A → B → C quickly) can't reopen B.
  const idParam = params.get("id");
  const [selected, setSelected] = useState<string | null>(idParam);
  const written = useRef<(string | null)[]>([]);
  useEffect(() => {
    const i = written.current.indexOf(idParam);
    if (i >= 0) {
      written.current = written.current.slice(i + 1);
      return;
    }
    written.current = [];
    setSelected(idParam);
  }, [idParam]);
  // Wide: the first row is open on arrival. Narrow: the list alone until a row opens (a sheet).
  const openId = split ? (selected ?? rows[0]?.id ?? null) : selected;

  // On arrival the open row's heading takes focus, so the first key (a digit, C, Enter) already acts on it.
  const [focusOnOpen, setFocusOnOpen] = useState(true);
  const [helpOpen, setHelpOpen] = useState(false);
  const keys = useRef<KeyHandler | null>(null);
  const caughtUpRef = useRef<HTMLDivElement>(null);
  // Set when Mark reviewed empties the queue: focus then moves to "All caught up" (not on arrival).
  const [finished, setFinished] = useState(false);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const go = useCallback(
    (id: string | null, focus: boolean) => {
      if (!mounted.current) return;
      setFocusOnOpen(focus);
      setSelected(id);
      written.current.push(id);
      router.replace(id ? `${pathname}?id=${encodeURIComponent(id)}` : pathname, { scroll: false });
    },
    [router, pathname],
  );
  const unleave = (id: string) => {
    leavingNow.current.delete(id);
    setLeaving((s) => {
      if (!s.has(id)) return s;
      const n = new Set(s);
      n.delete(id);
      return n;
    });
  };

  const index = openId ? rows.findIndex((t) => t.id === openId) : -1;
  const next = openId ? nextInQueue(rows, openId) : null;
  const others = rows.length - (index >= 0 ? 1 : 0);

  const review: ReviewMode = {
    position: index >= 0 ? reviewPosition(index, rows.length) : null,
    nextLine: reviewNextLine(next?.merchant ?? null, next?.amountCents ?? null, others),
    canSkip: next !== null,
    onAdvance: (row, rule) => {
      if (leavingNow.current.has(row.id)) return null;
      leavingNow.current.add(row.id);
      const skip = (t: Txn) => rule && filedByMerchantRule(t, row.merchant);
      const after = nextInQueue(rows, row.id, skip);
      const left = rows.filter((t) => t.id !== row.id && !skip(t)).length - 1;
      const category = isSplit(row) || row.categoryId === null ? null : lk.categoryName(row.categoryId);
      setLeaving((s) => new Set(s).add(row.id));
      setFinished(after === null);
      go(after?.id ?? null, true);
      return reviewedAnnouncement(row.merchant, category, after?.merchant ?? null, after?.amountCents ?? null, left);
    },
    onReopen: (id) => {
      unleave(id);
      go(id, true);
    },
    onRestored: (previous) => {
      unleave(previous.id);
      // The restored row goes back into the queue in the server's order.
      void qc.invalidateQueries({ queryKey: txKeys.reviewQueue });
      go(previous.id, true);
    },
    onSkip: (direction) => {
      if (!openId) return;
      const target = direction > 0 ? nextInQueue(rows, openId) : previousInQueue(rows, openId);
      if (target) go(target.id, true);
    },
    onHelp: () => setHelpOpen(true),
    focusOnOpen,
    showKeys: split && shortcuts,
    keys,
  };

  const loaded = !!queue.data;
  const caughtUp = loaded && rows.length === 0 && (split || !selected);
  useEffect(() => {
    if (caughtUp && finished) caughtUpRef.current?.focus();
  }, [caughtUp, finished]);

  // ---- The list: roving tabindex; wide, the focused row is the open one (selection follows focus) ----
  const onOpen = useCallback((id: string) => go(id, !split), [go, split]);
  const roving = useRovingList<HTMLDivElement>({ currentId: openId, onOpen });
  const onListFocus = (e: FocusEvent<HTMLDivElement>) => {
    roving.onFocus(e);
    const row = (e.target as HTMLElement).closest<HTMLElement>("[data-row]");
    if (split && row?.dataset.id && row.dataset.id !== openId) go(row.dataset.id, false);
  };
  const onListKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (split && shortcuts && inShortcutScope(e.target)) {
      const k = reviewKey(e);
      // J/K and arrows move in the list (roving); every other shortcut acts on the open (= focused) row.
      if (k && k.kind !== "next" && k.kind !== "previous") {
        if (k.kind === "help") setHelpOpen(true);
        else keys.current?.(e);
        e.preventDefault();
        return;
      }
    }
    roving.onKeyDown(e);
  };
  const onPaneKeyDown = (e: KeyboardEvent<HTMLElement>) => {
    if (!shortcuts || e.defaultPrevented || !inShortcutScope(e.target)) return;
    if (keys.current?.(e)) e.preventDefault();
  };

  const body = (() => {
    if (!queue.data) {
      return queue.error ? (
        <ErrorState message={queue.error.readMessage} onRetry={() => void queue.refetch()} retrying={queue.isFetching} />
      ) : (
        <SkeletonList rows={6} label="Loading the review queue" />
      );
    }
    if (rows.length === 0) {
      return (
        <div ref={caughtUpRef} tabIndex={-1} className={styles.caughtUp}>
          <EmptyState title={REVIEW_CAUGHT_UP_TITLE} body={REVIEW_CAUGHT_UP_BODY} actionLabel="See all transactions" onAction={() => router.push("/transactions/")} />
        </div>
      );
    }
    return (
      <div ref={roving.ref} onKeyDown={onListKeyDown} onFocus={onListFocus}>
        <ListCard as="ul" aria-label="Needs review">
          {rows.map((t) => (
            // Every row here needs review, so the chip would only repeat the page's title.
            <TransactionRow key={t.id} model={toRowModel({ ...t, needsReview: false }, lk)} current={t.id === openId} onOpen={onOpen} />
          ))}
        </ListCard>
      </div>
    );
  })();

  const detailInPane = split && !!openId;

  return (
    <>
      <PageHeader
        title="Review"
        actions={
          loaded ? (
            <div className={styles.headerActions}>
              <p className={styles.count}>{rows.length > 0 ? `${reviewQueueCount(rows.length)} · newest first` : reviewQueueCount(0)}</p>
              {split && shortcuts ? (
                <Button variant="text" size="small" onClick={() => setHelpOpen(true)} shortcut={<Kbd>?</Kbd>}>
                  Keyboard shortcuts
                </Button>
              ) : null}
            </div>
          ) : undefined
        }
      />
      <SplitPane
        list={
          <div className={styles.listColumn}>
            {queue.data && queue.error ? <InlineErrorBanner message={queue.error.readMessage} onRetry={() => void queue.refetch()} /> : null}
            {body}
          </div>
        }
        detail={
          detailInPane ? (
            <aside aria-label="Transaction details" className={styles.pane} tabIndex={-1} onKeyDown={onPaneKeyDown} {...{ [SHORTCUT_SCOPE]: "" }}>
              <TransactionDetail
                id={openId}
                usage={usage}
                review={review}
                // Esc: back to the open row in the list.
                onClose={() => focusRow(roving.ref.current, openId)}
              />
            </aside>
          ) : null
        }
      />
      {!split && openId ? <ReviewSheet id={openId} usage={usage} review={review} onClose={() => go(null, false)} onKeyDown={onPaneKeyDown} /> : null}
      <ShortcutHelp open={helpOpen} onOpenChange={setHelpOpen} />
    </>
  );
}

/** Below 1200px the open row is a sheet (a right drawer from 640px, a bottom sheet on phones); it advances in place. */
function ReviewSheet({
  id,
  usage,
  review,
  onClose,
  onKeyDown,
}: {
  id: string;
  usage: ReadonlyMap<string, number>;
  review: ReviewMode;
  onClose: () => void;
  onKeyDown: (e: KeyboardEvent<HTMLElement>) => void;
}) {
  const t = useTransaction(id).data;
  return (
    <Sheet open onOpenChange={(o) => !o && onClose()} title={t?.merchant ?? "Transaction"} variant="panel">
      <div onKeyDown={onKeyDown}>
        <TransactionDetail id={id} usage={usage} review={review} onClose={onClose} inSheet />
      </div>
    </Sheet>
  );
}

const SHORTCUTS: [string[], string][] = [
  [["J", "K"], "Next / previous transaction"],
  [["↓", "↑"], "Move in the list"],
  [["1–9"], "File under that category"],
  [["0"], "Uncategorized"],
  [["M"], "More categories"],
  [["C"], "Confirm the suggested category"],
  [["A"], "Always categorize this merchant"],
  [["Enter"], "Mark reviewed and open the next"],
  [["Esc"], "Back to the list"],
  [["?"], "These shortcuts"],
];

/** `?`: the keys Review takes, and when. */
function ShortcutHelp({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange} title="Keyboard shortcuts" subtitle="They work when a row or the details pane has focus, never while you're typing.">
      <dl className={styles.keys}>
        {SHORTCUTS.map(([ks, what]) => (
          <div key={what} className={styles.keyRow}>
            <dt className={styles.keyCaps}>
              {ks.map((k) => (
                <Kbd key={k} announce>
                  {k}
                </Kbd>
              ))}
            </dt>
            <dd className={styles.keyWhat}>{what}</dd>
          </div>
        ))}
      </dl>
    </Sheet>
  );
}
