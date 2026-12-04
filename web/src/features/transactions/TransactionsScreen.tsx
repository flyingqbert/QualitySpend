"use client";

import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent as ReactKeyboardEvent } from "react";
import { useAccounts, useCategories, useLabels, useTransaction, useTransactionSummary, useTransactions } from "@/data/transactions";
import { defaultOrder, EMPTY_FILTER, effectiveOrder, filterFromParams, filterToParams, isNarrowed, type SortKey, type TxnFilter } from "@/data/txnFilter";
import { count, formatMoney } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { EmptyState, ErrorState, focusRow, InlineErrorBanner, Sheet, SkeletonList, Spinner, SplitPane, TextField, useMediaQuery } from "@/ui";
import { inShortcutScope, selectionKey } from "@/ui/keys";
import { useShortcuts } from "@/ui/shortcuts";
import { BulkActions } from "./BulkActions";
import { categoryUsage, lookups } from "./rowModel";
import { TransactionDetail } from "./TransactionDetail";
import { TransactionFilters } from "./TransactionFilters";
import { NO_SELECTION, selectedCount, selectRange, toggle, toggleShown, type Selection } from "./selection";
import { displayOrder, TransactionList, TransactionTable, type ViewHandle, type ViewSelection } from "./TransactionViews";
import styles from "./TransactionsScreen.module.css";

const SEARCH_DEBOUNCE_MS = 300;
const SEARCH_ID = "transactions-search";

/** Today in this browser's time zone (YYYY-MM-DD), for the day headers. */
export function localToday(now = new Date()): string {
  const p = (n: number) => String(n).padStart(2, "0");
  return `${now.getFullYear()}-${p(now.getMonth() + 1)}-${p(now.getDate())}`;
}

/**
 * Transactions (PLAN §2–3, wireframes 3–4): search, filter chips, day-grouped list (phone/tablet) or a sortable table
 * (≥ 1024px), server summary, infinite scroll. `?tx=` opens the detail: beside the list ≥ 1200px, a sheet below.
 * The URL holds every filter, the sort and the open row.
 */
