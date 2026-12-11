"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useBudgets, useCategoryDays } from "@/data/budgets";
import { useAllCategories } from "@/data/categories";
import { localToday } from "@/data/today";
import { useAccounts, useLabels, useTransactions } from "@/data/transactions";
import { categoryEmptyBody, categoryEmptyTitle, categoryMonthSummary, spendingChart, type CategoryMonthSummary, type SpendingChartDisplay } from "@/display";
import { BackLink, PageHeader } from "@/shell/AppShell";
import { EmptyState, ErrorState, focusRow, InlineErrorBanner, SkeletonList, SplitPane, useMediaQuery } from "@/ui";
import { isMonth, overviewHref } from "../overview/month";
import { SpentCard } from "../spent/SpentCard";
import { DetailSheet, LoadMore } from "../transactions/listParts";
import { categoryUsage, lookups } from "../transactions/rowModel";
import { TransactionDetail } from "../transactions/TransactionDetail";
import { TransactionList, type ViewHandle } from "../transactions/TransactionViews";
import { categoryFilter, categoryMonthHref, type CategoryMonthFrom } from "./categoryMonth";
import { CATEGORY_MONTH } from "./strings";
import styles from "./CategoryMonthScreen.module.css";

/**
 * One category's month (`/budgets/category/?month=&category=`, Android `CategoryTransactionsScreen`): its budget and the
 * month's graph, then the purchases that add up to it, by day. No search or filters. `?tx=` opens a purchase, beside the
 * list from 1200px and in a sheet below, as on Transactions.
 */
export function CategoryMonthScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const thisMonth = localToday().slice(0, 7);
  const monthParam = params.get("month");
  const month = isMonth(monthParam) ? monthParam : thisMonth;
  const categoryId = params.get("category");
  // Opened from Overview's Top categories: back returns there, on the same month.
  const from: CategoryMonthFrom = params.get("from") === "overview" ? "overview" : "budgets";
  const back: Back =
    from === "overview"
      ? { href: overviewHref(month, thisMonth), label: CATEGORY_MONTH.backOverview }
      : { href: month === thisMonth ? "/budgets/" : `/budgets/?month=${month}`, label: CATEGORY_MONTH.back };
  if (!categoryId) return <NotFound back={back} onBack={() => router.push(back.href)} />;
  // Keyed: another category or month (back / forward) never shows this one's figures while it loads.
  return <CategoryMonth key={`${month}:${categoryId}`} month={month} categoryId={categoryId} from={from} back={back} openId={params.get("tx")} />;
}

/** The page's way back and its words. */
interface Back {
  href: string;
  label: string;
}

function Header({ title, back }: { title: string; back: Back }) {
  return (
    <PageHeader
      title={title}
      actions={<BackLink href={back.href}>{back.label}</BackLink>}
    />
  );
}

function NotFound({ back, onBack }: { back: Back; onBack: () => void }) {
  return (
    <>
      <Header title={CATEGORY_MONTH.untitled} back={back} />
      <EmptyState icon="Budgets" title={CATEGORY_MONTH.notFoundTitle} body={CATEGORY_MONTH.notFoundBody} actionLabel={back.label} onAction={onBack} />
    </>
  );
}

