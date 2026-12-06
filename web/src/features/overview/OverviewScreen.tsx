"use client";

import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useMemo, useState } from "react";
import { familyOwnerName, useCapabilities } from "@/data/family";
import { useOverview, useRetirement, useSyncAll, type Overview, type Retirement } from "@/data/overview";
import { useCategories, useTxnWriter } from "@/data/transactions";
import type { Txn } from "@/data/txnFilter";
import {
  budgetLineDisplay,
  budgetSummary,
  connectionSyncDetail,
  connectionTitle,
  formatMoney,
  goalRowDisplay,
  monthTitle,
  overviewBudgetBarLabel as budgetBarLabel,
  overviewBudgetBarState as budgetBarState,
  overviewChooseA11y as chooseA11y,
  overviewConfirmA11y as confirmA11y,
  overviewConfirmed as confirmed,
  overviewFixA11y as fixA11y,
  overviewLoadErrorBody,
  overviewManageConnection as manageConnection,
  overviewReauthTitle as reauthTitle,
  overviewReviewCaption as reviewCaption,
  overviewReviewElsewhere,
  overviewReviewElsewhereAction,
  overviewReviewRowLine,
  overviewReviewTitle as reviewTitle,
  overviewSpentIn as spentIn,
  overviewSyncOutcome as syncMessage,
  recentMonths,
  retirementOverview,
  REVIEW_CAUGHT_UP_TITLE,
  reviewQueueCount,
  savingTotalText,
  suggestedCategoryId,
  topCategories,
  weekdayDate,
} from "@/display";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import { ACCOUNTS } from "@/features/accounts/strings";
import { FAMILY } from "@/features/family/strings";
import { PageHeader } from "@/shell/AppShell";
import { useAmountPeek, useHideBalances } from "@/shell/hideBalances";
import {
  BudgetProgressBar,
  BudgetProgressRow,
  Button,
  ButtonLink,
  Card,
  CaughtUpState,
  ConnectionStatusText,
  EmptyState,
  LinkBankCard,
  ErrorState,
  Icon,
  IconLink,
  InlineErrorBanner,
  MonthSwitcher,
  OverByText,
  PeekButton,
  PendingChip,
  SkeletonBlock,
  useMediaQuery,
  useToast,
  type BudgetRowModel,
} from "@/ui";
import { localToday } from "@/data/today";
import { overviewMonth } from "./month";
import { OVERVIEW } from "./strings";
import styles from "./OverviewScreen.module.css";

/** How many review rows Overview shows inline (Android's OVERVIEW_REVIEW_ROWS). */
const REVIEW_ROWS = 3;
/** The month picker's range: this month and the 11 before (Android's month sheet). */
const MONTH_OPTIONS = 12;

type Connection = Overview["connections"][number];
type Goal = Overview["goalsSummary"]["goals"][number];

/**
 * Overview (PLAN §3, wireframe 1; Android `feature/overview`): `?month=` picks the month (this month by default). Every
 * Android card in Android's order: re-auth first, Spent, Top categories, Saving, Review, Retirement (directly above
 * the account card, Matt's call), the account card. From 1024px the "act now" cards (Review, Saving) take the right
 * column. Every number is the server's; the screen only words it.
 */
