"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useMemo } from "react";
import { familyOwnerName, useCapabilities } from "@/data/family";
import { useOverview, useRetirement, useSyncAll, type Overview, type Retirement } from "@/data/overview";
import { useUpcoming } from "@/data/upcoming";
import {
  budgetLineDisplay,
  budgetSummary,
  connectionTitle,
  goalRowDisplay,
  monthTitle,
  overviewBudgetBarLabel as budgetBarLabel,
  overviewBudgetBarState as budgetBarState,
  overviewFixA11y as fixA11y,
  overviewLoadErrorBody,
  overviewReauthTitle as reauthTitle,
  overviewSpentCardLink,
  overviewSpentIn as spentIn,
  overviewSyncOutcome as syncMessage,
  retirementOverview,
  savingTotalText,
  spendingChart,
  topCategories,
  upcomingCard,
  YEAR_REVIEW,
} from "@/display";
import { AccountCard } from "./AccountCard";
import { SpentCard as MonthSpentCard } from "../spent/SpentCard";
import { yearHref } from "../year/yearHref";
import { UpcomingCard } from "../upcoming/UpcomingCard";
import { UpcomingSeriesSheet, useUpcomingSeries } from "../upcoming/UpcomingSheet";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import { ACCOUNTS } from "@/features/accounts/strings";
import { FAMILY } from "@/features/family/strings";
import { PageHeader } from "@/shell/AppShell";
import { useAmountPeek, useHideBalances } from "@/shell/hideBalances";
import {
  BudgetProgressRow,
  Button,
  ButtonLink,
  Card,
  EmptyState,
  LinkBankCard,
  ErrorState,
  Icon,
  IconLink,
  InlineErrorBanner,
  MonthSwitcher,
  PeekButton,
  SkeletonBlock,
  useMediaQuery,
  useToast,
  type BudgetRowModel,
} from "@/ui";
import { localToday } from "@/data/today";
import { monthOptions, overviewHref, overviewMonth } from "./month";
import { categoryMonthHref } from "../budgets/categoryMonth";
import { OVERVIEW } from "./strings";
import styles from "./OverviewScreen.module.css";

/** The month picker's range: this month and the 11 before (Android's month sheet); further back on an older month, from Year in review. */
const MONTH_OPTIONS = 12;

type Connection = Overview["connections"][number];
type Goal = Overview["goalsSummary"]["goals"][number];

/**
 * Overview (PLAN §3, wireframe 1; Android `feature/overview`): `?month=` picks the month (this month by default). Every
 * Android card in Android's order: re-auth first, Spent (its link says how many need review), Top categories, Upcoming
 * (this month only; hidden when nothing recurs), Saving, Retirement (directly above the account card, Matt's call), the
 * account card. From 1024px Upcoming stays under Top categories and Saving, Retirement and the account card take the
 * right column. Every number is the server's; the screen only words it.
 */
