package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.PaidFromGoalResult
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import org.postgresql.util.PSQLException
import java.time.Clock
import java.time.ZoneId
import java.util.UUID

/**
 * A goal's ledger: its entries (add money, take money out, remove and restore) and "Paid from savings" on a
 * purchase. Reached through [SavingsService], which the routes call.
 */
internal class GoalLedger(private val db: Db, private val clock: Clock) {

    /**
     * The ledger, newest first, without removed entries, a page at a time: [cursor] is the previous page's
     * `nextCursor` (keyset on date, creation time and id, so removing or adding entries doesn't shift pages).
     */
    suspend fun entries(userId: UUID, id: UUID, limit: Int = ENTRIES_PAGE, cursor: String? = null): SavingsEntryPage = db.tx {
        requireOwned(Owned.GOAL, id, userId)
        val after = cursor?.let(::decodeEntryCursor)
        val n = limit.coerceIn(1, ENTRIES_PAGE_MAX)
        val rows = query(
            """SELECT $ENTRY_COLUMNS FROM savings_entries WHERE goal_id = ? AND removed_at IS NULL
               ${if (after != null) "AND (on_date, created_at, id) < (?, ?, ?)" else ""}
               ORDER BY on_date DESC, created_at DESC, id DESC LIMIT ?""",
            *listOfNotNull<Any>(id, after?.first, after?.second, after?.third, n + 1).toTypedArray(),
        ) { it.entryDto() }
        val page = rows.take(n)
        SavingsEntryPage(page, if (rows.size > n) page.last().let(::encodeEntryCursor) else null)
    }

    /** Add money (one_time, allowed past the goal) or take money out (withdrawal, never below $0 saved). */
    suspend fun addEntry(userId: UUID, id: UUID, zone: ZoneId, req: AddEntryRequest): GoalEntryResult {
        val kind = when (req.kind) {
            EntryKind.OneTime.wire -> EntryKind.OneTime
            EntryKind.Withdrawal.wire -> EntryKind.Withdrawal
            else -> throw badRequest("kind must be one_time or withdrawal")
        }
        checkAmount(req.amountCents, "Amount", "amountCents")
        val note = req.note?.trim()?.takeIf { it.isNotEmpty() }
        if (note != null && note.length > GoalMath.NOTE_MAX) throw badRequest("Notes can be up to ${GoalMath.NOTE_MAX} characters", field = "note")
        val today = clock.today(zone)
        return db.tx {
            val g = requireOpen(lockGoal(userId, id))
            if (kind == EntryKind.Withdrawal && !GoalMath.canWithdraw(Money(req.amountCents), Money(g.savedCents))) {
                throw badRequest("You can take out up to ${Money(g.savedCents).formatShort()}.", field = "amountCents")
            }
            val signed = if (kind == EntryKind.Withdrawal) -req.amountCents else req.amountCents
            val entry = one(
                "INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, note) VALUES (?, ?, ?, ?, ?) RETURNING $ENTRY_COLUMNS",
                id, kind.wire, signed, today, note,
            ) { it.entryDto() }!!
            settleStatus(id, today)
            GoalEntryResult(loadGoal(id, clock.today(zone)), entry)
        }
    }

