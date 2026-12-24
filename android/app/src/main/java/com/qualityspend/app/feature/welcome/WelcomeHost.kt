package com.qualityspend.app.feature.welcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.core.push.NotificationDeviceRead
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.notifications.rememberNotificationPermissionRequest
import com.qualityspend.shared.display.ShellSheet

/**
 * The one Getting started sheet, in the signed-in shell (AppRoot), over whatever tab shows. [busy]: what the shell has
 * open or waiting above it (shared `ShellSheetOrder`); [thisRun]: a notification tap or re-auth this run, after which it
 * waits for the next plain start. Reads the phone's permission on resume and after the prompt, asks through the shared
 * request path (requestedOnce first), opens the phone's settings, and shows the result snackbar once the sheet has closed.
 */
@Composable
fun WelcomeHost(vm: WelcomeViewModel, busy: Set<ShellSheet>, thisRun: Set<ShellSheet>) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(busy, thisRun) { vm.onAction(WelcomeAction.Shell(busy, thisRun)) }
    val read = { vm.onAction(WelcomeAction.DeviceRead(NotificationDeviceRead.read(context))) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { read() }
    val request = rememberNotificationPermissionRequest { granted ->
        read()
        vm.onAction(WelcomeAction.PermissionResult(granted))
    }
    LaunchedEffect(state.askPermission) {
        if (!state.askPermission) return@LaunchedEffect
        vm.onAction(WelcomeAction.PermissionAsked)
        request()
    }
    LaunchedEffect(state.openSettings) {
        if (!state.openSettings) return@LaunchedEffect
        vm.onAction(WelcomeAction.SettingsOpened)
        runCatching { context.startActivity(NotificationDeviceRead.settingsIntent(context, null)) }
    }
    MessageEffect(state.message, onShown = { vm.onAction(WelcomeAction.MessageShown) })
    // A new ViewModel (after a process death) is a new key, so the pager's saved page isn't restored: page 1 again.
    if (state.open) key(state.instance) { WelcomeGuide(state.pages, state.permission, vm::onAction) }
}
