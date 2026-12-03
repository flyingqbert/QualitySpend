package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import java.time.LocalDate
import java.util.UUID

/*
 * Goal status after its saved amount changes, and the cross-service hooks (sync, account changes) that release
 * or trim "Paid from savings" entries and resume paused goals.
 */

internal fun Tx.savedCents(goalId: UUID): Long =
    one("SELECT coalesce(sum(amount_cents), 0) AS s FROM savings_entries WHERE goal_id = ? AND removed_at IS NULL", goalId) { it.getLong("s") } ?: 0

/**
 * Re-decides Active/Reached after the saved amount or the goal changed (shared [GoalMath.statusFor]).
 * A goal that goes back to saving restarts its schedule from [today], so missed months aren't caught up.
 */
internal fun Tx.settleStatus(goalId: UUID, today: LocalDate) {
    data class Row(val status: GoalStatus, val goal: Long, val kept: Boolean)
    val (status, goal, kept) = one("SELECT status, goal_cents, kept FROM savings_goals WHERE id = ?", goalId) {
        Row(GoalStatus.fromWire(it.getString("status")), it.getLong("goal_cents"), it.getBoolean("kept"))
    } ?: return
    val saved = Money(savedCents(goalId))
    val next = GoalMath.statusFor(status, saved, Money(goal), kept)
    if (kept && !GoalMath.staysKept(next, saved, Money(goal))) update("UPDATE savings_goals SET kept = false WHERE id = ?", goalId)
    when {
        next == status -> {}
        next == GoalStatus.Active ->
            update("UPDATE savings_goals SET status = 'active', schedule_start = ?, updated_at = now() WHERE id = ?", today, goalId)
        else -> update("UPDATE savings_goals SET status = ?, updated_at = now() WHERE id = ?", next.wire, goalId)
    }
}

/** Reopen a completed or paid goal: Reached when it's met, else saving again from [today] (missed months aren't caught up). */
internal fun Tx.reopenGoal(id: UUID, today: LocalDate) {
    update("UPDATE savings_goals SET status = 'reached', kept = false WHERE id = ?", id)
    settleStatus(id, today)
}

/**
 * After a `paid` entry came off [goalId] (undo, or its purchase went away): a `paid` goal reopens, an active or
 * reached one re-settles, a completed one stays completed (its money is released either way).
 */
internal fun Tx.resettleAfterUnpay(goalId: UUID, today: LocalDate) {
    val status = one("SELECT status FROM savings_goals WHERE id = ?", goalId) { GoalStatus.fromWire(it.getString("status")) } ?: return
    when (status) {
        GoalStatus.Paid -> reopenGoal(goalId, today)
        GoalStatus.Active, GoalStatus.Reached -> settleStatus(goalId, today)
        GoalStatus.Completed -> {}
    }
}

/** Locks [goalIds] in id order (the order every multi-goal write uses, so two never deadlock). */
internal fun Tx.lockGoals(goalIds: Collection<UUID>) {
    if (goalIds.isEmpty()) return
    query("SELECT id FROM savings_goals WHERE id = ANY(?) ORDER BY id FOR UPDATE", uuids(goalIds)) { it.uuid("id") }
}

/**
 * The bank removed these purchases (a dropped hold, a deleted transaction) or their bank was unlinked: their
 * "Paid from savings" is undone like DELETE /paid-from-goal, so the goals get the money back. Call before deleting.
 */
internal fun Tx.releasePaid(transactionIds: Collection<UUID>, today: LocalDate) {
    if (transactionIds.isEmpty()) return
    val ids = uuids(transactionIds)
    val goals = query(
        "SELECT DISTINCT goal_id FROM savings_entries WHERE transaction_id = ANY(?) AND kind = 'paid' AND removed_at IS NULL", ids,
    ) { it.uuid("goal_id") }
    if (goals.isEmpty()) return
    lockGoals(goals)
    update("UPDATE savings_entries SET removed_at = now() WHERE transaction_id = ANY(?) AND kind = 'paid' AND removed_at IS NULL", ids)
    goals.sorted().forEach { resettleAfterUnpay(it, today) }
}

/**
 * A purchase paid from savings now costs [amountCents] (a pending charge posted for less, or the bank changed it):
 * the goal gives at most that, and gets the difference back. Nothing left to pay (≤ 0): the payment is undone.
 * Money that comes back to a paid or completed goal stays released (their status doesn't change).
 */
internal fun Tx.fitPaidToAmount(transactionId: UUID, amountCents: Long, today: LocalDate) {
    if (amountCents <= 0) return releasePaid(listOf(transactionId), today)
    val goalId = one(
        "SELECT goal_id FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL AND amount_cents < ?",
        transactionId, -amountCents,
    ) { it.uuid("goal_id") } ?: return
    lockGoals(listOf(goalId))
    update(
        "UPDATE savings_entries SET amount_cents = ? WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL AND amount_cents < ?",
        -amountCents, transactionId, -amountCents,
    )
    settleStatus(goalId, today)
}

/**
 * A paused goal (its account was hidden or its bank removed) saves again from [today]: the months it was
 * paused aren't caught up. Call when a goal gets a usable account back (a new account picked, or its
 * account shown again). Only active goals; reached/completed ones restart through [settleStatus] / reopen.
 */
internal fun Tx.resumeSaving(goalIds: Collection<UUID>, today: LocalDate) {
    if (goalIds.isEmpty()) return
    update(
        "UPDATE savings_goals SET schedule_start = greatest(schedule_start, ?), updated_at = now() WHERE id = ANY(?) AND status = 'active'",
        today, uuids(goalIds),
    )
}
