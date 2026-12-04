"use client";

import { useEffect, useRef, useState } from "react";
import type { Account } from "@/data/connections";
import { useGoalEntries, type Goal, type GoalEntry } from "@/data/goals";
import { GOAL_PENDING_PREFIX, goalEntryDisplay, goalHistoryWindow, goalPanelDisplay, type GoalPanelDisplay } from "@/display";
import { BudgetProgressBar, Button, Icon, IconButton, InfoNote, InlineErrorBanner, ListCard, NavigationRow, SkeletonList } from "@/ui";
import { GOALS } from "./strings";
import styles from "./Goals.module.css";

/** What the goal panel can ask for; the Saving view opens the dialogs and runs the writes. */
export interface GoalPanelActions {
  onAddMoney: () => void;
  onTakeOut: () => void;
  onEdit: () => void;
  onMarkComplete: () => void;
  onReopen: () => void;
  onTogglePause: () => void;
  onOpenEntry: (entry: GoalEntry) => void;
}

/** The panel's subtitle: why it isn't saving, or where the money sits (Android `GoalDetailSheet`). */
export function goalPanelSubtitle(d: GoalPanelDisplay): string {
  if (d.paused) return GOALS.savingPaused;
  return d.accountText ? GOALS.inAccount(d.accountText) : GOALS.noAccount;
}

/**
 * The goal panel's body (Android's goal sheet, in its order): progress, the paused / increase notes, the main
 * actions, Edit and Mark complete, then History. A side panel beside the goals on wide screens, a sheet below.
 */
export function GoalPanelBody({ goal, accounts, today, actions }: { goal: Goal; accounts: readonly Account[] | null; today: string; actions: GoalPanelActions }) {
  const d = goalPanelDisplay(goal, accounts);
  return (
    <div className={styles.panelContainer}>
      <div className={styles.panel}>
        <Progress d={d} />
        {d.savingPaused ? <InfoNote icon="Pause">{GOALS.pausedNote}</InfoNote> : null}
        {d.increaseText ? <InfoNote icon="Sync">{d.increaseText}</InfoNote> : null}
        <Actions d={d} actions={actions} />
        <History key={goal.id} goal={goal} today={today} completed={d.completed} onOpen={actions.onOpenEntry} />
      </div>
    </div>
  );
}

function Progress({ d }: { d: GoalPanelDisplay }) {
  return (
    <div className={styles.progress} role="group" aria-label={d.accessibilityText}>
      <p className={`${styles.saved} num`} aria-hidden="true">
        <strong>{d.savedText}</strong> <span>{d.ofText}</span>
      </p>
      <BudgetProgressBar percent={d.percent} muted={d.savingPaused} label={d.barLabel} valueText={d.barState} size="large" />
      {d.reached ? (
        <p className={styles.reached}>
          <Icon name="CheckCircle" size={18} />
          {d.progressLine}
        </p>
      ) : (
        <p className={`${styles.line} num`}>{d.progressLine}</p>
      )}
    </div>
  );
}

/**
 * Saving: Add money (primary) + Take money out, Pause / Resume, then Edit and Mark complete. Reached: Mark complete is
 * the next step (primary) + Take money out, then Edit and Add money. Completed: Reopen, then Edit.
 */
function Actions({ d, actions: a }: { d: GoalPanelDisplay; actions: GoalPanelActions }) {
  const completeNote = d.freesText ? GOALS.markCompleteNote(d.freesText) : GOALS.markCompleteNoteEmpty;
  const takeOut = (
    <Button icon="Minus" onClick={a.onTakeOut} disabled={!d.canTakeOut} fullWidth>
      {GOALS.takeOut}
    </Button>
  );
  return (
    <>
      {d.completed ? (
        <Button variant="primary" icon="Sync" onClick={a.onReopen} fullWidth>
          {GOALS.reopen}
        </Button>
      ) : d.reached ? (
        <div className={styles.actions}>
          <div className={styles.pair}>
            <Button variant="primary" icon="Check" onClick={a.onMarkComplete} fullWidth>
              {GOALS.markComplete}
            </Button>
            {takeOut}
          </div>
          <p className={styles.helper}>{completeNote}</p>
          <p className={styles.helper}>{GOALS.reachedPayHint}</p>
        </div>
      ) : (
        <div className={styles.actions}>
          <div className={styles.pair}>
            <Button variant="primary" icon="Plus" onClick={a.onAddMoney} fullWidth>
              {GOALS.addMoney}
            </Button>
            {takeOut}
          </div>
          {d.canPause ? (
            <Button icon={d.savingPaused ? "Play" : "Pause"} onClick={a.onTogglePause} fullWidth>
              {d.savingPaused ? GOALS.resume : GOALS.pause}
            </Button>
          ) : null}
        </div>
      )}
      <ListCard className={styles.rows}>
        {d.paused ? <NavigationRow title={GOALS.pickAccount} icon="Bank" accent onClick={a.onEdit} /> : null}
        <NavigationRow title={GOALS.edit} icon="Edit" onClick={a.onEdit} />
        {d.completed ? null : d.reached ? (
          <NavigationRow title={GOALS.addMoney} icon="Plus" showChevron={false} onClick={a.onAddMoney} />
        ) : (
          <NavigationRow title={GOALS.markComplete} subtitle={completeNote} icon="CheckCircle" showChevron={false} onClick={a.onMarkComplete} />
        )}
      </ListCard>
    </>
  );
}

