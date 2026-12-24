package com.qualityspend.app.feature.notifications

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.qualityspend.app.core.push.NotificationDeviceRead
import com.qualityspend.shared.prefs.NotificationPermissionStore
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * The one way the app asks for `POST_NOTIFICATIONS` (Accounts › Notifications and Getting started's last page): writes
 * `requestedOnce` to disk **first** (Android can't tell "never asked" from "denied for good" otherwise, and a process
 * death during the prompt must still find it), then shows the system prompt. [onResult] gets the answer; below Android 13
 * there is no prompt and it gets whether the app's notifications are on.
 */
@Composable
fun rememberNotificationPermissionRequest(
    store: NotificationPermissionStore = koinInject(),
    onResult: (granted: Boolean) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val result by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result(it) }
    return remember(store, launcher) {
        {
            scope.launch {
                requestNotificationPermission(store, NotificationDeviceRead.hasRuntimePermission) { runtime ->
                    if (runtime) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else result(NotificationDeviceRead.read(context).appNotificationsEnabled)
                }
            }
        }
    }
}

/** The order that matters: `requestedOnce` is on disk before [launch] runs. [runtime]: Android 13+ (a prompt exists). */
internal suspend fun requestNotificationPermission(store: NotificationPermissionStore, runtime: Boolean, launch: (runtime: Boolean) -> Unit) {
    if (runtime) store.setRequestedOnce()
    launch(runtime)
}
