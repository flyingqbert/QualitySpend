"use client";

import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useBudgets, useMonthOverride, type BudgetLine } from "@/data/budgets";
import { useOverview } from "@/data/overview";
import { useCategories, useTransactions } from "@/data/transactions";
import { useAllCategories } from "@/data/categories";
import {
  budgetLineDisplay,
  budgetStatusLine,
  budgetSummary,
  categoriesSpentText,
  categoryRowPart,
  countsAsBudgeted,
  formatMoney,
  formatMoneyShort,
  linesBySpent,
  monthBudgetLabel,
  monthOnlyNote,
  monthTitle,
  moneyPlain,
  parseBudgetInput,
  restoreBudgetLabel,
  segmentKey,
  spendingSegments,
  totalBudget,
  uncategorizedCaption,
  weekdayDate,
} from "@/display";
import { PageHeader } from "@/shell/AppShell";
import {
  BudgetProgressBar,
  BudgetProgressRow,
  ButtonLink,
  Button,
  CategorySwatch,
  EmptyState,
  ErrorState,
  Icon,
  IconButton,
  InlineErrorBanner,
  ListCard,
  MoneyField,
  MonthSwitcher,
  NavigationRow,
  OverByText,
  RollsOverChip,
  SegmentedControl,
  SkeletonList,
  useMediaQuery,
  useToast,
} from "@/ui";
import { SavingView, useSavingOverlay } from "../goals/SavingView";
import { GOALS } from "../goals/strings";
import { localToday } from "@/data/today";
import { isMonth, monthOptions } from "../overview/month";
import { lookups } from "../transactions/rowModel";
import { Bills } from "./Bills";
import { categoryFilter, categoryMonthHref } from "./categoryMonth";
import { SpendingBar } from "./SpendingBar";
import { setBudgetedOnly, useBudgetedOnly } from "./spendingBarPref";
import { TotalBudgetCard } from "./TotalBudgetCard";
import { BUDGETS } from "./strings";
import styles from "./BudgetsScreen.module.css";

const VIEWS = ["spending", "saving", "bills"] as const;
type View = (typeof VIEWS)[number];
/** How far back the month switcher goes, further on an older month (Android steps back without a limit; the web's picker shows three years). */
const MONTHS_BACK = 36;
/** The category panel's purchases (the rest are one click away on the category's page). */
const PANEL_ROWS = 5;

/** The month after [ym] (Budgets goes one month ahead, as Android's `canGoNext`). */
export function nextMonth(ym: string): string {
  const y = Number(ym.slice(0, 4));
  const m = Number(ym.slice(5, 7));
  return m === 12 ? `${y + 1}-01` : `${y}-${String(m + 1).padStart(2, "0")}`;
}

/**
 * Budgets (PLAN §3, wireframe 5; Android `feature/budgets`): `?view=spending|saving|bills` is Android's switch and
 * `?month=` the month (this month by default; up to next month, as Android). Spending: the spending bar (+ its table),
 * Uncategorized, and every category most spent first. From 1024px the categories are a table; selecting one opens its
 * panel beside it (`?category=`) with the month override and its latest purchases. Below 1024px a row opens
 * that category's month (CategoryMonthScreen.tsx), as on Android. Bills: the month's bill cards (Bills.tsx). Saving: savings goals (`?goal=` opens one; goals/SavingView.tsx).
 */
