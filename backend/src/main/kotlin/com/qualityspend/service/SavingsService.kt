package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.PaidFromGoalResult
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.toUuidOr400
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private const val DAY_OF_MONTH = "day_of_month"

/** Statuses whose money is still set aside (shared `GoalStatus.holdsMoney`; a test keeps them equal), as a SQL list. */
internal const val HOLDS_MONEY_SQL = "('active', 'reached')"

/**
 * An account a goal can save in, on `accounts` aliased [a]: a shown checking or savings account. The same rule
 * as the shared `Account.canHoldGoal` (and `SavingsGoal.isPaused`), so the job pauses exactly the goals the apps
 * show as paused.
 */
internal fun canHoldGoalSql(a: String) = "$a.shown AND $a.type = 'depository'"

/** Sum of a goal's entries that aren't removed, as `saved_cents`. */
private const val SAVED_SQL =
    "(SELECT coalesce(sum(e.amount_cents), 0) FROM savings_entries e WHERE e.goal_id = g.id AND e.removed_at IS NULL)"

private const val GOAL_COLUMNS =
    """g.id, g.name, g.position, g.goal_cents, g.account_id, g.contribution_cents, g.schedule, g.schedule_day,
       g.status, g.schedule_start, g.scheduled_through, $SAVED_SQL AS saved_cents"""

private fun ResultSet.goalDto() = SavingsGoalDto(
    id = uuid("id").toString(),
    name = getString("name"),
    position = getInt("position"),
    goalCents = getLong("goal_cents"),
    accountId = uuidOrNull("account_id")?.toString(),
    contributionCents = getLong("contribution_cents"),
    schedule = getString("schedule"),
    scheduleDay = getInt("schedule_day"),
    status = GoalStatus.fromWire(getString("status")).wire,
    savedCents = getLong("saved_cents"),
    scheduleStart = date("schedule_start").toString(),
    scheduledThrough = getObject("scheduled_through", LocalDate::class.java)?.toString(),
)

private const val ENTRY_COLUMNS = "id, goal_id, kind, amount_cents, on_date, transaction_id, note, created_at"

private fun ResultSet.entryDto() = SavingsEntryDto(
    id = uuid("id").toString(),
    goalId = uuid("goal_id").toString(),
    kind = EntryKind.fromWire(getString("kind")).wire,
    amountCents = getLong("amount_cents"),
    onDate = date("on_date").toString(),
    transactionId = uuidOrNull("transaction_id")?.toString(),
    note = getString("note"),
    createdAt = getTimestamp("created_at").toInstant().toString(),
)

/** "Today" for [zone] by [clock] (injected so tests can pin the date). */
internal fun Clock.today(zone: ZoneId): LocalDate = instant().atZone(zone).toLocalDate()

/**
 * Savings goals and their ledgers. Money is set aside on paper only. A goal's saved amount is the sum
 * of its entries that aren't removed; monthly contributions come only from [SavingsJob].
 */
class SavingsService(private val db: Db, private val job: SavingsJob, private val clock: Clock = Clock.systemUTC()) {

    suspend fun list(userId: UUID): List<SavingsGoalDto> = db.tx {
        query("SELECT $GOAL_COLUMNS FROM savings_goals g WHERE g.user_id = ? ORDER BY g.position, g.name", userId) { it.goalDto() }
    }


    suspend fun create(userId: UUID, zone: ZoneId, req: CreateGoalRequest): SavingsGoalDto {
        val name = cleanName(req.name)
        checkAmount(req.goalCents, "Goal amount")
        checkAmount(req.contributionCents, "The amount to set aside")
        checkSchedule(req.schedule, req.scheduleDay)
        val accountId = req.accountId.toUuidOr400("accountId")
        val today = clock.today(zone)
        return db.tx {
            requireGoalAccount(userId, accountId)
            val id = uniqueName {
                one(
                    """INSERT INTO savings_goals (user_id, name, position, goal_cents, account_id, contribution_cents, schedule_day, schedule_start)
                       VALUES (?, ?, (SELECT coalesce(max(position) + 1, 0) FROM savings_goals WHERE user_id = ?), ?, ?, ?, ?, ?)
                       RETURNING id""",
                    userId, name, userId, req.goalCents, accountId, req.contributionCents, req.scheduleDay, today,
                ) { it.uuid("id") }!!
            }
            // A goal made on its scheduled day sets that day's amount aside straight away.
            job.runGoal(this, id)
            goal(id)
        }
    }

