"use client";

import { useState } from "react";
import { useConnections } from "@/data/connections";
import { useGoalWriter, useGoals, type Goal, type GoalEntry } from "@/data/goals";
import { useOverview } from "@/data/overview";
import { goalPanelDisplay, goalRowDisplay, savingTotalText } from "@/display";
import { BudgetProgressRow, ErrorState, Icon, InlineErrorBanner, ListCard, NavigationRow, Sheet, SkeletonList, useMediaQuery, useToast } from "@/ui";
import { localToday } from "@/data/today";
import { useIntent } from "@/shell/intents";
import { CompletedSheet, EntrySheet, MoneyDialog } from "./GoalDialogs";
import { GoalEditor } from "./GoalEditor";
import { GoalAside, GoalPanelBody, goalPanelSubtitle, type GoalPanelActions } from "./GoalPanel";
import { GOALS } from "./strings";
import styles from "./Goals.module.css";

/** What's open over Budgets › Saving: at most one dialog at a time (Android's one sheet at a time). */
export type SavingOverlay =
  | { kind: "editor"; goalId: string | null }
  | { kind: "money"; goalId: string; takeOut: boolean }
  | { kind: "entry"; goalId: string; entry: GoalEntry }
  | { kind: "completed" }
  | null;

/** Budgets' header holds "New goal"; the Saving view opens it. */
export function useSavingOverlay() {
  return useState<SavingOverlay>(null);
}

const holdsMoney = (g: Goal) => g.status === "active" || g.status === "reached";

/**
 * Budgets › Saving (Android `SavingSection` + `GoalSheets`, wireframe 7): one progress row per active or reached goal,
 * "Completed goals N", "New goal". Selecting a goal opens its panel (`?goal=`): beside the list from 1024px, a sheet
 * below (where a dialog opened from it replaces it until it closes, as on Android). Money is set aside on paper.
 */