export function BudgetsScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const today = localToday();
  const thisMonth = today.slice(0, 7);
  const monthParam = params.get("month");
  const month = isMonth(monthParam) && monthParam <= nextMonth(thisMonth) ? monthParam : thisMonth;
  const options = useMemo(() => [nextMonth(thisMonth), ...monthOptions(today, MONTHS_BACK, month)], [today, thisMonth, month]);
  const viewParam = params.get("view");
  const view: View = (VIEWS as readonly string[]).includes(viewParam ?? "") ? (viewParam as View) : "spending";

  const go = useCallback(
    (changes: Record<string, string | null>, replace = false) => {
      const next = new URLSearchParams(params.toString());
      for (const [k, v] of Object.entries(changes)) {
        if (v === null) next.delete(k);
        else next.set(k, v);
      }
      if (next.get("view") === "spending") next.delete("view");
      if (next.get("month") === thisMonth) next.delete("month");
      const q = next.toString();
      const url = q ? `${pathname}?${q}` : pathname;
      if (replace) router.replace(url, { scroll: false });
      else router.push(url, { scroll: false });
    },
    [params, pathname, router, thisMonth],
  );

  const viewIndex = VIEWS.indexOf(view);
  const [savingOverlay, setSavingOverlay] = useSavingOverlay();
  return (
    <>
      <PageHeader
        title={BUDGETS.title}
        actions={
          view === "saving" ? (
            <Button variant="primary" icon="Plus" onClick={() => setSavingOverlay({ kind: "editor", goalId: null })}>
              {GOALS.newGoal}
            </Button>
          ) : (
            <>
              <MonthSwitcher month={month} options={options} onChange={(m) => go({ month: m, category: null })} />
              {/* Edit budgets is about the month's categories: only on Spending (as Android). */}
              {view === "spending" ? (
                <ButtonLink href={`/budgets/edit/?month=${month}`} icon="Edit">
                  {BUDGETS.edit}
                </ButtonLink>
              ) : null}
            </>
          )
        }
      />
      <div className={styles.viewBar}>
        <SegmentedControl
          label={BUDGETS.viewLabel}
          options={BUDGETS.views}
          selectedIndex={viewIndex}
          onSelect={(i) => go({ view: VIEWS[i]!, category: null, goal: null })}
          controls={VIEWS.map((v) => `budgets-${v}`)}
          className={styles.views}
        />
      </div>
      <div role="tabpanel" id={`budgets-${view}`} aria-label={BUDGETS.views[viewIndex]} className={styles.panel}>
        {view === "spending" ? (
          <Spending month={month} selectedCategory={params.get("category")} onSelectCategory={(id) => go({ category: id }, true)} />
        ) : view === "bills" ? (
          <Bills month={month} />
        ) : (
          <SavingView goalId={params.get("goal")} onOpenGoal={(id) => go({ goal: id }, true)} overlay={savingOverlay} setOverlay={setSavingOverlay} />
        )}
      </div>
    </>
  );
}

// ---------- Spending ----------