    suspend fun update(userId: UUID, id: UUID, zone: ZoneId, req: UpdateGoalRequest): SavingsGoalDto {
        val name = req.name?.let(::cleanName)
        req.goalCents?.let { checkAmount(it, "Goal amount") }
        req.contributionCents?.let { checkAmount(it, "The amount to set aside") }
        req.schedule?.let { checkSchedule(it, req.scheduleDay ?: 1) }
        req.scheduleDay?.let { checkSchedule(DAY_OF_MONTH, it) }
        val status = req.status?.let { s ->
            GoalStatus.entries.firstOrNull { it.wire == s }?.takeIf { it != GoalStatus.Reached }
                ?: throw badRequest("status must be active, completed or paid")
        }
        val accountId = req.accountId?.toUuidOr400("accountId")
        val today = clock.today(zone)
        return db.tx {
            val current = lockGoal(userId, id)
            // Only a new account is checked: keeping one that's since been hidden is allowed (saving just pauses).
            if (accountId != null && accountId != current.accountId) {
                requireGoalAccount(userId, accountId)
                val wasPaused = current.accountId == null ||
                    !exists("SELECT 1 FROM accounts a WHERE a.id = ? AND ${canHoldGoalSql("a")}", current.accountId)
                update("UPDATE savings_goals SET account_id = ? WHERE id = ?", accountId, id)
                if (wasPaused) resumeSaving(listOf(id), today)
            }
            uniqueName { if (name != null) update("UPDATE savings_goals SET name = ? WHERE id = ?", name, id) }
            req.goalCents?.let { update("UPDATE savings_goals SET goal_cents = ? WHERE id = ?", it, id) }
            req.contributionCents?.let { update("UPDATE savings_goals SET contribution_cents = ? WHERE id = ?", it, id) }
            req.scheduleDay?.let { update("UPDATE savings_goals SET schedule_day = ? WHERE id = ?", it, id) }
            update("UPDATE savings_goals SET updated_at = now() WHERE id = ?", id)
            when (status) {
                GoalStatus.Completed -> if (current.status.holdsMoney) update("UPDATE savings_goals SET status = 'completed' WHERE id = ?", id)
                // "Release it" after paying for something from the goal: what's left is released (no longer set aside).
                GoalStatus.Paid -> if (current.status.holdsMoney) {
                    if (!exists("SELECT 1 FROM savings_entries WHERE goal_id = ? AND kind = 'paid' AND removed_at IS NULL", id)) {
                        throw badRequest("Mark a purchase as paid from this goal first.")
                    }
                    update("UPDATE savings_goals SET status = 'paid' WHERE id = ?", id)
                }
                // Reopen a completed goal, or undo "Release it" on a paid one.
                GoalStatus.Active -> when (current.status) {
                    GoalStatus.Completed, GoalStatus.Paid -> reopen(id, today)
                    GoalStatus.Active, GoalStatus.Reached -> {}
                }
                else -> {}
            }
            // A new goal amount can reach the goal, or move a reached goal back to saving.
            settleStatus(id, today)
            job.runGoal(this, id)
            goal(id)
        }
    }

    suspend fun delete(userId: UUID, id: UUID) = db.tx {
        requireOwned(Owned.GOAL, id, userId)
        update("DELETE FROM savings_goals WHERE id = ?", id)
    }

    /** The ledger, newest first, without removed entries. */
    suspend fun entries(userId: UUID, id: UUID): List<SavingsEntryDto> = db.tx {
        requireOwned(Owned.GOAL, id, userId)
        query(
            "SELECT $ENTRY_COLUMNS FROM savings_entries WHERE goal_id = ? AND removed_at IS NULL ORDER BY on_date DESC, created_at DESC, id DESC",
            id,
        ) { it.entryDto() }
    }