export function TransactionsScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const filter = useMemo(() => filterFromParams(params), [params]);
  const openId = params.get("tx");
  const today = localToday();

  const navigate = useCallback(
    (f: TxnFilter, tx: string | null) => {
      const qs = filterToParams(f, tx).toString();
      router.replace(qs ? `${pathname}?${qs}` : pathname, { scroll: false });
    },
    [router, pathname],
  );
  const setFilter = useCallback((f: TxnFilter) => navigate(f, openId), [navigate, openId]);

  const wide = useMediaQuery("(min-width: 1024px)");
  const split = useMediaQuery("(min-width: 1200px)");
  // Accounts › Keyboard shortcuts off: X, Shift+X, B and / do nothing (Esc still clears a selection).
  const [shortcuts] = useShortcuts();

  const list = useTransactions(filter);
  const summary = useTransactionSummary(filter);
  const reviewSummary = useTransactionSummary({ ...EMPTY_FILTER, review: true });
  const categories = useCategories();
  const labels = useLabels();
  const accounts = useAccounts();
  const lk = useMemo(() => lookups(categories.data, labels.data, accounts.data), [categories.data, labels.data, accounts.data]);
  const rows = useMemo(() => list.data?.pages.flatMap((p) => p.items) ?? [], [list.data]);
  const usage = useMemo(() => categoryUsage(rows), [rows]);

  const view = useRef<ViewHandle>(null);
  const open = useCallback((id: string) => navigate(filter, id), [navigate, filter]);
  const close = useCallback(() => {
    navigate(filter, null);
  }, [navigate, filter]);

  // Esc / Close in the split pane: focus goes back to the row (the sheet does this itself via Radix).
  const [returnTo, setReturnTo] = useState<string | null>(null);
  useEffect(() => {
    if (returnTo && !openId) {
      focusRow(view.current?.container ?? null, returnTo);
      setReturnTo(null);
    }
  }, [returnTo, openId]);

  // Bulk selection: kept per filter (sorting keeps it; any other filter change starts over).
  const selectionKeyOf = filterToParams({ ...filter, sort: "date", order: null }).toString();
  const [selectionState, setSelectionState] = useState<{ key: string; s: Selection }>({ key: selectionKeyOf, s: NO_SELECTION });
  const selection = selectionState.key === selectionKeyOf ? selectionState.s : NO_SELECTION;
  const setSelection = useCallback((s: Selection) => setSelectionState({ key: selectionKeyOf, s }), [selectionKeyOf]);
  const order = useMemo(() => displayOrder(rows, filter, today), [rows, filter, today]);
  const matching = summary.data?.count ?? null;
  const selecting = selectedCount(selection, order, matching) > 0;
  const [categoryRequest, setCategoryRequest] = useState(0);

  const viewSelection: ViewSelection = {
    isSelected: (id) => selection.ids.has(id),
    onToggle: (id, checked, shift) => setSelection(shift && checked ? selectRange(selection, id, order) : toggle(selection, id, checked)),
    allShown: order.length > 0 && order.every((id) => selection.ids.has(id)),
    someShown: order.some((id) => selection.ids.has(id)),
    onToggleShown: () => setSelection(toggleShown(selection, order)),
  };

  /** After the bar closes: focus back on the last toggled row (else the first), once the bar and any sheet are gone. */
  const focusList = useCallback(
    (anchor: string | null) => {
      window.setTimeout(() => {
        const container = view.current?.container ?? null;
        if (anchor && focusRow(container, anchor)) return;
        container?.querySelector<HTMLElement>("[data-row]")?.focus();
      }, 0);
    },
    [],
  );

  /** X / Shift+X on a row, B with a selection, Esc anywhere in the list (PLAN §2 keyboard model). */
  const onListKeyDown = (e: ReactKeyboardEvent<HTMLDivElement>) => {
    if (e.defaultPrevented) return;
    const k = selectionKey(e);
    if (!k || (!shortcuts && k.kind !== "clear")) return;
    const target = e.target as HTMLElement;
    if (k.kind === "clear") {
      if (!selecting || target.closest("input:not([type='checkbox']), textarea, [role='dialog']")) return;
      e.preventDefault();
      setSelection({ ...NO_SELECTION, anchor: selection.anchor });
      return;
    }
    if (!inShortcutScope(target)) return;
    const id = target.closest<HTMLElement>("[data-row]")?.dataset.id;
    if (!id) return;
    e.preventDefault();
    if (k.kind === "toggle") setSelection(toggle(selection, id));
    else if (k.kind === "range") setSelection(selectRange(selection, id, order));
    else if (selecting) setCategoryRequest((n) => n + 1);
  };

  const onSort = (key: SortKey) => {
    const order = filter.sort === key ? (effectiveOrder(filter) === "asc" ? "desc" : "asc") : defaultOrder(key);
    setFilter({ ...filter, sort: key, order });
  };

  const detailInPane = !!openId && split;
  const viewProps = { rows, filter, lookups: lk, today, openId, onOpen: open, selection: viewSelection };
  const body = (() => {
    if (!list.data) {
      return list.error ? (
        <ErrorState message={list.error.readMessage} onRetry={() => void list.refetch()} retrying={list.isFetching} />
      ) : (
        <SkeletonList rows={6} label="Loading transactions" />
      );
    }
    if (rows.length === 0) {
      return isNarrowed({ ...filter, review: false }) ? (
        <EmptyState title="No transactions match" body="Try a different search or clear the filters." icon="Search" actionLabel="Clear filters" onAction={() => setFilter({ ...EMPTY_FILTER, review: filter.review })} />
      ) : filter.review ? (
        <EmptyState title="All caught up" body="All caught up. New transactions show up here." />
      ) : (
        <EmptyState title="No transactions yet" body="New purchases on your linked card show up here within a few minutes." icon="Transactions" />
      );
    }
    return wide && !detailInPane ? <TransactionTable ref={view} {...viewProps} onSort={onSort} /> : <TransactionList ref={view} {...viewProps} />;
  })();

  const listColumn = (
    <div className={styles.listColumn}>
      {list.data && list.error ? <InlineErrorBanner message={list.error.readMessage} onRetry={() => void list.refetch()} /> : null}
      <div onKeyDown={onListKeyDown}>{body}</div>
      {rows.length > 0 ? <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onMore={() => void list.fetchNextPage()} /> : null}
      {list.data ? <SummaryFooter loaded={rows.length} summary={summary.data} hasMore={!!list.hasNextPage} failed={!!summary.error && !summary.data} /> : null}
    </div>
  );

  return (
    <>
      <PageHeader title="Transactions" actions={<SearchField value={filter.q} onSearch={(q) => setFilter({ ...filter, q })} />} />
      {/* While rows are selected the bulk bar takes the filter row's place (wireframe 3). */}
      {selecting ? (
        <BulkActions
          selection={selection}
          onSelectionChange={setSelection}
          order={order}
          rows={rows}
          filter={filter}
          matching={matching}
          categories={categories.data ?? []}
          labels={labels.data ?? []}
          showKeys={wide}
          categoryRequest={categoryRequest}
          onDone={() => focusList(selection.anchor)}
        />
      ) : (
        <TransactionFilters
          filter={filter}
          onChange={setFilter}
          reviewCount={reviewSummary.data?.count}
          categories={categories.data ?? []}
          labels={labels.data ?? []}
          accounts={accounts.data ?? []}
          today={today}
        />
      )}
      <SplitPane
        list={listColumn}
        detail={
          detailInPane ? (
            <aside aria-label="Transaction details" className={styles.pane}>
              <TransactionDetail
                id={openId}
                usage={usage}
                onClose={() => {
                  setReturnTo(openId);
                  close();
                }}
              />
            </aside>
          ) : null
        }
      />
      {openId && !split ? <DetailSheet id={openId} usage={usage} onClose={close} /> : null}
    </>
  );
}