function Spending({ month, selectedCategory, onSelectCategory }: { month: string; selectedCategory: string | null; onSelectCategory: (id: string | null) => void }) {
  const budgets = useBudgets(month);
  const overview = useOverview(month);
  const wide = useMediaQuery("(min-width: 1024px)");
  const router = useRouter();
  // The bar piece that's selected (a category id or "other"); cleared on a new month.
  const [piece, setPiece] = useState<string | null>(null);
  const [pieceMonth, setPieceMonth] = useState(month);
  if (pieceMonth !== month) {
    setPieceMonth(month);
    setPiece(null);
  }
  const list = useRef<HTMLDivElement>(null);
  const budgetedOnlyPref = useBudgetedOnly();

  // Another month keeps the last one on screen (marked busy) until it arrives.
  const data = budgets.data;
  if (!data) {
    return budgets.error ? (
      <ErrorState message={budgets.error.readMessage} onRetry={() => void budgets.refetch()} retrying={budgets.isFetching} />
    ) : (
      <SkeletonList rows={7} label={BUDGETS.loading} />
    );
  }

  const lines = linesBySpent(data.lines);
  const summary = budgetSummary(data);
  const total = totalBudget(data);
  // "Only categories with budgets": offered only when the month has budgets (the Total budget card shows).
  const budgetedOnly = total !== null && budgetedOnlyPref;
  const allSegments = spendingSegments(data.lines);
  const segments = budgetedOnly ? spendingSegments(data.lines, true) : allSegments;
  // A row's bar piece; with the switch on, rows without a budget aren't in the bar (so never match a piece).
  const pieceOf = (l: BudgetLine): string | null => (budgetedOnly && !countsAsBudgeted(l) ? null : segmentKey(l));
  const selectedLine = wide ? lines.find((l) => l.categoryId === selectedCategory) ?? null : null;
  const uncategorizedCount = overview.data?.month === data.month ? overview.data.uncategorizedCount : null;

  const selectPiece = (key: string | null) => {
    setPiece(key);
    if (!key) return;
    const first = lines.find((l) => pieceOf(l) === key);
    const el = first ? list.current?.querySelector<HTMLElement>(`[data-category="${CSS.escape(first.categoryId)}"]`) : null;
    const reduced = typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
    el?.scrollIntoView?.({ block: "nearest", behavior: reduced ? "auto" : "smooth" });
  };

  const main = (
    <div className={styles.column} aria-busy={budgets.isPlaceholderData || undefined}>
      {budgets.error ? <InlineErrorBanner message={budgets.error.readMessage} onRetry={() => void budgets.refetch()} /> : null}
      {/* The month's subtitle: days left only (none for another month); the amounts are the Total budget card's. */}
      {summary.daysLeftText ? <p className={`${styles.summary} num`}>{summary.daysLeftText}</p> : null}
      {total ? <TotalBudgetCard t={total} /> : null}
      {allSegments.length ? (
        <SpendingBar
          spentText={categoriesSpentText(data.lines, budgetedOnly)}
          monthTitle={monthTitle(data.month)}
          segments={segments}
          selected={piece}
          onSelect={selectPiece}
          budgetedOnly={total !== null ? budgetedOnly : null}
          onBudgetedOnlyChange={(on) => {
            setPiece(null);
            setBudgetedOnly(on);
          }}
        />
      ) : null}
      {data.uncategorizedCents !== 0 ? <UncategorizedCard cents={data.uncategorizedCents} count={uncategorizedCount} /> : null}
      <div ref={list}>
        {lines.length === 0 ? (
          <EmptyState icon="Budgets" title={BUDGETS.emptyTitle} body={BUDGETS.emptyBody} actionLabel={BUDGETS.edit} onAction={() => router.push(`/budgets/edit/?month=${month}`)} />
        ) : wide ? (
          <CategoryTable month={data.month} lines={lines} piece={piece} pieceOf={pieceOf} selected={selectedLine?.categoryId ?? null} onSelect={onSelectCategory} />
        ) : (
          <CategoryList month={data.month} lines={lines} piece={piece} pieceOf={pieceOf} />
        )}
      </div>
      <ListCard>
        <NavigationRow
          title={BUDGETS.manageCategories}
          icon="Categories"
          href="/categories/"
          onClick={(e) => {
            e.preventDefault();
            router.push("/categories/");
          }}
        />
      </ListCard>
    </div>
  );
  if (!selectedLine) return main;
  return (
    <div className={styles.splitWrap}>
      <div className={styles.split}>
        {main}
        <CategoryPanel key={`${data.month}:${selectedLine.categoryId}`} month={data.month} line={selectedLine} onClose={() => onSelectCategory(null)} />
      </div>
    </div>
  );
}

function UncategorizedCard({ cents, count }: { cents: number; count: number | null }) {
  const amount = formatMoney(cents);
  return (
    <Link href="/review/" className={styles.uncategorized} aria-label={BUDGETS.reviewA11y(amount)}>
      <span className={styles.uncategorizedText}>
        <span>
          <span className={styles.strong}>{BUDGETS.uncategorized}</span> <span className={`${styles.muted} num`}>· {amount}</span>
        </span>
        {count !== null ? <span className={styles.caption}>{uncategorizedCaption(count)}</span> : null}
      </span>
      <span className={styles.reviewLink}>
        {BUDGETS.review}
        <Icon name="ChevronRight" size={16} />
      </span>
    </Link>
  );
}

/** Phone and tablet: Android's list. Each row opens that category's month. */
function CategoryList({ month, lines, piece, pieceOf }: { month: string; lines: readonly BudgetLine[]; piece: string | null; pieceOf: (l: BudgetLine) => string | null }) {
  return (
    <ListCard as="ul" aria-label={BUDGETS.categoryList} className={styles.list}>
      {lines.map((l) => {
        const d = budgetLineDisplay(l);
        return (
          <li key={l.categoryId} data-category={l.categoryId} className={piece !== null && piece !== pieceOf(l) ? styles.faded : undefined}>
            <BudgetProgressRow
              model={{ ...d, rollsOver: l.rollover && d.ofText !== null, swatchSlot: l.colorSlot, caption: d.ofText === null ? BUDGETS.trackOnly : undefined }}
              href={categoryMonthHref(month, l.categoryId)}
            />
          </li>
        );
      })}
    </ListCard>
  );
}