    /** Add money (one_time, allowed past the goal) or take money out (withdrawal, never below $0 saved). */
    suspend fun addEntry(userId: UUID, id: UUID, zone: ZoneId, req: AddEntryRequest): GoalEntryResult {
        val kind = when (req.kind) {
            EntryKind.OneTime.wire -> EntryKind.OneTime
            EntryKind.Withdrawal.wire -> EntryKind.Withdrawal
            else -> throw badRequest("kind must be one_time or withdrawal")
        }
        checkAmount(req.amountCents, "Amount")
        val note = req.note?.trim()?.takeIf { it.isNotEmpty() }
        if (note != null && note.length > GoalMath.NOTE_MAX) throw badRequest("Notes can be up to ${GoalMath.NOTE_MAX} characters")
        val today = clock.today(zone)
        return db.tx {
            val g = requireOpen(lockGoal(userId, id))
            if (kind == EntryKind.Withdrawal && !GoalMath.canWithdraw(Money(req.amountCents), Money(g.savedCents))) {
                throw badRequest("You can take out up to ${Money(g.savedCents).formatShort()}.")
            }
            val signed = if (kind == EntryKind.Withdrawal) -req.amountCents else req.amountCents
            val entry = one(
                "INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, note) VALUES (?, ?, ?, ?, ?) RETURNING $ENTRY_COLUMNS",
                id, kind.wire, signed, today, note,
            ) { it.entryDto() }!!
            settleStatus(id, today)
            GoalEntryResult(goal(id), entry)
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
        goal(goalId)
    }

    /** Undo "Remove this entry": the entry comes back as it was. */
    suspend fun restoreEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): GoalEntryResult = db.tx {
        val g = requireOpen(lockGoal(userId, goalId))
        val (amount, orphaned) = one(
            "SELECT amount_cents, kind = 'paid' AND transaction_id IS NULL AS orphaned FROM savings_entries WHERE id = ? AND goal_id = ? AND removed_at IS NOT NULL",
            entryId, goalId,
        ) { it.getLong("amount_cents") to it.getBoolean("orphaned") } ?: throw notFound("Entry")
        // Its purchase is gone (removed by the bank): there's nothing to pay for any more.
        if (orphaned) throw conflict("That purchase is no longer in your transactions.", "purchase_removed")
        if (g.savedCents + amount < 0) throw badRequest("Saved can't go below \$0.")
        val entry = try {
            one("UPDATE savings_entries SET removed_at = NULL WHERE id = ? RETURNING $ENTRY_COLUMNS", entryId) { it.entryDto() }!!
        } catch (e: PSQLException) {
            // A purchase paid from a goal again after this entry was removed (phase 3): it can't count twice.
            if (e.sqlState == "23505") throw conflict("That purchase is already paid from a goal.", "already_paid") else throw e
        }
        settleStatus(goalId, clock.today(zone))
        GoalEntryResult(goal(goalId), entry)
    }

    /**
     * "Paid from savings": [transactionId] is paid from [goalId]. Writes a `paid` entry of −min(purchase, saved),
     * linked to the purchase, which leaves the purchase out of budgets and spending in full ([SPENDING_TRANSACTIONS]).
     * A goal left with nothing becomes `paid` (closed). With money left it settles like a take-out (a reached goal
     * below its target saves again from today) and the app asks whether to keep it or release it (PATCH status=paid).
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
        } else {
            settleStatus(goalId, clock.today(zone))
        }
        PaidFromGoalResult(toDtos(listOf(txn)).single(), goal(goalId))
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
        PaidFromGoalResult(toDtos(listOf(txn)).single(), goal(goalId))
    }

    /** The purchase's `paid` entry (id, goal id), if it's paid from a goal. */
    private fun Tx.paidEntry(transactionId: UUID): Pair<UUID, UUID>? =
        one("SELECT id, goal_id FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL", transactionId) {
            it.uuid("id") to it.uuid("goal_id")
        }

    private fun Tx.goal(id: UUID): SavingsGoalDto =
        one("SELECT $GOAL_COLUMNS FROM savings_goals g WHERE g.id = ?", id) { it.goalDto() } ?: throw notFound("Goal")

    private data class Locked(val status: GoalStatus, val accountId: UUID?, val savedCents: Long)

    /** 404 unless the goal is [userId]'s; locks it for this transaction. */
    private fun Tx.lockGoal(userId: UUID, id: UUID): Locked =
        one("SELECT g.status, g.account_id, $SAVED_SQL AS saved_cents FROM savings_goals g WHERE g.id = ? AND g.user_id = ? FOR UPDATE OF g", id, userId) {
            Locked(GoalStatus.fromWire(it.getString("status")), it.uuidOrNull("account_id"), it.getLong("saved_cents"))
        } ?: throw notFound("Goal")

    /** A completed (or paid) goal's ledger is closed: reopen it first. */
    private fun requireOpen(g: Locked): Locked {
        if (!g.status.holdsMoney) throw conflict("This goal is complete. Reopen it to change its history.", "goal_closed")
        return g
    }

