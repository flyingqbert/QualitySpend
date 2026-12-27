package com.qualityspend.service.notify

import com.qualityspend.db.Db
import com.qualityspend.service.BudgetService
import com.qualityspend.service.NotificationHooks
import com.qualityspend.service.AlertEpisode
import com.qualityspend.service.NotificationService.Companion.EVENT_BUDGET_WARN
import com.qualityspend.service.NotificationService.Companion.EVENT_CREDIT_LIMIT
import com.qualityspend.service.NotificationService.Companion.EVENT_LOW_BALANCE
import com.qualityspend.service.NotificationService.Companion.EVENT_OVER_BUDGET
import com.qualityspend.service.NotificationService.Companion.EVENT_REAUTH
import com.qualityspend.service.NotificationService.Companion.EVENT_REVIEW_DIGEST
import com.qualityspend.service.NotificationService.Companion.EVENT_UPCOMING
import com.qualityspend.service.SpendingKey
import com.qualityspend.service.UpcomingService
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.shared.model.UpcomingDateKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinYearMonth
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.YearMonth
import java.util.UUID
import kotlin.time.Duration.Companion.hours

/**
 * Push notifications, wired (build N1b): the [NotificationHooks] every data change calls after commit, plus the
 * [tick] and the local-only samples. Decisions come from [evaluator]; a claim made by a person's request or a sync is
 * sent in that same request ([PushTimings.batchBudget] at most, then the tick takes over), never fired and forgotten.
 * Nothing here throws back into the change that called it.
 */
