package com.qualityspend.app.core.push

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.qualityspend.shared.model.NotificationChannelId
import com.qualityspend.shared.model.PermissionInputs

/**
 * What this phone says about notifications, read on resume (design/push-notifications/settings.md §3.2). The shared
 * `NotificationPermission.from` decides the state; `requestedOnce` comes from `NotificationPermissionStore`.
 */
data class NotificationDeviceRead(
    val sdkInt: Int,
    val runtimeGranted: Boolean,
    val shouldShowRationale: Boolean,
    val appNotificationsEnabled: Boolean,
    val blockedChannels: Set<String>,
    val is24Hour: Boolean,
) {
    fun inputs(requestedOnce: Boolean) = PermissionInputs.Android(sdkInt, runtimeGranted, shouldShowRationale, requestedOnce, appNotificationsEnabled, blockedChannels)

    companion object {
        /** Whether this phone has the runtime permission to ask for (Android 13+). */
        val hasRuntimePermission: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        fun read(context: Context): NotificationDeviceRead {
            val sdk = Build.VERSION.SDK_INT
            val activity = context.findActivity()
            val granted = sdk < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val rationale = sdk >= Build.VERSION_CODES.TIRAMISU && activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            val nm = NotificationManagerCompat.from(context)
            val blocked = NotificationChannelId.entries
                .filter { nm.getNotificationChannelCompat(it.id)?.importance == NotificationManagerCompat.IMPORTANCE_NONE }
                .map { it.id }.toSet()
            return NotificationDeviceRead(sdk, granted, rationale, nm.areNotificationsEnabled(), blocked, DateFormat.is24HourFormat(context))
        }

        /** The app's notification settings page, or one channel's ([channel]). */
        fun settingsIntent(context: Context, channel: NotificationChannelId?): Intent =
            Intent(if (channel != null) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .apply { if (channel != null) putExtra(Settings.EXTRA_CHANNEL_ID, channel.id) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