function CategoryMonth({ month, categoryId, from, back, openId }: { month: string; categoryId: string; from: CategoryMonthFrom; back: Back; openId: string | null }) {
  const router = useRouter();
  const today = localToday();
  const split = useMediaQuery("(min-width: 1200px)");

  const filter = useMemo(() => categoryFilter(month, categoryId), [month, categoryId]);
  const list = useTransactions(filter);
  const budgets = useBudgets(month);
  const days = useCategoryDays(month, categoryId);
  // Archived ones too: a purchase can still be filed there.
  const categories = useAllCategories();
  const labels = useLabels();
  const accounts = useAccounts();
  const lk = useMemo(() => lookups(categories.data, labels.data, accounts.data), [categories.data, labels.data, accounts.data]);
  const rows = useMemo(() => list.data?.pages.flatMap((p) => p.items) ?? [], [list.data]);
  const usage = useMemo(() => categoryUsage(rows), [rows]);

  // The totals changed (an edit here or anywhere, a sync): the list may have gained a purchase it never loaded.
  const { refetch: refetchList } = list;
  const lastDays = useRef(days.data);
  useEffect(() => {
    if (!days.data || days.data === lastDays.current) return;
    if (lastDays.current) void refetchList();
    lastDays.current = days.data;
  }, [days.data, refetchList]);

  const navigate = useCallback(
    (tx: string | null) => {
      router.replace(categoryMonthHref(month, categoryId, tx ?? undefined, from), { scroll: false });
    },
    [router, month, categoryId, from],
  );

  // Closing the pane puts focus back on the row, or on the first one when the purchase left this category (the sheet
  // does this itself via Radix).
  const view = useRef<ViewHandle>(null);
  const [returnTo, setReturnTo] = useState<string | null>(null);
  useEffect(() => {
    if (!returnTo || openId) return;
    const container = view.current?.container ?? null;
    if (!focusRow(container, returnTo)) container?.querySelector<HTMLElement>("[data-row]")?.focus();
    setReturnTo(null);
  }, [returnTo, openId]);

  if (days.error?.kind === "not_found") return <NotFound back={back} onBack={() => router.push(back.href)} />;

  const name = budgets.data?.lines.find((l) => l.categoryId === categoryId)?.categoryName ?? categories.data?.find((c) => c.id === categoryId)?.name ?? "";
  const retry = () => {
    void list.refetch();
    void budgets.refetch();
    void days.refetch();
  };
  const waiting = (q: { data?: unknown; error: unknown }) => q.data === undefined && !q.error;
  const body = (() => {
    if (!list.data && list.error) return <ErrorState message={list.error.readMessage} onRetry={retry} retrying={list.isFetching} />;
    // All three before the first draw, so the graph doesn't push the list down.
    if (!list.data || (!list.error && (waiting(budgets) || waiting(days)))) return <SkeletonList rows={6} label={CATEGORY_MONTH.loading} />;
    const staleError = list.error ?? budgets.error ?? days.error;
    return (
      <div className={styles.column}>
        {staleError ? <InlineErrorBanner message={staleError.readMessage} onRetry={retry} /> : null}
        {budgets.data ? (
          <CategoryMonthCard summary={categoryMonthSummary(budgets.data, categoryId, name)} chart={spendingChart(days.data, month, month === today.slice(0, 7))} chartKey={month} />
        ) : null}
        {rows.length ? (
          <TransactionList ref={view} rows={rows} filter={filter} lookups={lk} today={today} openId={openId} onOpen={navigate} inCategory={categoryId} />
        ) : (
          <EmptyState icon="Transactions" title={categoryEmptyTitle(month, today)} body={categoryEmptyBody(name || CATEGORY_MONTH.thisCategory, month)} />
        )}
        {rows.length ? <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onMore={() => void list.fetchNextPage()} /> : null}
      </div>
    );
  })();

  const close = () => navigate(null);
  return (
    <>
      <Header title={name || CATEGORY_MONTH.untitled} back={back} />
      <SplitPane
        list={body}
        detail={
          openId && split ? (
            <aside aria-label={CATEGORY_MONTH.details} className={styles.pane}>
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

/** Overview's Spent card for one category. */
function CategoryMonthCard({ summary: s, chart, chartKey }: { summary: CategoryMonthSummary; chart: SpendingChartDisplay | null; chartKey: string }) {
  return (
    <SpentCard
      id="category-spent"
      heading={s.heading}
      daysLeft={s.daysLeft}
      amount={s.spent}
      caption={s.caption}
      chart={chart}
      chartKey={chartKey}
      budget={s.hasBudget ? { percent: s.percent, over: s.over, barLabel: s.barLabel, barState: s.barState, line: <span className={styles.muted}>{s.percentText}</span>, status: s.status } : null}
    >
      {s.carryIn ? <p className={`${styles.caption} num`}>{s.carryIn}</p> : null}
    </SpentCard>
  );
}
