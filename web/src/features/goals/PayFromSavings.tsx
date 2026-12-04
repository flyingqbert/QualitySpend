"use client";

import { useState } from "react";
import { useGoals, useGoalWriter, type Goal } from "@/data/goals";
import type { TxnWriter } from "@/data/transactions";
import type { Txn } from "@/data/txnFilter";
import { canPayFromSavings, GOAL_PENDING_PREFIX, goalPayment, moneyLeftDisplay, paidFromAccessibilityText, paidFromAmountText, paidFromText, payPickerSubtitle } from "@/display";
import { Button, Icon, NavigationRow, OptionGroup, OptionRow, Sheet, useToast } from "@/ui";
import { PAY } from "./strings";
import styles from "./Goals.module.css";

/**
 * "Pay from savings" on the transaction detail (Android `TransactionDetailScreen` + `TransactionDetailViewModel.pay`):
 * open the purchase, select the row, select a goal. The row then reads "Paid from Couch" with Remove. A goal that had
 * reached its target and still holds money asks Keep / Take out; a goal still saving keeps what's left; an emptied
 * goal closes on its own. Renders nothing when the purchase can't be paid from savings (or no goal holds money).
 */
export function PayFromSavings({ t, writer }: { t: Txn; writer: TxnWriter }) {
  const goals = useGoals().data;
  const goalWriter = useGoalWriter();
  const toast = useToast();
  const [picking, setPicking] = useState(false);
  const [moneyLeft, setMoneyLeft] = useState<Goal | null>(null);
  const payable = goals?.filter((g) => (g.derived ? g.derived.canPayFrom : (g.status === "active" || g.status === "reached") && g.savedCents > 0)) ?? [];
  const paid = t.paidFromGoal;

  const failed = (r: { ok: boolean; error?: { message: string } }) => {
    if (!r.ok && r.error) toast.show({ message: r.error.message });
    return !r.ok;
  };

  const paidToast = (row: Txn) => {
    if (!row.paidFromGoal) return;
    toast.show({ message: PAY.paidMsg(paidFromText(row.paidFromGoal)), actionLabel: PAY.undo, onAction: () => void unpay(row, false) });
  };

  /** [undo]: the Undo of a removal pays again and never asks. */
  const pay = async (row: Txn, goal: Goal, undo: boolean) => {
    setPicking(false);
    const reachedBefore = goal.status === "reached";
    const r = await writer.payFromGoal(row, goal);
    if (failed(r) || !r.ok) return;
    goalWriter.paid(r.value.goal);
    const after = r.value.goal;
    const p = goalPayment(after, reachedBefore);
    const txn = r.value.transaction as Txn;
    if (p.asksKeepOrTakeOut && !undo) setMoneyLeft(after);
    else if (p.moneyLeft && txn.paidFromGoal)
      toast.show({
        message: PAY.paidKeptMsg(paidFromText(txn.paidFromGoal), moneyLeftDisplay(after).stillInText),
        actionLabel: PAY.undo,
        onAction: () => void unpay(txn, false),
      });
    else paidToast(txn);
  };

  /** Back in budgets; [offerUndo]: say so with Undo (pay from the same goal again). */
  const unpay = async (row: Txn, offerUndo: boolean) => {
    const goalId = row.paidFromGoal?.goalId ?? null;
    const r = await writer.removePaidFromGoal(writer.latest(row.id) ?? row);
    if (failed(r) || !r.ok) return;
    goalWriter.paid(r.value.goal);
    if (!offerUndo || goalId === null) return;
    const back = r.value.transaction as Txn;
    toast.show({
      message: PAY.unpaidMsg,
      actionLabel: PAY.undo,
      onAction: () => {
        const goal = r.value.goal.id === goalId ? r.value.goal : null;
        if (goal) void pay(writer.latest(back.id) ?? back, goal, true);
      },
    });
  };

  /** "Keep $150 in Couch" (or dismissing) just says it's paid; "Take $150 out" marks the goal paid. */
  const keepOrRelease = async (goal: Goal, release: boolean) => {
    setMoneyLeft(null);
    const row = writer.latest(t.id) ?? t;
    if (release && failed(await goalWriter.setStatus(goal.id, "paid"))) return;
    paidToast(row);
  };

  const pending = !!paid && paid.entryId.startsWith(GOAL_PENDING_PREFIX);
  const left = moneyLeft ? moneyLeftDisplay(moneyLeft) : null;

  return (
    <>
      {paid ? (
        <div className={styles.paidRow}>
          <div className={styles.paidText} role="group" aria-label={paidFromAccessibilityText(paid)}>
            <Icon name="Savings" size={20} />
            <span className={styles.paidWords} aria-hidden="true">
              <span className={styles.paidTitle}>{paidFromText(paid)}</span>
              <span className={`${styles.paidCaption} num`}>{PAY.paidCaption(paidFromAmountText(paid))}</span>
            </span>
          </div>
          <Button variant="text" size="large" onClick={() => void unpay(t, true)} disabled={pending} aria-label={PAY.removeLabel(paid.goalName)}>
            {pending ? PAY.saving : PAY.remove}
          </Button>
        </div>
      ) : canPayFromSavings(t) && payable.length > 0 ? (
        <NavigationRow title={PAY.row} subtitle={PAY.rowCaption} icon="Savings" onClick={() => setPicking(true)} />
      ) : null}
      {picking ? (
        <Sheet open onOpenChange={(o) => (o ? undefined : setPicking(false))} title={PAY.sheetTitle} subtitle={PAY.sheetSubtitle}>
          <OptionGroup label={PAY.sheetTitle}>
            {payable.map((g) => (
              <OptionRow key={g.id} title={g.name} subtitle={payPickerSubtitle(g.savedCents, t.amountCents)} selected={false} onSelect={() => void pay(writer.latest(t.id) ?? t, g, false)} />
            ))}
          </OptionGroup>
        </Sheet>
      ) : null}
      {moneyLeft && left ? (
        <Sheet
          open
          onOpenChange={(o) => (o ? undefined : void keepOrRelease(moneyLeft, false))}
          title={left.title}
          footer={
            <div className={styles.footer}>
              <Button variant="primary" fullWidth onClick={() => void keepOrRelease(moneyLeft, false)}>
                {left.keepText}
              </Button>
              <Button fullWidth onClick={() => void keepOrRelease(moneyLeft, true)}>
                {left.takeOutText}
              </Button>
            </div>
          }
        >
          <p className={styles.body}>{PAY.moneyLeftBody}</p>
        </Sheet>
      ) : null}
    </>
  );
}