    /** "Remove this entry". Refused when it would leave less than $0 saved (remove the later take-outs first). */
    suspend fun removeEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): SavingsGoalDto = db.tx {
        val g = requireOpen(lockGoal(userId, goalId))
        val amount = one("SELECT amount_cents FROM savings_entries WHERE id = ? AND goal_id = ? AND removed_at IS NULL", entryId, goalId) {
            it.getLong("amount_cents")
        } ?: throw notFound("Entry")
        if (g.savedCents - amount < 0) throw badRequest("Remove the later take-outs first: saved can't go below \$0.")
        update("UPDATE savings_entries SET removed_at = now() WHERE id = ?", entryId)
        settleStatus(goalId, clock.today(zone))
        loadGoal(goalId, clock.today(zone))
    }

    /** Undo "Remove this entry": the entry comes back as it was. */
    suspend fun restoreEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): GoalEntryResult = db.tx {
        val g = requireOpen(lockGoal(userId, goalId))
        data class Removed(val amount: Long, val orphaned: Boolean, val paycheckGone: Boolean)
        val (amount, orphaned, paycheckGone) = one(
            """SELECT e.amount_cents, e.kind = 'paid' AND e.transaction_id IS NULL AS orphaned,
                      e.from_paycheck AND NOT EXISTS (SELECT 1 FROM savings_paychecks p WHERE p.goal_id = e.goal_id AND p.transaction_id::text = e.period_key) AS paycheck_gone
               FROM savings_entries e WHERE e.id = ? AND e.goal_id = ? AND e.removed_at IS NOT NULL""",
            entryId, goalId,
        ) { Removed(it.getLong("amount_cents"), it.getBoolean("orphaned"), it.getBoolean("paycheck_gone")) } ?: throw notFound("Entry")
        // Its purchase is gone (removed by the bank): there's nothing to pay for any more.
        if (orphaned) throw conflict("That purchase is no longer in your transactions.", "purchase_removed")
        // Its paycheck is gone (removed by the bank; one re-sent under a new id counts on its own).
        if (paycheckGone) throw conflict("That paycheck is no longer in your transactions.", "paycheck_removed")
        if (g.savedCents + amount < 0) throw badRequest("Saved can't go below \$0.")
        val entry = try {
            one("UPDATE savings_entries SET removed_at = NULL WHERE id = ? RETURNING $ENTRY_COLUMNS", entryId) { it.entryDto() }!!
        } catch (e: PSQLException) {
            // A purchase paid from a goal again after this entry was removed (phase 3): it can't count twice.
            if (e.sqlState == "23505") throw conflict("That purchase is already paid from a goal.", "already_paid") else throw e
        }
        settleStatus(goalId, clock.today(zone))
        GoalEntryResult(loadGoal(goalId, clock.today(zone)), entry)
    }

    /**
     * "Paid from savings": [transactionId] is paid from [goalId]. Writes a `paid` entry of −min(purchase, saved),
     * linked to the purchase, which leaves the purchase out of budgets and spending in full ([SPENDING_TRANSACTIONS]).
     * A goal left with nothing becomes `paid` (closed). With money left, a goal still saving keeps saving; a
     * reached one is `kept` (stays reached below its target, saving nothing more) and the app asks whether to keep it
     * or release it (PATCH status=paid).
     *
     * Edge cases: pending purchases can be paid (the link moves to the posted one, see SyncService; the amount
     * taken stays what it was). Split purchases can be paid: the whole purchase leaves budgets, every line included.
     * Refused with 400: income/refunds (amount ≤ 0) and excluded rows (card payments, transfers: never in budgets),
     * and a goal with nothing saved. 409 `already_paid` when the purchase is already paid from a goal, 409
     * `goal_closed` when the goal is paid or completed. 404 for someone else's (or a hidden account's) purchase or goal.
     */
    suspend fun payFromGoal(userId: UUID, transactionId: UUID, goalId: UUID, zone: ZoneId): PaidFromGoalResult = db.tx {
        val txn = one("SELECT t.* FROM $VISIBLE_TRANSACTIONS t WHERE t.id = ? AND t.user_id = ?", transactionId, userId) { it.toRow() }
            ?: throw notFound("Transaction")
        val g = lockGoal(userId, goalId)
        if (txn.amountCents <= 0 || txn.excluded) throw badRequest("Only purchases can be paid from savings.")
        if (paidEntry(transactionId) != null) throw conflict("That purchase is already paid from a goal.", "already_paid")
        requireOpen(g)
        if (g.savedCents <= 0) throw badRequest("Nothing is set aside in this goal yet.")
        val amount = GoalMath.paidAmount(Money(txn.amountCents), Money(g.savedCents)).cents
        try {
            update(
                "INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, transaction_id, note) VALUES (?, 'paid', ?, ?, ?, ?)",
                goalId, -amount, txn.date, transactionId, txn.merchant.take(GoalMath.NOTE_MAX),
            )
        } catch (e: PSQLException) {
            when (e.sqlState) {
                "23505" -> throw conflict("That purchase is already paid from a goal.", "already_paid")
                "23503" -> throw notFound("Transaction") // deleted by a sync meanwhile
                else -> throw e
            }
        }
        if (g.savedCents == amount) {
            update("UPDATE savings_goals SET status = 'paid', updated_at = now() WHERE id = ?", goalId)
        } else if (g.status == GoalStatus.Reached) {
            // A reached goal keeps what's left and stays reached (saves nothing more) until the app's "Take $150 out".
            update("UPDATE savings_goals SET kept = true, updated_at = now() WHERE id = ?", goalId)
        } else {
            settleStatus(goalId, clock.today(zone))
        }
        PaidFromGoalResult(toDtos(listOf(txn)).single(), loadGoal(goalId, clock.today(zone)))
    }

    /**
     * Undo "Paid from savings": the `paid` entry is removed (soft, so the goal's history can restore it), the
     * purchase counts in budgets again, and the goal re-settles: a `paid` goal reopens (Reached when met, else
     * saving again from today); an active/reached one may become Reached; a completed one stays completed
     * (its money is released either way). 404 when the purchase isn't the person's or isn't paid from a goal.
     */
    suspend fun unpayFromGoal(userId: UUID, transactionId: UUID, zone: ZoneId): PaidFromGoalResult = db.tx {
        val txn = one("SELECT t.* FROM $VISIBLE_TRANSACTIONS t WHERE t.id = ? AND t.user_id = ?", transactionId, userId) { it.toRow() }
            ?: throw notFound("Transaction")
        val (entryId, goalId) = paidEntry(transactionId) ?: throw notFound("Paid from savings")
        lockGoal(userId, goalId)
        // Two undos at once: only one removes the entry; the other finds nothing to undo.
        if (update("UPDATE savings_entries SET removed_at = now() WHERE id = ? AND removed_at IS NULL", entryId) == 0) {
            throw notFound("Paid from savings")
        }
        resettleAfterUnpay(goalId, clock.today(zone))
        PaidFromGoalResult(toDtos(listOf(txn)).single(), loadGoal(goalId, clock.today(zone)))
    }

    /** The purchase's `paid` entry (id, goal id), if it's paid from a goal. */
    private fun Tx.paidEntry(transactionId: UUID): Pair<UUID, UUID>? =
        one("SELECT id, goal_id FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL", transactionId) {
            it.uuid("id") to it.uuid("goal_id")
        }
}

/** Default and largest page of `GET /v1/goals/{id}/entries`. */
internal const val ENTRIES_PAGE = 50
internal const val ENTRIES_PAGE_MAX = 200

private fun encodeEntryCursor(e: SavingsEntryDto): String =
    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("${e.onDate}|${e.createdAt}|${e.id}".toByteArray())

private fun decodeEntryCursor(s: String): Triple<java.time.LocalDate, java.time.Instant, UUID> = runCatching {
    val (d, at, id) = String(java.util.Base64.getUrlDecoder().decode(s)).split('|', limit = 3)
    Triple(java.time.LocalDate.parse(d), java.time.Instant.parse(at), UUID.fromString(id))
}.getOrElse { throw badRequest("Invalid cursor", field = "cursor") }