class NotificationPipeline(
    private val db: Db,
    private val clock: Clock,
    budgets: BudgetService,
    upcoming: UpcomingService,
    private val sender: PushSender,
    private val timings: PushTimings = PushTimings(),
) : NotificationHooks {
    private val log = LoggerFactory.getLogger(NotificationPipeline::class.java)
    val evaluator = NotificationEvaluator(db, clock, budgets, upcoming)
    val dispatcher = NotificationDispatcher(db, clock, sender, evaluator, upcoming, timings)
    val tick = NotificationTick(db, clock, evaluator, dispatcher, timings)

    override suspend fun spendingChanged(ownerId: UUID, touched: Set<SpendingKey>, actor: UUID?, historyReady: Boolean) =
        safely("spending") { sendAll(evaluator.spending(ownerId, touched, actor, historyReady)) }

    override suspend fun reauthStarted(itemId: UUID) = safely("re-auth") { sendAll(evaluator.reauth(itemId)) }

    override suspend fun balanceAlertsStarted(started: List<AlertEpisode>) = safely("balance") { sendAll(evaluator.balanceAlerts(started)) }

    override suspend fun firstDeviceRegistered(personId: UUID) =
        safely("first device") {
            evaluator.baseline(personId, setOf(EVENT_OVER_BUDGET, EVENT_BUDGET_WARN, EVENT_REAUTH, EVENT_UPCOMING, EVENT_CREDIT_LIMIT, EVENT_LOW_BALANCE))
        }

    override suspend fun joinedFamily(personId: UUID) =
        safely("family join") {
            evaluator.baseline(personId, setOf(EVENT_OVER_BUDGET, EVENT_BUDGET_WARN, EVENT_UPCOMING, EVENT_REVIEW_DIGEST, EVENT_CREDIT_LIMIT, EVENT_LOW_BALANCE))
        }

    override suspend fun settingsEnabled(personId: UUID, events: Set<String>) = safely("settings") { evaluator.baseline(personId, events) }

    /** Sends each claim inline, within its budget; a batch past it stays claimed for the tick to reclaim. */
    private suspend fun sendAll(claims: List<Claim>) {
        for (claim in claims) {
            if (withTimeoutOrNull(timings.batchBudget) { dispatcher.dispatch(claim); true } == null) {
                log.warn("Notification batch {} ran past its send budget; the tick will reclaim it", claim.batchId)
            }
        }
    }

    private suspend fun safely(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.error("Notifications ({}) failed", what, e)
        }
    }

    /**
     * LOCAL ONLY (`POST /v1/dev/notifications/test`): one sample of [type] (every type when null) to [personId]'s
     * devices through the configured sender, for client work. Nothing is logged in `notification_log`. Returns how
     * many sends were accepted.
     */
    suspend fun sendSamples(personId: UUID, type: PushType?): Int {
        val devices = db.tx { pushDevices(personId) }
        val now = clock.instant()
        val today = java.time.LocalDate.ofInstant(now, java.time.ZoneOffset.UTC)
        val month = YearMonth.from(today)
        var accepted = 0
        for (t in type?.let(::listOf) ?: PushType.entries) {
            val nid = UUID.randomUUID().toString()
            for (d in devices) {
                val p = sample(t, nid, d.id.toString(), today, month, now.toEpochMilli())
                if (sender.send(d, PushMessage(p, highPriority = !t.passive, ttl = 1.hours)) == SendOutcome.Accepted) accepted++
            }
        }
        return accepted
    }

    private fun sample(t: PushType, nid: String, to: String, today: java.time.LocalDate, month: YearMonth, sentAt: Long): PushPayload {
        val kToday = today.toKotlinLocalDate()
        val kMonth = month.toKotlinYearMonth()
        val sampleId = "00000000-0000-0000-0000-000000000001"
        fun entry(name: String, cents: Long, days: Long) = NotificationCopy.UpcomingEntry(
            name, cents, false, UpcomingDateKind.Single, today.plusDays(days).toKotlinLocalDate(), null, null,
        )
        val base = PushPayload(t, nid, to, "over_budget", "", "", "", sentAt = sentAt)
        return when (t) {
            PushType.OverBudget -> NotificationCopy.overBudget("Groceries", 64218, 60000, kMonth).let {
                base.copy(title = it.title, body = it.body, publicTitle = it.publicTitle, action = it.action, actionKind = PushActionKind.Mute,
                    categoryId = sampleId, categoryName = "Groceries", month = month.toString())
            }
            PushType.BudgetWarn -> NotificationCopy.budgetWarn("Groceries", 82, 10840, kMonth, kToday).let {
                base.copy(title = it.title, body = it.body, publicTitle = it.publicTitle, action = it.action, actionKind = PushActionKind.Mute,
                    categoryId = sampleId, categoryName = "Groceries", month = month.toString())
            }
            PushType.OverBudgetMany -> NotificationCopy.budgetMany(listOf("Groceries", "Dining out"), anyWarn = false).let {
                base.copy(title = it.title, body = it.body, publicTitle = it.publicTitle, action = it.action, actionKind = PushActionKind.MuteAll,
                    categoryIds = listOf(sampleId, "00000000-0000-0000-0000-000000000002"), month = month.toString())
            }
            PushType.Reauth -> NotificationCopy.reauth("BCU", null, soon = false).let {
                base.copy(channel = "bank_stopped", title = it.title, body = it.body, publicTitle = it.publicTitle, publicBody = it.publicBody,
                    action = it.action, actionKind = PushActionKind.Fix, itemId = sampleId)
            }
            PushType.CreditLimit -> NotificationCopy.nearLimit("BCU card ending in 4417", 50_000, atLimit = false).let {
                base.copy(channel = "credit_limit", title = it.title, body = it.body, publicTitle = it.publicTitle, publicBody = it.publicBody,
                    accountId = sampleId)
            }
            PushType.LowBalance -> NotificationCopy.lowBalance("BCU checking ending in 0000", 50000, isOwner = true).let {
                base.copy(channel = "low_balance", title = it.title, body = it.body, publicTitle = it.publicTitle, publicBody = it.publicBody,
                    accountId = sampleId)
            }
            PushType.Upcoming -> NotificationCopy.upcoming(listOf(entry("Netflix", 1549, 1)), kToday).let {
                base.copy(channel = "upcoming", title = it.title, body = it.body, publicTitle = it.publicTitle, seriesId = "s_sample")
            }
            PushType.UpcomingMany -> NotificationCopy.upcoming(listOf(entry("Xcel Energy", 8400, 1), entry("Netflix", 1549, 2), entry("AT&T", 12000, 2)), kToday).let {
                base.copy(channel = "upcoming", title = it.title, body = it.body, publicTitle = it.publicTitle, lines = it.lines)
            }
            PushType.ReviewDigest -> NotificationCopy.reviewDigest(3, listOf(NotificationCopy.ReviewEntry("Trader Joe's", 4218), NotificationCopy.ReviewEntry("Shell", 3800))).let {
                base.copy(channel = "review", title = it.title, body = it.body, publicTitle = it.publicTitle, transactionId = sampleId)
            }
        }
    }
}