export function OverviewScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const today = localToday();
  const thisMonth = today.slice(0, 7);
  const options = useMemo(() => recentMonths(today, MONTH_OPTIONS), [today]);
  const month = overviewMonth(params.get("month"), options, thisMonth);
  const wide = useMediaQuery("(min-width: 1024px)");

  const overview = useOverview(month);
  const retirement = useRetirement();
  const categories = useCategories();
  const sync = useSyncAll();
  const plaid = usePlaidLink();
  const toast = useToast();
  const writer = useTxnWriter();
  // Owner-only parts follow `/me` (all off while it loads); a member is told who does them.
  const { capabilities: caps, me } = useCapabilities();
  const ownerName = familyOwnerName(me, undefined) ?? FAMILY.ownerFallback;

  // Rows confirmed here that the server's preview may still hold (hidden at once; Android's hiddenIds).
  const [hidden, setHidden] = useState<ReadonlySet<string>>(() => new Set());
  const hide = (id: string, on: boolean) =>
    setHidden((s) => {
      const n = new Set(s);
      if (on) n.add(id);
      else n.delete(id);
      return n;
    });

  const pickMonth = useCallback(
    (m: string) => router.push(m === thisMonth ? pathname : `${pathname}?month=${m}`, { scroll: false }),
    [router, pathname, thisMonth],
  );

  const categoryName = (id: string) => categories.data?.find((c) => c.id === id)?.name ?? null;

  /** One click: keep the suggested category and mark it reviewed. Instant; back on failure; Undo in the toast. */
  const confirm = async (row: Txn, category: string) => {
    hide(row.id, true);
    const r = await writer.markReviewed(row);
    if (!r.ok) {
      hide(row.id, false);
      toast.show({ message: r.error.message });
      return;
    }
    toast.show({
      message: confirmed(row.merchant, category),
      actionLabel: "Undo",
      onAction: async () => {
        const u = await writer.restore(row);
        hide(row.id, false);
        if (!u.ok) toast.show({ message: u.error.message });
      },
    });
  };

  const runSync = () =>
    sync.mutate(undefined, {
      onSuccess: (o) => toast.show({ message: syncMessage(o) }),
      onError: (e) => toast.show({ message: e.readMessage }),
    });

  const data = overview.data;
  const body = (() => {
    if (!data) {
      return overview.error ? (
        <ErrorState message={overviewLoadErrorBody(overview.error)} onRetry={() => void overview.refetch()} retrying={overview.isFetching} />
      ) : (
        <OverviewSkeleton wide={wide} />
      );
    }
    if (data.connections.length === 0) {
      // Nothing linked yet. An owner: Link your bank, and (while they may join one) "Have an invite code?", so a new
      // spouse finds Join a family. A member: the owner links banks. While `/me` loads: nothing owner-only.
      if (caps.canManageBanks) {
        return (
          <div className={styles.noBank}>
            <LinkBankCard title={OVERVIEW.linkTitle} body={OVERVIEW.linkBody} onLink={plaid.link} preparing={isPreparing(plaid.preparing, { kind: "new" })} />
            {caps.canJoinFamily ? (
              <ButtonLink href="/join/" variant="text" icon="QrCode" fullWidth>
                {FAMILY.haveCode}
              </ButtonLink>
            ) : null}
          </div>
        );
      }
      if (me) return <EmptyState title={FAMILY.noBankTitle} body={FAMILY.noBankBody(ownerName)} icon="Bank" />;
      return <OverviewSkeleton wide={wide} />;
    }
    const current = data.month === thisMonth;
    const preview = data.reviewPreview.filter((t) => !hidden.has(t.id));
    const reviewCount = Math.max(0, data.needsReviewCount - data.reviewPreview.filter((t) => hidden.has(t.id)).length);
    const reauth = data.connections.filter((c) => c.status === "needs_reauth");
    const goals = current ? data.goalsSummary.goals : [];
    const cards = {
      spent: <SpentCard key="spent" data={data} current={current} />,
      top: <TopCategoriesCard key="top" data={data} />,
      saving: goals.length ? <SavingCard key="saving" goals={goals} total={savingTotalText(data.goalsSummary)} /> : null,
      review: (
        <ReviewCard
          key="review"
          count={reviewCount}
          elsewhere={data.needsReviewElsewhereCount ?? 0}
          uncategorized={data.uncategorizedCount}
          rows={preview.slice(0, REVIEW_ROWS)}
          categoryName={categoryName}
          onConfirm={confirm}
        />
      ),
      retirement: retirement.data ? <RetirementCard key="retirement" plan={retirement.data} /> : null,
      account: (
        <AccountCard key="account" connections={data.connections} now={overview.dataUpdatedAt ? new Date(overview.dataUpdatedAt) : new Date()} canFix={caps.canManageBanks} />
      ),
    };
    return (
      <div className={styles.page} aria-busy={overview.isPlaceholderData || undefined}>
        {overview.error ? <InlineErrorBanner message={overview.error.readMessage} onRetry={() => void overview.refetch()} /> : null}
        {/* A paused connection is the most urgent thing here: first, with the fix one click away. */}
        {reauth.map((c) => (
          <ReauthCard key={c.id} connection={c} canFix={caps.canManageBanks} ownerName={me && caps.canLeaveFamily ? ownerName : null} />
        ))}
        {wide ? (
          <div className={styles.columns}>
            <div className={styles.column}>
              {cards.spent}
              {cards.top}
              {cards.retirement}
              {cards.account}
            </div>
            <div className={styles.column}>
              {cards.review}
              {cards.saving}
            </div>
          </div>
        ) : (
          <div className={styles.column}>
            {cards.spent}
            {cards.top}
            {cards.saving}
            {cards.review}
            {cards.retirement}
            {cards.account}
          </div>
        )}
      </div>
    );
  })();

  return (
    <>
      <PageHeader
        title={OVERVIEW.title}
        actions={
          <>
            <MonthSwitcher month={month} options={options} onChange={pickMonth} />
            <Button icon="Sync" onClick={runSync} loading={sync.isPending} loadingText={OVERVIEW.syncing}>
              {OVERVIEW.syncNow}
            </Button>
          </>
        }
      />
      {body}
    </>
  );
}