    private fun Tx.reopen(id: UUID, today: LocalDate) = reopenGoal(id, today)

    /** The money sits in one of the person's shown checking or savings accounts. */
    private fun Tx.requireGoalAccount(userId: UUID, accountId: UUID) {
        val ok = one("SELECT type, shown FROM accounts WHERE id = ? AND user_id = ?", accountId, userId) {
            it.getString("type") == "depository" && it.getBoolean("shown")
        } ?: throw badRequest("Unknown account in accountId")
        if (!ok) throw badRequest("Pick a checking or savings account.")
    }

    private fun cleanName(raw: String): String {
        val n = normalizeName(raw)
        if (n.isEmpty() || n.length > GoalMath.NAME_MAX) throw badRequest("Goal name must be 1–${GoalMath.NAME_MAX} characters")
        return n
    }

    private fun checkAmount(cents: Long, what: String) {
        if (cents <= 0) throw badRequest("$what must be more than \$0")
        if (cents > GoalMath.MAX_CENTS) throw badRequest("$what is too large")
    }

    private fun checkSchedule(schedule: String, day: Int) {
        // Paychecks arrive in phase 4; until then every goal saves on a day of the month.
        if (schedule != DAY_OF_MONTH) throw badRequest("schedule must be $DAY_OF_MONTH")
        if (!GoalMath.isValidDay(day)) throw badRequest("scheduleDay must be 1–28, or 31 for the last day")
    }
}

internal fun Tx.savedCents(goalId: UUID): Long =
    one("SELECT coalesce(sum(amount_cents), 0) AS s FROM savings_entries WHERE goal_id = ? AND removed_at IS NULL", goalId) { it.getLong("s") } ?: 0

/**
 * Re-decides Active/Reached after the saved amount or the goal changed (shared [GoalMath.statusFor]).
 * A goal that goes back to saving restarts its schedule from [today], so missed months aren't caught up.
 */
internal fun Tx.settleStatus(goalId: UUID, today: LocalDate) {
    val (status, goal) = one("SELECT status, goal_cents FROM savings_goals WHERE id = ?", goalId) {
        GoalStatus.fromWire(it.getString("status")) to it.getLong("goal_cents")
    } ?: return
    val next = GoalMath.statusFor(status, Money(savedCents(goalId)), Money(goal))
    when {
        next == status -> {}
        next == GoalStatus.Active ->
            update("UPDATE savings_goals SET status = 'active', schedule_start = ?, updated_at = now() WHERE id = ?", today, goalId)
        else -> update("UPDATE savings_goals SET status = ?, updated_at = now() WHERE id = ?", next.wire, goalId)
    }
}