/** Below 1200px the detail is a sheet: a right drawer from 640px, a bottom sheet on phones. */
function DetailSheet({ id, usage, onClose }: { id: string; usage: ReadonlyMap<string, number>; onClose: () => void }) {
  const t = useTransaction(id).data;
  return (
    <Sheet open onOpenChange={(o) => !o && onClose()} title={t?.merchant ?? "Transaction"} variant="panel">
      <TransactionDetail id={id} usage={usage} onClose={onClose} inSheet />
    </Sheet>
  );
}

/** Search box; `/` focuses it. Typing applies after a short pause (Android: 300ms). */
function SearchField({ value, onSearch }: { value: string; onSearch: (q: string) => void }) {
  const [text, setText] = useState(value);
  const pending = useRef<number | null>(null);
  const [shortcuts] = useShortcuts();
  // The URL changed from elsewhere (Clear filters, back/forward): show it.
  useEffect(() => {
    if (pending.current === null) setText(value);
  }, [value]);
  useEffect(() => {
    // `/` is a single-key shortcut: off with Accounts › Keyboard shortcuts.
    if (!shortcuts) return;
    const onKey = (e: KeyboardEvent) => {
      const el = e.target as HTMLElement;
      if (e.key !== "/" || e.metaKey || e.ctrlKey || e.altKey) return;
      if (el.closest("input, textarea, select, [contenteditable='true'], [role='dialog']")) return;
      e.preventDefault();
      document.getElementById(SEARCH_ID)?.focus();
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [shortcuts]);
  return (
    <TextField
      id={SEARCH_ID}
      label="Search transactions"
      hideLabel
      type="search"
      placeholder="Search merchant, note or label"
      className={styles.search}
      value={text}
      onValueChange={(v) => {
        setText(v);
        if (pending.current !== null) window.clearTimeout(pending.current);
        pending.current = window.setTimeout(() => {
          pending.current = null;
          onSearch(v);
        }, v ? SEARCH_DEBOUNCE_MS : 0);
      }}
    />
  );
}

/** Infinite scroll: loads the next page when the end of the list comes into view. */
function LoadMore({ hasMore, loading, onMore }: { hasMore: boolean; loading: boolean; onMore: () => void }) {
  const sentinel = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = sentinel.current;
    if (!el || !hasMore || typeof IntersectionObserver === "undefined") return;
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) onMore();
    }, { rootMargin: "400px 0px" });
    io.observe(el);
    return () => io.disconnect();
  }, [hasMore, onMore]);
  if (!hasMore) return null;
  return (
    <div ref={sentinel} className={styles.loadMore} role="status">
      {loading ? (
        <>
          <Spinner /> Loading more
        </>
      ) : null}
    </div>
  );
}

/** "64 transactions · $2,219.36 · 9 excluded (payments, transfers, income)" from `/v1/transactions/summary`. */
function SummaryFooter({ loaded, summary, hasMore, failed }: { loaded: number; summary: { count: number; totalCents: number; excludedCount: number } | undefined; hasMore: boolean; failed: boolean }) {
  return (
    <div className={styles.footer}>
      {summary && hasMore ? <span className={styles.muted}>Showing {loaded} of {summary.count} · loads more as you scroll</span> : <span />}
      {summary ? (
        <span>
          <strong>{count(summary.count, "transaction")}</strong> · <span className="num">{formatMoney(summary.totalCents)}</span>
          {summary.excludedCount > 0 ? <span className={styles.muted}> · {summary.excludedCount} excluded (payments, transfers, income)</span> : null}
        </span>
      ) : failed ? (
        <span className={styles.muted}>Couldn&apos;t add these up. Try again.</span>
      ) : null}
    </div>
  );
}