export function SavingView({
  goalId,
  onOpenGoal,
  overlay,
  setOverlay,
}: {
  goalId: string | null;
  onOpenGoal: (id: string | null) => void;
  overlay: SavingOverlay;
  setOverlay: (o: SavingOverlay) => void;
}) {
  const goals = useGoals();
  const connections = useConnections();
  const today = localToday();
  const summary = useOverview(today.slice(0, 7)).data?.goalsSummary ?? null;
  const writer = useGoalWriter();
  const toast = useToast();
  const wide = useMediaQuery("(min-width: 1024px)");
  // The panel was opened from Completed goals: closing it goes back there (Android `fromCompleted`).
  const [fromCompleted, setFromCompleted] = useState(false);
  const accounts = connections.data?.flatMap((c) => c.accounts) ?? null;
  // The command palette's "Add money to Couch" (it has opened `?goal=` too).
  useIntent("addMoney", ({ goalId }) => setOverlay({ kind: "money", goalId, takeOut: false }));

  const list = goals.data;
  if (!list) {
    return goals.error ? (
      <ErrorState message={goals.error.readMessage} onRetry={() => void goals.refetch()} retrying={goals.isFetching} />
    ) : (
      <SkeletonList rows={3} label={GOALS.loading} />
    );
  }

  const rows = list.filter(holdsMoney);
  const completed = list.filter((g) => g.status === "completed");
  const open = goalId ? (list.find((g) => g.id === goalId) ?? null) : null;
  const totalText = summary ? savingTotalText(summary) : null;

  const closePanel = () => {
    onOpenGoal(null);
    if (fromCompleted) {
      setFromCompleted(false);
      setOverlay({ kind: "completed" });
    }
  };

  const say = (message: string, undo?: () => Promise<{ ok: boolean; error?: { message: string } }>) =>
    toast.show({
      message,
      ...(undo
        ? {
            actionLabel: GOALS.undo,
            onAction: () =>
              void undo().then((r) => {
                if (!r.ok && r.error) toast.show({ message: r.error.message });
              }),
          }
        : {}),
    });

  const actionsFor = (g: Goal): GoalPanelActions => ({
    onAddMoney: () => setOverlay({ kind: "money", goalId: g.id, takeOut: false }),
    onTakeOut: () => setOverlay({ kind: "money", goalId: g.id, takeOut: true }),
    onEdit: () => setOverlay({ kind: "editor", goalId: g.id }),
    onOpenEntry: (entry) => setOverlay({ kind: "entry", goalId: g.id, entry }),
    onMarkComplete: () => {
      onOpenGoal(null);
      void writer.setStatus(g.id, "completed").then((r) =>
        r.ok ? say(GOALS.completedMsg(g.name), () => writer.setStatus(g.id, "active")) : say(r.error.message),
      );
    },
    onReopen: () => void writer.setStatus(g.id, "active").then((r) => say(r.ok ? GOALS.reopenedMsg(g.name) : r.error.message)),
    onTogglePause: () => {
      const pause = !g.paused;
      void writer
        .setPaused(g.id, pause)
        .then((r) => (r.ok ? say(pause ? GOALS.pausedMsg(g.name) : GOALS.resumedMsg(g.name), () => writer.setPaused(g.id, !pause)) : say(r.error.message)));
    },
  });

  const overlayGoal = overlay && "goalId" in overlay && overlay.goalId ? (list.find((g) => g.id === overlay.goalId) ?? null) : null;

  const listCard = (
    <div className={styles.saving}>
      <div className={styles.sectionHead}>
        <h2 className={styles.sectionTitle}>{GOALS.section}</h2>
        {totalText ? (
          <span className={`${styles.total} num`}>
            <Icon name="Savings" size={16} />
            <span>
              <span className="visually-hidden">{GOALS.total}: </span>
              {totalText}
            </span>
          </span>
        ) : null}
      </div>
      {goals.error ? <InlineErrorBanner message={goals.error.readMessage} onRetry={() => void goals.refetch()} /> : null}
      <ListCard className={styles.rows}>
        <ul className={styles.list} aria-label={GOALS.list}>
          {rows.map((g) => {
            const d = goalRowDisplay(g);
            return (
              <li key={g.id}>
                <BudgetProgressRow
                  model={{ name: d.name, spentText: d.savedText, ofText: d.ofText, statusText: d.statusText, over: false, percent: d.percent, accessibilityText: d.accessibilityText, done: d.reached, paused: d.savingPaused }}
                  onClick={() => {
                    setFromCompleted(false);
                    onOpenGoal(g.id);
                  }}
                  current={wide && g.id === goalId}
                />
              </li>
            );
          })}
        </ul>
        {completed.length ? (
          <NavigationRow title={GOALS.completedTitle} icon="CheckCircle" trailing={String(completed.length)} onClick={() => setOverlay({ kind: "completed" })} />
        ) : null}
        <NavigationRow title={GOALS.newGoal} icon="Plus" accent showChevron={false} onClick={() => setOverlay({ kind: "editor", goalId: null })} />
      </ListCard>
      {rows.length === 0 ? <p className={styles.hint}>{GOALS.empty}</p> : null}
    </div>
  );

  return (
    <>
      {wide && open ? (
        <div className={styles.splitWrap}>
          <div className={styles.split}>
            {listCard}
            <GoalAside key={open.id} goal={open} accounts={accounts} today={today} actions={actionsFor(open)} onClose={closePanel} />
          </div>
        </div>
      ) : (
        listCard
      )}
      {!wide && open ? (
        <Sheet
          open={overlay === null}
          onOpenChange={(o) => (o ? undefined : closePanel())}
          title={open.name}
          subtitle={goalPanelSubtitle(goalPanelDisplay(open, accounts))}
          variant="panel"
        >
          <GoalPanelBody goal={open} accounts={accounts} today={today} actions={actionsFor(open)} />
        </Sheet>
      ) : null}
      {overlay?.kind === "editor" ? (
        <GoalEditor
          goal={overlay.goalId ? overlayGoal : null}
          connections={connections.data ?? []}
          writer={writer}
          onClose={() => setOverlay(null)}
          onDone={(message) => {
            setOverlay(null);
            say(message);
          }}
          onDeleted={() => {
            setOverlay(null);
            onOpenGoal(null);
          }}
        />
      ) : null}
      {overlay?.kind === "money" && overlayGoal ? <MoneyDialog goal={overlayGoal} takeOut={overlay.takeOut} writer={writer} onClose={() => setOverlay(null)} /> : null}
      {overlay?.kind === "entry" && overlayGoal ? <EntrySheet goal={overlayGoal} entry={overlay.entry} today={today} writer={writer} onClose={() => setOverlay(null)} /> : null}
      {overlay?.kind === "completed" ? (
        <CompletedSheet
          goals={completed}
          onClose={() => setOverlay(null)}
          onOpen={(id) => {
            setOverlay(null);
            setFromCompleted(true);
            onOpenGoal(id);
          }}
        />
      ) : null}
    </>
  );
}
