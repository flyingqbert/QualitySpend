package com.qualityspend.app.core.push

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import com.qualityspend.app.MainActivity
import com.qualityspend.app.R
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.NotificationAction
import com.qualityspend.shared.display.PostedNotification
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.model.NotificationRoute

/**
 * Draws [PostedNotification]s (delivery.md §6.1): `notify(tag = nid, id = 1)`, accent tint, the monochrome mark,
 * `VISIBILITY_PRIVATE` with the public version, BigText or Inbox style. Taps and Fix connection open [MainActivity]
 * with the route in its extras ([NotificationIntents]); Mute, Mute all and Undo go to [NotificationActionReceiver].
 */
class PushNotifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    fun post(n: PostedNotification) {
        // Android 13+ without the permission: nothing can be posted (P3's Notifications sheet asks for it).
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        manager.notify(n.tag, ID, build(n))
    }

    fun cancel(tag: String) = manager.cancel(tag, ID)

    fun build(n: PostedNotification): Notification {
        val accent = ContextCompat.getColor(context, R.color.notification_accent)
        val public = NotificationCompat.Builder(context, n.channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(accent)
            .setContentTitle(n.publicTitle)
            .apply { n.publicBody?.let(::setContentText) }
            .build()
        val b = NotificationCompat.Builder(context, n.channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(accent)
            .setContentTitle(n.title)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(n.autoCancel)
            .setSilent(n.silent)
        if (n.body.isNotEmpty()) b.setContentText(n.body)
        if (n.lines.isNotEmpty()) {
            b.setStyle(NotificationCompat.InboxStyle().also { s -> n.lines.forEach(s::addLine) })
        } else if (n.body.isNotEmpty()) {
            b.setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
        }
        n.whenMs?.let { b.setWhen(it).setShowWhen(true) }
        n.timeoutMs?.let(b::setTimeoutAfter)
        n.tap?.let { b.setContentIntent(NotificationIntents.open(context, it, requestCode(n.tag, TAP))) }
        when (val a = n.action) {
            is NotificationAction.Open -> b.addAction(
                NotificationCompat.Action.Builder(0, a.label, NotificationIntents.open(context, a.route, requestCode(n.tag, ACTION))).build(),
            )
            is NotificationAction.Mute -> b.addAction(background(a.label, NotificationActionReceiver.ACTION_MUTE, a.request, requestCode(n.tag, ACTION)))
            is NotificationAction.Undo -> b.addAction(background(a.label, NotificationActionReceiver.ACTION_UNDO, a.request, requestCode(n.tag, UNDO)))
            null -> Unit
        }
        return b.build()
    }

    /** Mute and Undo only silence alerts, so they run without unlocking (API 31+; explicit, though it's the default). */
    private fun background(label: String, action: String, req: MuteRequest, code: Int): NotificationCompat.Action {
        val intent = Intent(context, NotificationActionReceiver::class.java).setAction(action).putExtras(NotificationIntents.muteExtras(req))
        val pi = PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Action.Builder(0, label, pi).setAuthenticationRequired(false).build()
    }

    companion object {
        private const val TAG = "PushNotifier"
        const val ID = 1
        private const val TAP = 0
        private const val ACTION = 1
        private const val UNDO = 2

        /** One request code per notification and intent kind, so intents for different notifications don't overwrite each other. */
        internal fun requestCode(tag: String, kind: Int) = 31 * tag.hashCode() + kind

        /** Android importance per channel (events.md §4.4; fixed once created, so re-auth has two channels). */
        val importance: Map<String, Int> = mapOf(
            "over_budget" to NotificationManagerCompat.IMPORTANCE_DEFAULT,
            "bank_stopped" to NotificationManagerCompat.IMPORTANCE_HIGH,
            "bank_soon" to NotificationManagerCompat.IMPORTANCE_DEFAULT,
            "upcoming" to NotificationManagerCompat.IMPORTANCE_DEFAULT,
            "review" to NotificationManagerCompat.IMPORTANCE_LOW,
        )

        /** The five channels, at app start. Idempotent (an existing channel keeps the person's choices); never deleted. */
        fun createChannels(context: Context) {
            val channels = NotificationCopy.channelNames.map { (id, name) ->
                NotificationChannelCompat.Builder(id, importance.getValue(id))
                    .setName(name)
                    .setDescription(NotificationCopy.channelDescriptions[id])
                    .build()
            }
            runCatching { NotificationManagerCompat.from(context).createNotificationChannelsCompat(channels) }
                .onFailure { Log.w(TAG, "Channels not created: ${it.javaClass.simpleName}") }
        }

        /** At sign-out (after the token store is cleared): the shown alerts and pending mutes are the previous person's. */
        fun clearAll(context: Context) {
            runCatching { NotificationManagerCompat.from(context).cancelAll() }
            runCatching { WorkManager.getInstance(context).cancelAllWorkByTag(MuteWorker.TAG) }
        }
    }
}

/** The route in [MainActivity]'s extras (`qs.notification.*`), and a mute request in the receiver's. */
object NotificationIntents {
    const val ACTION_OPEN = "com.qualityspend.app.OPEN_NOTIFICATION"
    private const val PREFIX = "qs.notification."
    private const val NID = "qs.mute.nid"
    private const val IDS = "qs.mute.categoryIds"
    private const val MONTH = "qs.mute.month"
    private const val NAME = "qs.mute.categoryName"

    fun open(context: Context, route: NotificationRoute, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN).putExtras(routeExtras(route))
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun routeExtras(route: NotificationRoute): Bundle = Bundle().apply { route.encode().forEach { (k, v) -> putString(PREFIX + k, v) } }

    /** The route a notification opened the app with, or null for any other intent. */
    fun route(extras: Bundle?): NotificationRoute? {
        if (extras == null) return null
        val map = extras.keySet().filter { it.startsWith(PREFIX) }.associate { it.removePrefix(PREFIX) to extras.getString(it) }
        return if (map.isEmpty()) null else NotificationRoute.decode(map)
    }

    fun muteExtras(req: MuteRequest): Bundle = Bundle().apply {
        putString(NID, req.nid)
        putString(IDS, req.categoryIds.joinToString(","))
        putString(MONTH, req.month)
        req.categoryName?.let { putString(NAME, it) }
    }

    fun muteRequest(extras: Bundle?): MuteRequest? {
        extras ?: return null
        val ids = extras.getString(IDS)?.split(",")?.filter { it.isNotEmpty() }.orEmpty()
        return MuteRequest(
            nid = extras.getString(NID) ?: return null,
            categoryIds = ids.ifEmpty { return null },
            month = extras.getString(MONTH) ?: return null,
            categoryName = extras.getString(NAME),
        )
    }
}
