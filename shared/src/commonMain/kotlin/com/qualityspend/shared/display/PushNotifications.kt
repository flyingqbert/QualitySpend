package com.qualityspend.shared.display

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.model.NotificationRoute
import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.route
import kotlinx.datetime.YearMonth

/**
 * One notification to post, before the platform builds it (delivery.md §6.1): Android draws it (`PushNotifier`); iOS
 * can use the mute flow's states for its local notifications. [PushNotifications.fromPayload] is the Android
 * payload → notification mapping. [tag] is the notification id (`nid`): a resend, the "Muting…" state, the
 * confirmation and the failure all replace the same notification. [tap] is where its body opens the app.
 */
data class PostedNotification(
    val tag: String,
    val channel: String,
    val title: String,
    val body: String,
    val publicTitle: String,
    val publicBody: String? = null,
    val lines: List<String> = emptyList(),
    /** Epoch ms of the send (`setWhen`), so a late delivery shows its real time; null = now. */
    val whenMs: Long? = null,
    val silent: Boolean = false,
    val autoCancel: Boolean = true,
    val timeoutMs: Long? = null,
    val tap: NotificationRoute? = null,
    val action: NotificationAction? = null,
)

/** A notification's one action. */
sealed interface NotificationAction {
    val label: String

    /** Opens the app (Fix connection: Android 12+ can't start an activity from a receiver). */
    data class Open(override val label: String, val route: NotificationRoute) : NotificationAction

    /** Mute or Mute all for this month, in the background. */
    data class Mute(override val label: String, val request: MuteRequest) : NotificationAction

    /** The confirmation's Undo, in the background. */
    data class Undo(override val label: String, val request: MuteRequest) : NotificationAction
}

/** What a Mute / Mute all / Undo acts on: the alert's [nid], its categories and the payload's [month] ("YYYY-MM"). */
data class MuteRequest(val nid: String, val categoryIds: List<String>, val month: String, val categoryName: String? = null) {
    val many: Boolean get() = categoryIds.size > 1
    val name: String get() = categoryName ?: "the category"
}

/** Payload → notification, and every state of the mute flow (events.md §2.1, delivery.md §6.1). */
object PushNotifications {
    const val OVER_BUDGET_CHANNEL = "over_budget"
    /** The mute confirmation disappears on its own (events.md §2.1). */
    const val UNDO_TIMEOUT_MS = 10_000L

    /** The recipient guard: show only what was sent to this install's registered device row (null = signed out). */
    fun accept(payload: PushPayload, registeredDeviceId: String?): Boolean = registeredDeviceId != null && payload.to == registeredDeviceId

    fun fromPayload(p: PushPayload): PostedNotification {
        val r = p.route()
        val action = when (p.actionKind) {
            PushActionKind.Mute -> {
                val id = p.categoryId
                val month = p.month
                if (id != null && month != null) {
                    NotificationAction.Mute(
                        p.action ?: NotificationCopy.muteAction(p.categoryName.orEmpty()),
                        MuteRequest(p.nid, listOf(id), month, p.categoryName),
                    )
                } else null
            }
            PushActionKind.MuteAll -> {
                val month = p.month
                if (p.categoryIds.isNotEmpty() && month != null) {
                    NotificationAction.Mute(p.action ?: NotificationCopy.MUTE_ALL, MuteRequest(p.nid, p.categoryIds, month))
                } else null
            }
            PushActionKind.Fix -> NotificationRoute.fix(r)?.let { NotificationAction.Open(p.action ?: NotificationCopy.FIX_CONNECTION, it) }
            null -> null
        }
        return PostedNotification(
            tag = p.nid,
            channel = p.channel,
            title = p.title,
            body = p.body,
            publicTitle = p.publicTitle,
            publicBody = p.publicBody,
            lines = p.lines,
            whenMs = p.sentAt,
            tap = NotificationRoute.tap(r),
            action = action,
        )
    }

    /** Replaces the alert the moment Mute is tapped: visible feedback, and nothing left to tap twice. */
    fun muting(req: MuteRequest) = progress(req, if (req.many) NotificationCopy.mutingAll(req.categoryIds.size) else NotificationCopy.muting(req.name))

    /** Replaces the confirmation the moment Undo is tapped. */
    fun unmuting(req: MuteRequest) = progress(req, if (req.many) NotificationCopy.unmutingAll(req.categoryIds.size) else NotificationCopy.unmuting(req.name))

    /** "Groceries muted for December" / "No more Groceries budget alerts this month.", with Undo; gone after 10 s. */
    fun muteDone(req: MuteRequest): PostedNotification {
        val month = YearMonth.parse(req.month)
        val (title, body) = if (req.many) NotificationCopy.muteAllDone(req.categoryIds.size, month) else NotificationCopy.muteDone(req.name, month)
        return PostedNotification(
            tag = req.nid, channel = OVER_BUDGET_CHANNEL, title = title, body = body,
            publicTitle = NotificationCopy.OVER_BUDGET_PUBLIC, silent = true, timeoutMs = UNDO_TIMEOUT_MS,
            tap = NotificationRoute.muteFailed(req.categoryIds, req.month),
            action = NotificationAction.Undo(NotificationCopy.UNDO, req),
        )
    }

    /** "Couldn't mute Groceries" + `AppError.message` (a save); its tap opens the category's purchases. */
    fun muteFailed(req: MuteRequest, error: AppError) = failure(
        req, if (req.many) NotificationCopy.muteAllFailed(req.categoryIds.size) else NotificationCopy.muteFailed(req.name), error,
    )

    /** "Couldn't undo the mute" + `AppError.message`. */
    fun undoFailed(req: MuteRequest, error: AppError) = failure(req, NotificationCopy.UNDO_FAILED, error)

    private fun progress(req: MuteRequest, title: String) = PostedNotification(
        tag = req.nid, channel = OVER_BUDGET_CHANNEL, title = title, body = "",
        publicTitle = NotificationCopy.OVER_BUDGET_PUBLIC, silent = true, autoCancel = false,
    )

    private fun failure(req: MuteRequest, title: String, error: AppError) = PostedNotification(
        tag = req.nid, channel = OVER_BUDGET_CHANNEL, title = title, body = error.message,
        publicTitle = NotificationCopy.OVER_BUDGET_PUBLIC, silent = true,
        tap = NotificationRoute.muteFailed(req.categoryIds, req.month),
    )
}