// ---------- Cards ----------

function SpentCard({ data, current }: { data: Overview; current: boolean }) {
  const s = budgetSummary(data.budget);
  const monthName = monthTitle(data.month).split(" ")[0]!;
  return (
    <Card as="section" className={styles.spent} aria-labelledby="overview-spent">
      <div className={styles.spentHead}>
        <h2 id="overview-spent" className={styles.eyebrow}>
          {spentIn(monthName)}
        </h2>
        {s.daysLeftText ? <span className={styles.caption}>{s.daysLeftText}</span> : null}
      </div>
      <p className={styles.hero}>
        <span className={`${styles.heroAmount} num`}>{s.totalSpentText}</span> <span className={styles.caption}>{s.totalCaption}</span>
      </p>
      {s.hasBudgets ? (
        <>
          <BudgetProgressBar percent={s.percent} over={s.over} size="large" label={budgetBarLabel(monthName)} valueText={budgetBarState(s.percent, s.leftText)} />
          <p className={styles.budgetLine}>
            <span className="num">
              <strong>{s.spentText}</strong> <span className={styles.muted}>{s.ofText}</span>
            </span>
            {s.over ? <OverByText>{s.leftText}</OverByText> : <span className={`${styles.muted} num`}>{s.leftText}</span>}
          </p>
        </>
      ) : null}
      {current ? (
        <div>
          <ButtonLink href="/transactions/" variant="text" icon="Clock" className={styles.pullLeft}>
            {OVERVIEW.recent}
          </ButtonLink>
        </div>
      ) : null}
    </Card>
  );
}

