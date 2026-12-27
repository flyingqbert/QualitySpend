package com.qualityspend.shared.repo

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.getOrNull
import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.group
import com.qualityspend.shared.display.PostedNotification
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.NotificationMutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What a mute or undo job does next. */
sealed interface MuteStep {
    /** Replace the notification with [notification] (the confirmation, or the failure). */
    data class Show(val notification: PostedNotification) : MuteStep
    /** Remove the notification (undo done, signed out, or the month already over). */
    data object Remove : MuteStep
    /** A retryable failure inside the retry window: the platform tries again with backoff (Android: WorkManager). */
    data object Retry : MuteStep
}

/**
 * The work behind Mute, Mute all and Undo (events.md §2.1), apart from the platform's job runner: [setMuted] is
 * `QualitySpendApi.setCategoryMuted` (idempotent, so a retry repeats every category), [signedIn] reads the push token
 * store (cleared first at sign-out). Retryable errors retry for up to [NotificationMutes.RETRY_WINDOW_MS] after the tap.
 */
class MuteRunner(
    private val setMuted: suspend (categoryId: String, month: String, muted: Boolean) -> ApiResult<Unit>,
    private val signedIn: suspend () -> Boolean,
    private val now: () -> Long,
) {
    suspend fun run(req: MuteRequest, undo: Boolean, tappedAt: Long): MuteStep {
        if (!signedIn()) return MuteStep.Remove
        var error: AppError? = null
        for (id in req.categoryIds) {
            val r = setMuted(id, req.month, !undo)
            if (r is ApiResult.Err) {
                // An older month has ended, so neither a mute nor an undo has anything left to do.
                if (NotificationMutes.alreadyEnded(r.error)) return MuteStep.Remove
                error = r.error
                break
            }
        }
        if (error == null) return if (undo) MuteStep.Remove else MuteStep.Show(PushNotifications.muteDone(req))
        if (NotificationMutes.retryable(error) && now() - tappedAt < NotificationMutes.RETRY_WINDOW_MS) return MuteStep.Retry
        return MuteStep.Show(if (undo) PushNotifications.undoFailed(req, error) else PushNotifications.muteFailed(req, error))
    }
}

/** What opening Accounts with a Fix connection id does (events.md §2.2). */
sealed interface FixConnectionOutcome {
    /** Launch the bank's update flow. */
    data class Launch(val itemId: String) : FixConnectionOutcome
    /** Fixed meanwhile (another device): no Link; the snackbar says [message] ("BCU is connected again."). */
    data class AlreadyConnected(val message: String) : FixConnectionOutcome
    /** A member (role changed since the send), or the connection is gone: just show Accounts. */
    data object Ignore : FixConnectionOutcome

    companion object {
        fun of(itemId: String, connection: Connection?, canManageBanks: Boolean): FixConnectionOutcome = when {
            !canManageBanks || connection == null -> Ignore
            connection.status == ConnectionStatus.Connected -> AlreadyConnected(NotificationCopy.reconnected(connection.institutionName))
            else -> Launch(itemId)
        }
    }
}

/** What opening Accounts with a balance alert's account does (balance-alerts plan §4, §7). Never a sheet, for anyone. */
sealed interface AccountOpenOutcome {
    /**
     * Scroll that account's row into view and move TalkBack / VoiceOver focus to it. [groupKey]: its "Accounts in
     * QualitySpend" group (`AccountGroup.key`), opened first when it's closed.
     */
    data class Reveal(val accountId: String, val groupKey: String) : AccountOpenOutcome
    /** Gone, or hidden from QualitySpend: no scroll; the snackbar says [message]. */
    data class Gone(val message: String = NotificationCopy.ACCOUNT_GONE) : AccountOpenOutcome
    /** The accounts couldn't load: just Accounts (its own error state says so). */
    data object Ignore : AccountOpenOutcome
}

/** What opening Upcoming with a notification's series does (events.md §2.3). */
sealed interface SeriesOpenOutcome {
    /** Open the series' sheet. */
    data class Open(val seriesId: String) : SeriesOpenOutcome
    /** Charged meanwhile, hidden or gone: no sheet; the snackbar says [message]. */
    data class Gone(val merchant: String?) : SeriesOpenOutcome {
        val message: String get() = NotificationCopy.seriesGone(merchant)
    }
}

/**
 * Opening a screen from a notification tap, the same on both apps: each ViewModel reads its route argument once and
 * calls one of these, then acts on the outcome.
 */
object NotificationOpening {
    /** How long the Fix connection step waits for `me` (who this is decides whether Link may open). */
    const val ME_WAIT_MS = 10_000L

    /**
     * Fix connection for [itemId], given the connections just loaded ([connections]; null = they couldn't load). Waits
     * up to [meWaitMs] for `session.me` when it isn't known yet (a cold start).
     */
    suspend fun fixConnection(
        itemId: String,
        connections: List<Connection>?,
        session: SessionRepository,
        meWaitMs: Long = ME_WAIT_MS,
    ): FixConnectionOutcome {
        val me = session.me.value.value ?: withTimeoutOrNull(meWaitMs) { session.me.first { it.value != null } }?.value
        return FixConnectionOutcome.of(itemId, connections?.firstOrNull { it.id == itemId }, FamilyCapabilities.of(me).canManageBanks)
    }

    /**
     * A balance alert's [accountId] among the [connections] just loaded (null = they couldn't load). Only accounts shown
     * in QualitySpend have a row; owner and member alike get the scroll, never the account's sheet.
     */
    fun account(accountId: String, connections: List<Connection>?): AccountOpenOutcome {
        val list = connections ?: return AccountOpenOutcome.Ignore
        val account = list.flatMap { it.accounts }.firstOrNull { it.id == accountId && it.shown } ?: return AccountOpenOutcome.Gone()
        return AccountOpenOutcome.Reveal(account.id, account.group.key)
    }

    /**
     * The notification's series [id] in the Upcoming list. A cached list that lacks it is fetched again first, since it
     * may predate the series; the merchant of a gone series comes from the hidden merchants when it's there.
     */
    suspend fun series(repo: UpcomingRepository, id: String): SeriesOpenOutcome {
        var list = repo.list.value.value
        if (list?.item(id) == null) list = repo.refresh().getOrNull() ?: list
        if (list?.item(id) != null) return SeriesOpenOutcome.Open(id)
        return SeriesOpenOutcome.Gone(list?.dismissed?.firstOrNull { it.id == id }?.merchant)
    }
}