/** Desktop: wireframe 5's table. Selecting a row (its name, or anywhere on it) opens the category panel. */
function CategoryTable({
  month,
  lines,
  piece,
  pieceOf,
  selected,
  onSelect,
}: {
  month: string;
  lines: readonly BudgetLine[];
  piece: string | null;
  pieceOf: (l: BudgetLine) => string | null;
  selected: string | null;
  onSelect: (id: string | null) => void;
}) {
  return (
    <div className={styles.tableWrap}>
      <table className={styles.table}>
        <caption className="visually-hidden">{`${BUDGETS.categoryList}, ${monthTitle(month)}`}</caption>
        <thead>
          <tr>
            <th scope="col">{BUDGETS.colCategory}</th>
            <th scope="col" className={styles.progressCol}>
              {BUDGETS.colProgress}
            </th>
            <th scope="col" className={styles.end}>
              {BUDGETS.colSpent}
            </th>
            <th scope="col" className={styles.end}>
              {BUDGETS.colBudget}
            </th>
            <th scope="col" className={styles.end}>
              {BUDGETS.colLeft}
            </th>
          </tr>
        </thead>
        <tbody>
          {lines.map((l) => {
            const d = budgetLineDisplay(l);
            const on = selected === l.categoryId;
            const budgeted = d.ofText !== null && l.budgetCents !== null;
            return (
              <tr
                key={l.categoryId}
                data-category={l.categoryId}
                className={[styles.tr, on && styles.trOn, piece !== null && piece !== pieceOf(l) && styles.faded].filter(Boolean).join(" ")}
                onClick={(e) => {
                  if ((e.target as HTMLElement).closest("button, a")) return;
                  onSelect(on ? null : l.categoryId);
                }}
              >
                <th scope="row" className={styles.nameTh}>
                  <span className={styles.nameCell}>
                    <CategorySwatch slot={l.colorSlot} />
                    <button type="button" className={styles.nameButton} aria-pressed={on} aria-label={BUDGETS.select(l.categoryName)} onClick={() => onSelect(on ? null : l.categoryId)}>
                      {l.categoryName}
                    </button>
                    {budgeted && l.rollover ? <RollsOverChip /> : null}
                  </span>
                </th>
                <td>
                  {budgeted && d.percent !== null ? (
                    <BudgetProgressBar percent={d.percent} over={d.over} label={`${l.categoryName} budget`} valueText={budgetStatusLine(d)} />
                  ) : (
                    <span className={styles.caption}>{BUDGETS.trackOnly}</span>
                  )}
                </td>
                <td className={`${styles.end} ${styles.amount} num`}>{d.spentText}</td>
                <td className={`${styles.end} ${styles.muted} num`}>{budgeted ? formatMoneyShort(l.budgetCents!) : BUDGETS.noBudget}</td>
                <td className={`${styles.end} num`}>
                  {!budgeted || l.remainingCents === null ? (
                    <span className={styles.muted}>—</span>
                  ) : d.over ? (
                    <OverByText strong={false}>{d.statusText}</OverByText>
                  ) : (
                    formatMoney(l.remainingCents)
                  )}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

// ---------- Category panel (desktop): the month override and the month's transactions ----------

function CategoryPanel({ month, line, onClose }: { month: string; line: BudgetLine; onClose: () => void }) {
  const d = budgetLineDisplay(line);
  const monthName = monthTitle(month).split(" ")[0]!;
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => heading.current?.focus(), []);
  return (
    <aside className={styles.aside} aria-label={BUDGETS.panelLabel(line.categoryName)}>
      <div className={styles.asideHead}>
        <div className={styles.asideTitleRow}>
          <h2 ref={heading} tabIndex={-1} className={styles.asideTitle}>
            {line.categoryName}
          </h2>
          <IconButton icon="Close" label={BUDGETS.close} tone="muted" onClick={onClose} />
        </div>
        <p className={`${styles.small} num`}>{d.over ? <OverByText>{budgetStatusLine(d)}</OverByText> : <span className={styles.muted}>{budgetStatusLine(d)}</span>}</p>
        <MonthOverride key={`${line.budgetCents}`} month={month} monthName={monthName} line={line} />
        <div>
          <ButtonLink href={categoryMonthHref(month, line.categoryId)} variant="text" trailingIcon="ChevronRight" className={styles.pullLeft}>
            {BUDGETS.allPurchases}
          </ButtonLink>
        </div>
      </div>
      <PanelTransactions month={month} categoryId={line.categoryId} />
    </aside>
  );
}

/**
 * One month's budget for this category (web only; the API's month override). Saves on Enter or leaving the field (no
 * Done button); blank = No budget this month. "Restore $350" puts the category's every-month amount back.
 */
function MonthOverride({ month, monthName, line }: { month: string; monthName: string; line: BudgetLine }) {
  const categories = useCategories();
  const override = useMonthOverride();
  const toast = useToast();
  const original = line.budgetCents === null ? "" : moneyPlain(line.budgetCents);
  const [text, setText] = useState(original);
  const [error, setError] = useState<string | null>(null);
  const category = categories.data?.find((c) => c.id === line.categoryId);
  const overridden = category !== undefined && category.monthlyBudgetCents !== line.budgetCents;

  const commit = () => {
    const input = parseBudgetInput(text);
    if (input.kind === "invalid") {
      setError(BUDGETS.amountError);
      return;
    }
    const cents = input.kind === "amount" ? input.cents : null;
    if (cents === line.budgetCents) return;
    // mutateAsync, not mutate's per-call callbacks: saving on blur often happens as the panel closes (Close, another
    // row, the month switcher), and a failure must still be said.
    override.mutateAsync({ month, categoryId: line.categoryId, kind: "set", cents }).catch((e: { message: string }) => {
      setText(original);
      toast.show({ message: e.message });
    });
  };

  return (
    <div className={styles.override}>
      <MoneyField
        label={monthBudgetLabel(monthName)}
        value={text}
        onValueChange={(v) => {
          setText(v);
          setError(null);
        }}
        placeholder={BUDGETS.noBudget}
        error={error ?? undefined}
        onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === "Enter") commit();
        }}
        className={styles.overrideField}
      />
      <p className={styles.caption}>
        {monthOnlyNote(monthName)}
        {overridden ? (
          <>
            {" · "}
            <Button
              variant="text"
              size="small"
              className={styles.inlineButton}
              loading={override.isPending && override.variables?.kind === "restore"}
              onClick={() =>
                override.mutateAsync({ month, categoryId: line.categoryId, kind: "restore" }).catch((e: { message: string }) => toast.show({ message: e.message }))
              }
            >
              {restoreBudgetLabel(category.monthlyBudgetCents)}
            </Button>
          </>
        ) : null}
      </p>
    </div>
  );
}

/** The latest of what the budget line counts; a split shows only its part here, as on the category's page. */
function PanelTransactions({ month, categoryId }: { month: string; categoryId: string }) {
  const filter = useMemo(() => categoryFilter(month, categoryId), [month, categoryId]);
  const { categoryName } = lookups(useAllCategories().data, undefined, undefined);
  const txns = useTransactions(filter);
  const rows = txns.data?.pages.flatMap((p) => p.items).slice(0, PANEL_ROWS) ?? null;
  return (
    <section aria-label={BUDGETS.recent}>
      {rows === null ? (
        txns.error ? (
          <p className={styles.panelNote}>{txns.error.readMessage}</p>
        ) : (
          <SkeletonList rows={3} label={BUDGETS.recent} />
        )
      ) : rows.length === 0 ? (
        <p className={styles.panelNote}>{BUDGETS.noTransactions}</p>
      ) : (
        <ul className={styles.panelRows}>
          {rows.map((t) => {
            const part = categoryRowPart(t, categoryId, categoryName);
            return (
              <li key={t.id}>
                <Link href={categoryMonthHref(month, categoryId, t.id)} className={styles.panelRow}>
                  <span className={styles.panelRowText}>
                    <span className={styles.merchant}>{t.merchant}</span>
                    <span className={styles.caption}>{weekdayDate(t.date)}</span>
                    {part ? <span className={styles.caption}>{part.partOf}</span> : null}
                  </span>
                  <span className={`${styles.amount} num ${t.pending ? styles.muted : ""}`}>{part?.amount ?? formatMoney(t.amountCents)}</span>
                </Link>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