function TopCategoriesCard({ data }: { data: Overview }) {
  const lines = topCategories(data.budget.lines);
  return (
    <section className={`${styles.listCard}`} aria-labelledby="overview-top">
      <div className={styles.listHead}>
        <h2 id="overview-top" className={styles.cardTitle}>
          {OVERVIEW.topCategories}
        </h2>
        <ButtonLink href={`/budgets/?month=${data.month}`} variant="text">
          {OVERVIEW.seeBudgets}
        </ButtonLink>
      </div>
      {lines.length === 0 ? (
        <p className={styles.emptyLine}>{OVERVIEW.topCategoriesEmpty}</p>
      ) : (
        <ul className={styles.rows}>
          {lines.map((l) => {
            const d = budgetLineDisplay(l);
            const model: BudgetRowModel = { ...d, rollsOver: l.rollover };
            return (
              <li key={l.categoryId}>
                <BudgetProgressRow model={model} showRollover={false} href={`/transactions/?month=${data.month}&category=${encodeURIComponent(l.categoryId)}`} />
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}

function SavingCard({ goals, total }: { goals: readonly Goal[]; total: string | null }) {
  return (
    <section className={styles.listCard} aria-labelledby="overview-saving">
      <div className={styles.listHead}>
        <div className={styles.listHeadText}>
          <h2 id="overview-saving" className={styles.cardTitle}>
            {OVERVIEW.saving}
          </h2>
          {total ? <p className={`${styles.caption} num`}>{total}</p> : null}
        </div>
        <ButtonLink href="/budgets/?view=saving" variant="text">
          {OVERVIEW.allGoals}
        </ButtonLink>
      </div>
      <ul className={styles.rows}>
        {goals.map((g) => {
          const d = goalRowDisplay(g);
          const model: BudgetRowModel = {
            name: d.name,
            spentText: d.savedText,
            ofText: d.ofText,
            statusText: d.statusText,
            over: false,
            percent: d.percent,
            accessibilityText: d.accessibilityText,
            done: d.reached,
            paused: d.savingPaused,
          };
          return (
            <li key={g.id}>
              <BudgetProgressRow model={model} href={`/budgets/?view=saving&goal=${encodeURIComponent(g.id)}`} />
            </li>
          );
        })}
      </ul>
    </section>
  );
}

function ReviewCard({
  count,
  elsewhere,
  uncategorized,
  rows,
  categoryName,
  onConfirm,
}: {
  count: number;
  /** Needs review on accounts not counted in Overview: the caught-up card says so and links to Review. */
  elsewhere: number;
  uncategorized: number;
  rows: readonly Txn[];
  categoryName: (id: string) => string | null;
  onConfirm: (row: Txn, category: string) => void;
}) {
  if (count === 0) {
    const detail = overviewReviewElsewhere(elsewhere);
    if (!detail) return <CaughtUpState text={OVERVIEW.caughtUp} />;
    return (
      <CaughtUpState
        text={REVIEW_CAUGHT_UP_TITLE}
        detail={detail}
        action={
          <ButtonLink href="/review/" variant="text">
            {overviewReviewElsewhereAction(elsewhere)}
          </ButtonLink>
        }
      />
    );
  }
  return (
    <section className={`${styles.listCard} ${styles.review}`} aria-labelledby="overview-review">
      <div className={styles.reviewHead}>
        <span className={styles.reviewTile} aria-hidden="true">
          <Icon name="CheckCircle" size={22} />
        </span>
        <div className={styles.reviewHeadText}>
          <h2 id="overview-review" className={styles.strong}>
            {reviewTitle(count)}
          </h2>
          <p className={styles.caption}>{reviewCaption(uncategorized)}</p>
        </div>
        {/* The whole band opens Review (the link's hit area covers it). */}
        <Link href="/review/" className={styles.reviewAll} aria-label={`${OVERVIEW.reviewAll}, ${reviewQueueCount(count)}`}>
          {OVERVIEW.reviewAll}
          <Icon name="ChevronRight" size={16} />
        </Link>
      </div>
      <ul className={styles.rows}>
        {rows.map((t) => (
          <ReviewRow key={t.id} row={t} categoryName={categoryName} onConfirm={onConfirm} />
        ))}
      </ul>
    </section>
  );
}

function ReviewRow({ row, categoryName, onConfirm }: { row: Txn; categoryName: (id: string) => string | null; onConfirm: (row: Txn, category: string) => void }) {
  const suggestedId = suggestedCategoryId(row);
  const suggested = suggestedId ? categoryName(suggestedId) : null;
  const date = weekdayDate(row.date);
  const href = `/review/?id=${encodeURIComponent(row.id)}`;
  return (
    <li className={styles.reviewItem}>
      <div className={styles.reviewRow}>
        <Link href={href} className={styles.reviewBody}>
          <span className={styles.reviewText}>
            <span className={styles.merchant}>{row.merchant}</span>
            <span className={styles.caption}>{overviewReviewRowLine(suggested, date)}</span>
            {row.pending ? (
              <span className={styles.chipLine}>
                <PendingChip />
              </span>
            ) : null}
          </span>
          <span className={`${styles.amount} num ${row.pending ? styles.muted : ""}`}>{formatMoney(row.amountCents)}</span>
        </Link>
        <span className={styles.reviewAction}>
          {suggested ? (
            <Button size="small" icon="Check" emphasis aria-label={confirmA11y(row.merchant, suggested)} onClick={() => onConfirm(row, suggested)}>
              {OVERVIEW.confirm}
            </Button>
          ) : (
            <ButtonLink href={href} size="small" aria-label={chooseA11y(row.merchant)}>
              {OVERVIEW.choose}
            </ButtonLink>
          )}
        </span>
      </div>
    </li>
  );
}

/**
 * Retirement, directly above the account card: today's balance and the monthly income after tax; one link. With Hide
 * balances on, the amounts are masked and an Eye beside the balance peeks them; the Eye is its own button over the
 * card's stretched link, so a click anywhere else still opens Retirement.
 */
function RetirementCard({ plan }: { plan: Retirement }) {
  const [hideBalances] = useHideBalances();
  const peek = useAmountPeek<"retirement">(hideBalances);
  const o = plan.people.length ? retirementOverview(plan.projection, peek.visibility("retirement")) : null;
  if (!o) {
    return (
      <Card as="section" title={OVERVIEW.retirementTitle} className={styles.retirementSetUp}>
        <p className={styles.bodyMuted}>{OVERVIEW.retirementBody}</p>
        <div>
          <ButtonLink href="/retirement/" variant="text" icon="Plus" aria-label={OVERVIEW.retirementAddA11y} className={styles.pullLeft}>
            {OVERVIEW.retirementAdd}
          </ButtonLink>
        </div>
      </Card>
    );
  }
  const peeking = peek.peeking === "retirement";
  return (
    <div className={styles.retirement}>
      <Link href="/retirement/" className={`${styles.retirementHead} ${styles.retirementLink}`} aria-label={o.description}>
        <span className={styles.eyebrow}>{o.title}</span>
        <Icon name="ChevronRight" size={20} className={styles.mutedIcon} />
      </Link>
      <span className={styles.retirementBalanceLine}>
        <span className={`${styles.retirementAmount} num`} aria-hidden="true">
          {o.balance}
        </span>
        {peek.masked ? <PeekButton peeking={peeking} onClick={() => peek.toggle("retirement")} className={styles.retirementEye} /> : null}
      </span>
      <span className={`${styles.small} num`} aria-hidden="true">
        <strong>{o.monthly}</strong> <span className={styles.muted}>{o.rest}</span>
      </span>
      {peek.masked ? (
        <span className="visually-hidden" aria-live="polite">
          {peeking ? o.description : ""}
        </span>
      ) : null}
    </div>
  );
}

/** Re-auth surfaced first: warning tile, what's wrong, one click to fix it. */
/** [ownerName]: a family member's owner (who reconnects it); null while `/me` loads (nothing owner-only shows). */
function ReauthCard({ connection, canFix, ownerName }: { connection: Connection; canFix: boolean; ownerName: string | null }) {
  const plaid = usePlaidLink();
  const name = connectionTitle(connection);
  return (
    <Card as="section" className={styles.reauth} aria-labelledby={`reauth-${connection.id}`}>
      <div className={styles.reauthHead}>
        <span className={styles.warningTile} aria-hidden="true">
          <Icon name="Warning" size={22} />
        </span>
        <div>
          <h2 id={`reauth-${connection.id}`} className={styles.strong}>
            {reauthTitle(name)}
          </h2>
          <p className={styles.caption}>{OVERVIEW.reauthBody}</p>
        </div>
      </div>
      {/* Plaid Link in update mode, right here (one click, as Android). A family member: the owner reconnects it. */}
      {canFix ? (
        <Button
          variant="primary"
          fullWidth
          aria-label={fixA11y(name)}
          onClick={() => plaid.fix(connection.id)}
          loading={isPreparing(plaid.preparing, { kind: "fix", itemId: connection.id })}
          loadingText={ACCOUNTS.openingPlaid}
        >
          {OVERVIEW.reauthAction}
        </Button>
      ) : ownerName ? (
        <p className={styles.caption}>{FAMILY.ownerFixes(ownerName)}</p>
      ) : null}
    </Card>
  );
}

function AccountCard({ connections, now, canFix }: { connections: readonly Connection[]; now: Date; canFix: boolean }) {
  const plaid = usePlaidLink();
  return (
    <ul className={`${styles.listCard} ${styles.rows}`} aria-label={OVERVIEW.syncSection}>
      {connections.map((c) => {
        const name = connectionTitle(c);
        const reauth = c.status === "needs_reauth";
        return (
          <li key={c.id} className={styles.syncRow}>
            <Icon name="Accounts" size={22} className={styles.mutedIcon} />
            <span className={styles.syncText}>
              <span className={styles.syncTitle}>{name}</span>
              <ConnectionStatusText state={reauth ? "needs_reauth" : "connected"} detail={reauth ? null : connectionSyncDetail(c, now)} compact />
            </span>
            {reauth && canFix ? (
              <Button
                size="small"
                aria-label={fixA11y(name)}
                onClick={() => plaid.fix(c.id)}
                loading={isPreparing(plaid.preparing, { kind: "fix", itemId: c.id })}
                loadingText={ACCOUNTS.openingPlaid}
              >
                {OVERVIEW.fix}
              </Button>
            ) : (
              <IconLink href="/accounts/" icon="ChevronRight" outlined label={manageConnection(name)} />
            )}
          </li>
        );
      })}
    </ul>
  );
}

// ---------- Loading ----------

/** The first load: the Spent, Top categories and Review cards' shapes (Android's OverviewSkeleton). */
function OverviewSkeleton({ wide }: { wide: boolean }) {
  const spent = (
    <Card className={styles.skeletonCard}>
      <div className={styles.skeletonRow}>
        <SkeletonBlock width="7.5rem" height="0.75rem" />
        <SkeletonBlock width="4.5rem" height="0.75rem" strong={false} />
      </div>
      <div className={styles.skeletonRow}>
        <SkeletonBlock width="9.5rem" height="2rem" shape="control" />
        <SkeletonBlock width="5.5rem" height="0.75rem" strong={false} />
      </div>
      <SkeletonBlock height="0.625rem" />
      <div className={styles.skeletonRow}>
        <SkeletonBlock width="8rem" height="0.75rem" />
        <SkeletonBlock width="5rem" height="0.75rem" strong={false} />
      </div>
    </Card>
  );
  const top = (
    <div className={styles.listCard}>
      <div className={`${styles.skeletonRow} ${styles.skeletonHead}`}>
        <SkeletonBlock width="8.25rem" height="1rem" />
        <SkeletonBlock width="4.5rem" height="0.75rem" strong={false} />
      </div>
      <div className={styles.rows}>
        {["7rem", "5.25rem", "8rem", "6rem"].map((w, i) => (
          <div key={w} className={styles.skeletonLine}>
            <div className={styles.skeletonCol}>
              <SkeletonBlock width={w} height="0.75rem" />
              <SkeletonBlock height="0.375rem" />
            </div>
            <div className={`${styles.skeletonCol} ${styles.skeletonEnd}`}>
              <SkeletonBlock width={i % 2 === 0 ? "7rem" : "6rem"} height="0.75rem" />
              <SkeletonBlock width="4.5rem" height="0.625rem" strong={false} />
            </div>
          </div>
        ))}
      </div>
    </div>
  );
  const review = (
    <div className={styles.listCard}>
      <div className={`${styles.skeletonRow} ${styles.skeletonHead}`}>
        <SkeletonBlock width="2.5rem" height="2.5rem" strong={false} />
        <div className={styles.skeletonCol}>
          <SkeletonBlock width="9rem" height="0.875rem" />
          <SkeletonBlock width="11.5rem" height="0.625rem" strong={false} />
        </div>
      </div>
      <div className={styles.rows}>
        {["7.5rem", "6rem"].map((w) => (
          <div key={w} className={styles.skeletonLine}>
            <div className={styles.skeletonCol}>
              <SkeletonBlock width={w} height="0.75rem" />
              <SkeletonBlock width="9.5rem" height="0.625rem" strong={false} />
            </div>
            <SkeletonBlock width="3.5rem" height="0.75rem" />
            <SkeletonBlock width="5rem" height="2rem" strong={false} shape="control" />
          </div>
        ))}
      </div>
    </div>
  );
  return (
    <div role="status" aria-label={OVERVIEW.loading} className={styles.skeleton}>
      {wide ? (
        <div className={styles.columns}>
          <div className={styles.column}>
            {spent}
            {top}
          </div>
          <div className={styles.column}>{review}</div>
        </div>
      ) : (
        <div className={styles.column}>
          {spent}
          {top}
          {review}
        </div>
      )}
    </div>
  );
}
