"use client";

import { useId, useState } from "react";
import type { Goal, GoalEntry, GoalWriter } from "@/data/goals";
import { formatMoneyShort, GOAL_MAX_CENTS, goalEntryDisplay, goalRowDisplay, parseMoney, plainShort, positiveAmountText } from "@/display";
import { BudgetProgressRow, Button, ListCard, MoneyField, NavigationRow, Sheet, TextField, useToast } from "@/ui";
import { GOAL_FORM_ERRORS, GOALS } from "./strings";
import styles from "./Goals.module.css";

/**
 * Add money / Take money out (Android `GoalMoneySheet`): amount + optional note; the button says what it does
 * ("Add $50"). The dialog waits for the server (the goal's new total is the server's), so a failure keeps what was
 * typed. Enter in either field saves once the amount is good.
 */
export function MoneyDialog({ goal, takeOut, writer, onClose }: { goal: Goal; takeOut: boolean; writer: GoalWriter; onClose: () => void }) {
  const toast = useToast();
  const id = useId();
  const [amount, setAmount] = useState("");
  const [note, setNote] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const saved = formatMoneyShort(goal.savedCents);
  const label = error ? null : positiveAmountText(amount);

  const save = async () => {
    if (saving) return;
    const cents = parseMoney(amount);
    const problem =
      cents === null || cents <= 0
        ? GOALS.moneyError
        : cents > GOAL_MAX_CENTS
          ? GOAL_FORM_ERRORS.amountTooLarge
          : takeOut && cents > goal.savedCents
            ? GOALS.tooMuch(saved)
            : null;
    if (problem || cents === null) {
      setError(problem);
      return;
    }
    setSaving(true);
    const r = await writer.addEntry(goal.id, takeOut ? "withdrawal" : "one_time", cents, note);
    setSaving(false);
    if (!r.ok) {
      toast.show({ message: r.error.message });
      return;
    }
    onClose();
    const entry = r.value;
    toast.show({
      message: takeOut ? GOALS.takenMsg(formatMoneyShort(cents), goal.name) : GOALS.addedMsg(formatMoneyShort(cents), goal.name),
      actionLabel: GOALS.undo,
      onAction: () => void writer.removeEntry(goal.id, entry).then((u) => (u.ok ? undefined : toast.show({ message: u.error.message }))),
    });
  };

  const formId = `${id}-money`;
  return (
    <Sheet
      open
      onOpenChange={(o) => (o ? undefined : onClose())}
      title={takeOut ? GOALS.takeTitle(goal.name) : GOALS.addTitle(goal.name)}
      footer={
        <Button type="submit" form={formId} variant="primary" fullWidth loading={saving} loadingText={GOALS.saving}>
          {label === null ? (takeOut ? GOALS.takeOut : GOALS.addMoney) : takeOut ? GOALS.takeButton(label) : GOALS.addButton(label)}
        </Button>
      }
    >
      <form
        id={formId}
        noValidate
        className={styles.form}
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <div className={styles.block}>
          <MoneyField
            label={GOALS.moneyAmount}
            value={amount}
            onValueChange={(v) => {
              setAmount(v);
              setError(null);
            }}
            error={error ?? undefined}
            description={error ? undefined : takeOut ? GOALS.takeHint(saved) : GOALS.onPaper}
            autoFocus
          />
          {takeOut ? (
            <Button
              variant="text"
              size="small"
              className={styles.startButton}
              onClick={() => {
                setAmount(plainShort(goal.savedCents));
                setError(null);
              }}
            >
              {GOALS.takeAll(saved)}
            </Button>
          ) : null}
        </div>
        <TextField label={GOALS.moneyNote} value={note} onValueChange={setNote} placeholder={GOALS.moneyNotePlaceholder} maxLength={200} autoComplete="off" />
      </form>
    </Sheet>
  );
}

/** One history line (Android `GoalEntrySheet`): what it was, and "Remove this entry" (Undo in the toast). */
export function EntrySheet({ goal, entry, today, writer, onClose }: { goal: Goal; entry: GoalEntry; today: string; writer: GoalWriter; onClose: () => void }) {
  const toast = useToast();
  const d = goalEntryDisplay(entry, today);
  const remove = async () => {
    onClose();
    const r = await writer.removeEntry(goal.id, entry);
    if (!r.ok) {
      toast.show({ message: r.error.message });
      return;
    }
    toast.show({
      message: GOALS.entryRemoved(goal.name),
      actionLabel: GOALS.undo,
      onAction: () => void writer.restoreEntry(goal.id, entry).then((u) => (u.ok ? undefined : toast.show({ message: u.error.message }))),
    });
  };
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} title={`${d.title} ${d.amountText}`} subtitle={[d.dateText, d.note].filter(Boolean).join(" · ")}>
      <ListCard>
        <NavigationRow title={GOALS.entryRemove} subtitle={GOALS.entryRemoveNote(goal.name)} icon="Trash" showChevron={false} onClick={() => void remove()} />
      </ListCard>
    </Sheet>
  );
}

/** Completed goals (Android `CompletedGoalsSheet`): select one for its panel (and Reopen). */
export function CompletedSheet({ goals, onOpen, onClose }: { goals: readonly Goal[]; onOpen: (id: string) => void; onClose: () => void }) {
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} title={GOALS.completedTitle}>
      <ListCard as="ul" aria-label={GOALS.completedTitle} className={styles.list}>
        {goals.map((g) => {
          const d = goalRowDisplay(g);
          return (
            <li key={g.id}>
              <BudgetProgressRow
                model={{ name: d.name, spentText: d.savedText, ofText: d.ofText, statusText: d.statusText, over: false, percent: d.percent, accessibilityText: d.accessibilityText, done: d.reached, paused: d.savingPaused }}
                onClick={() => onOpen(g.id)}
              />
            </li>
          );
        })}
      </ListCard>
    </Sheet>
  );
}