export function OverviewScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const today = localToday();
  const thisMonth = today.slice(0, 7);
  const month = overviewMonth(params.get("month"), thisMonth);
  const options = useMemo(() => monthOptions(today, MONTH_OPTIONS, month), [today, month]);
  const wide = useMediaQuery("(min-width: 1024px)");

  const overview = useOverview(month);
  const retirement = useRetirement();
  // Upcoming is about today: fetched and shown on the current month only (plan §0).
  const upcoming = useUpcoming(month === thisMonth);
  const series = useUpcomingSeries(upcoming.query.data);
  const sync = useSyncAll();
  const plaid = usePlaidLink();
  const toast = useToast();
  // Owner-only parts follow `/me` (all off while it loads); a member is told who does them.
  const { capabilities: caps, me } = useCapabilities();
  const ownerName = familyOwnerName(me, undefined) ?? FAMILY.ownerFallback;

  const pickMonth = useCallback((m: string) => router.push(overviewHref(m, thisMonth), { scroll: false }), [router, thisMonth]);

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
    const reauth = data.connections.filter((c) => c.status === "needs_reauth");
    const goals = current ? data.goalsSummary.goals : [];
    const upcomingModel = upcomingCard(
      current ? { value: upcoming.query.data, readError: upcoming.query.error?.readMessage ?? null } : null,
      upcoming.today,
      current,
    );
    const cards = {
      spent: <SpentCard key="spent" data={data} current={current} />,
      top: <TopCategoriesCard key="top" data={data} />,
      upcoming: upcomingModel ? (
        <UpcomingCard
          key="upcoming"
          card={upcomingModel}
          onOpen={series.open}
          onRetry={() => void upcoming.query.refetch()}
          retrying={upcoming.query.isFetching}
        />
      ) : null,
      saving: goals.length ? <SavingCard key="saving" goals={goals} total={savingTotalText(data.goalsSummary)} /> : null,
      retirement: retirement.data ? <RetirementCard key="retirement" plan={retirement.data} /> : null,
      account: (
        <AccountCard
          key="account"
          connections={data.connections}
          now={overview.dataUpdatedAt ? new Date(overview.dataUpdatedAt) : new Date()}
          canFix={caps.canManageBanks}
          ownerName={me && caps.canLeaveFamily ? ownerName : null}
        />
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
              {cards.upcoming}
            </div>
            <div className={styles.column}>
              {cards.saving}
              {cards.retirement}
              {cards.account}
            </div>
          </div>
        ) : (
          <div className={styles.column}>
            {cards.spent}
            {cards.top}
            {cards.upcoming}
            {cards.saving}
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
            <IconLink icon="Calendar" label={YEAR_REVIEW.title} outlined href={yearHref(Number(month.slice(0, 4)), month, thisMonth)} />
            <Button icon="Sync" onClick={runSync} loading={sync.isPending} loadingText={OVERVIEW.syncing}>
              {OVERVIEW.syncNow}
            </Button>
          </>
        }
      />
      {body}
      <UpcomingSeriesSheet list={upcoming.query.data} today={upcoming.today} id={series.openId} onClose={series.close} onNotRecurring={series.notRecurring} />
    </>
  );
}

// ---------- Cards ----------

function SpentCard({ data, current }: { data: Overview; current: boolean }) {
  const s = budgetSummary(data.budget);
  const monthName = monthTitle(data.month).split(" ")[0]!;
  const link = overviewSpentCardLink(data.needsReviewCount, current);
  const chart = spendingChart(data.spendingDays, data.month, current);
  return (
    <MonthSpentCard
      id="overview-spent"
      heading={spentIn(monthName)}
      daysLeft={s.daysLeftText}
      amount={s.totalSpentText}
      caption={s.totalCaption}
      chart={chart}
      chartKey={data.month}
      budget={
        s.hasBudgets
          ? {
              percent: s.percent,
              over: s.over,
              barLabel: budgetBarLabel(monthName),
              barState: budgetBarState(s.percent, s.leftText),
              line: (
                <>
                  <strong>{s.spentText}</strong> <span className={styles.muted}>{s.ofText}</span>
                </>
              ),
              status: s.leftText,
            }
          : null
      }
    >
      {link ? (
        <div>
          {/* "3 transactions need review" opens Transactions › Needs review for this month; else the recent list. */}
          <ButtonLink
            href={link.opensReview ? `/transactions/?month=${data.month}&review=1` : "/transactions/"}
            variant="text"
            icon={link.opensReview ? "CheckCircle" : "Clock"}
            className={styles.pullLeft}
            aria-label={link.opensReview ? link.accessibilityLabel : undefined}
          >
            {link.label}
          </ButtonLink>
        </div>
      ) : null}
    </MonthSpentCard>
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
                <BudgetProgressRow model={model} showRollover={false} href={categoryMonthHref(data.month, l.categoryId, undefined, "overview")} />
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
      {/* The chevron is centered on the whole card; the Eye ends the balance line, left of it. */}
      <div className={styles.retirementBody}>
        <Link href="/retirement/" className={styles.retirementLink} aria-label={o.description}>
          <span className={styles.eyebrow}>{o.title}</span>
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
      </div>
      <Icon name="ChevronRight" size={20} className={`${styles.mutedIcon} ${styles.retirementChevron}`} />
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

// ---------- Loading ----------

/** The first load: the Spent and Top categories cards' shapes (Android's OverviewSkeleton). */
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
  return (
    <div role="status" aria-label={OVERVIEW.loading} className={styles.skeleton}>
      {wide ? (
        <div className={styles.columns}>
          <div className={styles.column}>
            {spent}
            {top}
          </div>
        </div>
      ) : (
        <div className={styles.column}>
          {spent}
          {top}
        </div>
      )}
    </div>
  );
}