/**
 * History: the newest few, "Show all (N)" (or "Show all" while older pages are on the server), then older pages load
 * as the list's end comes into view. A line opens "Remove this entry" (not while it's saving, or on a completed goal).
 */
function History({ goal, today, completed, onOpen }: { goal: Goal; today: string; completed: boolean; onOpen: (e: GoalEntry) => void }) {
  const entries = useGoalEntries(goal.id);
  const [showingAll, setShowingAll] = useState(false);
  const loaded = entries.data?.pages.flatMap((p) => p.items) ?? null;
  const serverHasMore = !!entries.hasNextPage;
  const w = goalHistoryWindow(loaded?.length ?? 0, showingAll, serverHasMore);
  const nextFailed = entries.isFetchNextPageError;
  const sentinel = useRef<HTMLDivElement>(null);
  const loadMore = w.hasMore && !entries.isFetchingNextPage && !nextFailed;
  const fetchNext = entries.fetchNextPage;

  useEffect(() => {
    const el = sentinel.current;
    if (!loadMore || !el || typeof IntersectionObserver === "undefined") return;
    const io = new IntersectionObserver((seen) => {
      if (seen.some((s) => s.isIntersecting)) void fetchNext();
    });
    io.observe(el);
    return () => io.disconnect();
  }, [loadMore, fetchNext]);

  return (
    <section className={styles.history} aria-labelledby={`history-${goal.id}`}>
      <h3 id={`history-${goal.id}`} className={styles.historyTitle}>
        {GOALS.history}
      </h3>
      {loaded === null ? (
        entries.error ? (
          <InlineErrorBanner message={entries.error.readMessage} onRetry={() => void entries.refetch()} />
        ) : (
          <SkeletonList rows={3} label={GOALS.historyLoading} />
        )
      ) : loaded.length === 0 ? (
        <p className={styles.helper}>{GOALS.historyEmpty}</p>
      ) : (
        <ListCard className={styles.rows}>
          <ul className={styles.entries} aria-labelledby={`history-${goal.id}`}>
            {loaded.slice(0, w.shown).map((e) => (
              <li key={e.id}>
                <HistoryItem entry={e} today={today} enabled={!completed && !e.id.startsWith(GOAL_PENDING_PREFIX)} onOpen={() => onOpen(e)} />
              </li>
            ))}
          </ul>
          {w.more > 0 || w.showAll ? (
            <NavigationRow title={w.showAll ? GOALS.historyShowAllMore : GOALS.historyShowAll(w.more)} trailingIcon="ChevronDown" onClick={() => setShowingAll(true)} />
          ) : null}
        </ListCard>
      )}
      {nextFailed && entries.error ? (
        <InlineErrorBanner message={entries.error.readMessage} onRetry={() => void entries.fetchNextPage()} />
      ) : entries.isFetchingNextPage ? (
        <SkeletonList rows={2} label={GOALS.historyLoadingMore} />
      ) : null}
      {loadMore ? <div ref={sentinel} className={styles.sentinel} aria-hidden="true" /> : null}
    </section>
  );
}

function HistoryItem({ entry, today, enabled, onOpen }: { entry: GoalEntry; today: string; enabled: boolean; onOpen: () => void }) {
  const d = goalEntryDisplay(entry, today);
  const content = (
    <>
      <span className={styles.entryText}>
        <span className={styles.entryTop}>
          <span className={styles.entryTitle}>{d.title}</span>
          <span className={`${styles.entryAmount} ${d.added ? "" : styles.entryAmountOut} num`}>{d.amountText}</span>
        </span>
        <span className={styles.entryMeta}>{[d.dateText, d.note].filter(Boolean).join(" · ")}</span>
      </span>
      {enabled ? <Icon name="ChevronRight" size={16} className={styles.chevron} /> : null}
    </>
  );
  if (!enabled) {
    return (
      <div className={styles.entry} role="group" aria-label={d.accessibilityText}>
        {content}
      </div>
    );
  }
  return (
    <button type="button" className={styles.entry} aria-label={d.accessibilityText} onClick={onOpen}>
      {content}
    </button>
  );
}

/** The wide-screen side panel: the goal's name (focused when it opens), where the money sits, Close. */
export function GoalAside({ goal, accounts, today, actions, onClose }: { goal: Goal; accounts: readonly Account[] | null; today: string; actions: GoalPanelActions; onClose: () => void }) {
  const d = goalPanelDisplay(goal, accounts);
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    heading.current?.focus();
  }, [goal.id]);
  return (
    <aside
      className={styles.aside}
      aria-labelledby={`goal-title-${goal.id}`}
      onKeyDown={(e) => {
        if (e.key === "Escape" && !e.defaultPrevented && e.currentTarget.contains(e.target as Node)) {
          e.preventDefault();
          onClose();
        }
      }}
    >
      <div className={styles.asideHead}>
        <div className={styles.asideTitles}>
          <h2 ref={heading} tabIndex={-1} id={`goal-title-${goal.id}`} className={styles.asideTitle}>
            {d.title}
          </h2>
          <p className={styles.asideSubtitle}>{goalPanelSubtitle(d)}</p>
        </div>
        <IconButton icon="Close" label={GOALS.close} tone="muted" onClick={onClose} />
      </div>
      <div className={styles.asideBody}>
        <GoalPanelBody goal={goal} accounts={accounts} today={today} actions={actions} />
      </div>
    </aside>
  );
}