/** Reopen a completed or paid goal: Reached when it's met, else saving again from [today] (missed months aren't caught up). */
internal fun Tx.reopenGoal(id: UUID, today: LocalDate) {
    update("UPDATE savings_goals SET status = 'reached' WHERE id = ?", id)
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
private fun Tx.lockGoals(goalIds: Collection<UUID>) {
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

/** "Today" in [userId]'s stored time zone (UTC until a client has sent one). */
internal fun Tx.userToday(userId: UUID, clock: Clock): LocalDate {
    val zone = one("SELECT time_zone FROM users WHERE id = ?", userId) { it.getString("time_zone") }
        ?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
    return clock.today(zone)
}

/**
 * Sets the monthly contributions aside: for every active goal whose account exists and is shown,
 * each scheduled date that has come (in the person's time zone) gets one `scheduled` entry, keyed by
 * month so re-runs never count twice. A contribution that would pass the goal is cut to what's left,
 * and the goal becomes Reached. The only place money is set aside automatically: after every sync
 * ([runForUser]) and hourly ([SavingsTicker] → [runAll]). Each goal runs in its own transaction, so one
 * bad goal never holds up or rolls back another.
 */
open class SavingsJob(private val db: Db, internal val clock: Clock = Clock.systemUTC()) {
    private val log = LoggerFactory.getLogger(SavingsJob::class.java)

    /** Goals the job may act on: active, monthly, in an account that can hold a goal (else paused). */
    private val dueSql =
        """SELECT g.id FROM savings_goals g JOIN accounts a ON a.id = g.account_id
           WHERE g.status = 'active' AND g.schedule = '$DAY_OF_MONTH' AND ${canHoldGoalSql("a")}"""

    /** Every person's goals (the hourly run). Returns how many entries were added. */
    suspend fun runAll(): Int = runEach(db.tx { query("$dueSql ORDER BY g.id") { it.uuid("id") } })

    /** One person's goals (after their sync). Never throws: a savings problem must not fail a sync. */
    suspend fun runForUser(userId: UUID): Int =
        runCatching { runEach(db.tx { query("$dueSql AND g.user_id = ? ORDER BY g.id", userId) { it.uuid("id") } }) }
            .onFailure { rethrowCancellation(it); log.warn("Savings run for user {} failed: {}", userId, it.message) }
            .getOrDefault(0)

    private suspend fun runEach(ids: List<UUID>): Int = ids.sumOf { id ->
        runCatching { db.tx { runGoal(this, id) } }
            .onFailure { rethrowCancellation(it); log.warn("Savings run for goal {} failed: {}", id, it.message) }
            .getOrDefault(0)
    }

    /**
     * One goal's due contributions, in [tx]. Skips a goal another transaction is changing right now
     * (the next run picks it up), and writes only when something changed.
     */
    open fun runGoal(tx: Tx, goalId: UUID): Int {
        data class G(val goal: Long, val contribution: Long, val day: Int, val start: LocalDate, val through: LocalDate?, val zone: String?)
        val g = tx.one(
            """SELECT g.goal_cents, g.contribution_cents, g.schedule_day, g.schedule_start, g.scheduled_through, u.time_zone
               FROM savings_goals g JOIN users u ON u.id = g.user_id JOIN accounts a ON a.id = g.account_id
               WHERE g.id = ? AND g.status = 'active' AND g.schedule = '$DAY_OF_MONTH' AND ${canHoldGoalSql("a")}
               FOR UPDATE OF g SKIP LOCKED""",
            goalId,
        ) {
            G(it.getLong("goal_cents"), it.getLong("contribution_cents"), it.getInt("schedule_day"), it.date("schedule_start"),
                it.getObject("scheduled_through", LocalDate::class.java), it.getString("time_zone"))
        } ?: return 0
        val zone = g.zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
        val today = clock.today(zone).toKotlinLocalDate()
        val goal = Money(g.goal)
        var saved = Money(tx.savedCents(goalId))
        val startThrough = g.through?.toKotlinLocalDate()
        var through = startThrough
        var added = 0
        while (saved < goal && added < 240) {
            val next = GoalMath.nextScheduledDate(g.day, g.start.toKotlinLocalDate(), through)
            if (next > today) break
            val amount = GoalMath.cappedContribution(Money(g.contribution), saved, goal)
            val inserted = tx.update(
                """INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, period_key) VALUES (?, 'scheduled', ?, ?, ?)
                   ON CONFLICT (goal_id, period_key) DO NOTHING""",
                goalId, amount.cents, next.toJavaLocalDate(), GoalMath.periodKey(next),
            )
            if (inserted > 0) { saved += amount; added++ }
            through = next
        }
        val reached = saved >= goal
        if (through != startThrough || reached) {
            tx.update(
                "UPDATE savings_goals SET scheduled_through = ?, status = ?, updated_at = now() WHERE id = ?",
                through?.toJavaLocalDate(), if (reached) GoalStatus.Reached.wire else GoalStatus.Active.wire, goalId,
            )
        }
        if (added > 0) log.info("Set aside {} monthly contribution(s) for goal {}", added, goalId)
        return added
    }
}

/** The hourly run (in-process for now; Cloud Scheduler later). Hourly, so every time zone's "the 1st" is met promptly. */
class SavingsTicker(
    private val job: SavingsJob,
    private val every: Duration = 1.hours,
    private val firstDelay: Duration = 1.minutes,
) {
    private val log = LoggerFactory.getLogger(SavingsTicker::class.java)

    /** Runs until [scope] is cancelled (the Application's scope: stops with the server). */
    fun start(scope: CoroutineScope) = scope.launch {
        delay(firstDelay)
        while (isActive) {
            runCatching { job.runAll() }.onFailure { rethrowCancellation(it); log.warn("Savings run failed: {}", it.message) }
            delay(every)
        }
    }
}

/** runCatching also catches cancellation: let a stopping server's cancellation through instead of logging it as a failure. */
private fun rethrowCancellation(t: Throwable) {
    if (t is CancellationException) throw t
}
