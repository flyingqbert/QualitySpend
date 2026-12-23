package com.qualityspend.app.feature.notifications

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.core.push.NotificationDeviceRead
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.navigation.LocalSnackbarHostState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerRowMinHeight
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.NotificationEventRow
import com.qualityspend.shared.display.NotificationSettingsDisplay
import com.qualityspend.shared.display.NotificationsContent
import com.qualityspend.shared.display.NotificationsSheetView
import com.qualityspend.shared.display.PermissionBanner
import com.qualityspend.shared.display.PermissionBannerAction
import com.qualityspend.shared.display.QuietHoursCard
import com.qualityspend.shared.display.QuietTimeList
import com.qualityspend.shared.model.NotificationChannelId

/**
 * Hosts the notifications sheet for a screen (Accounts): reads the phone's permission on resume and after the system
 * request, launches that request (Android 13+, only from this UI), opens the phone's settings pages, shows messages.
 */
@Composable
fun NotificationsHost(vm: NotificationsViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val read = { vm.onAction(NotificationsAction.DeviceRead(NotificationDeviceRead.read(context))) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        read()
        vm.onAction(NotificationsAction.Resumed)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { read() }
    LaunchedEffect(state.askPermission) {
        if (!state.askPermission) return@LaunchedEffect
        vm.onAction(NotificationsAction.PermissionAsked)
        if (NotificationDeviceRead.hasRuntimePermission) request.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val sheetSnackbar = remember { SnackbarHostState() }
    CompositionLocalProvider(LocalSnackbarHostState provides if (state.open) sheetSnackbar else LocalSnackbarHostState.current) {
        MessageEffect(state.message, onShown = { vm.onAction(NotificationsAction.MessageShown) })
    }
    if (state.open) {
        NotificationsSheet(
            state, vm::onAction,
            onOpenSettings = { channel -> runCatching { context.startActivity(NotificationDeviceRead.settingsIntent(context, channel)) } },
            snackbar = sheetSnackbar,
        )
    }
}

/**
 * Accounts › Notifications (design/push-notifications/settings-sheet.md): a switch per event and quiet hours; with
 * quiet hours on, Starts / Ends swap the content to the time list (back returns). [onOpenSettings]: the app's
 * notification settings (null) or one channel's. Stateless: previews and Paparazzi render it with `asSheet = false`.
 */
@Composable
fun NotificationsSheet(
    state: NotificationsUiState,
    onAction: (NotificationsAction) -> Unit,
    onOpenSettings: (NotificationChannelId?) -> Unit,
    asSheet: Boolean = true,
    snackbar: SnackbarHostState? = null,
) {
    val list = state.timeList
    FeatureSheet(
        title = list?.title ?: NotificationSettingsDisplay.SHEET_TITLE,
        onDismiss = { onAction(NotificationsAction.Close) },
        asSheet = asSheet,
        snackbar = snackbar,
        onBack = list?.let { { onAction(NotificationsAction.BackToMain) } },
        backLabel = list?.backLabel ?: NotificationSettingsDisplay.BACK,
    ) {
        // System and gesture Back from the time list return to the main content, like its back button.
        BackHandler(enabled = list != null) { onAction(NotificationsAction.BackToMain) }
        if (list != null) TimeList(list, onAction) else MainContent(state.view, onAction, onOpenSettings)
    }
}

@Composable
private fun MainContent(view: NotificationsSheetView, onAction: (NotificationsAction) -> Unit, onOpenSettings: (NotificationChannelId?) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val content = view.content
        when {
            view.loading -> {
                SkeletonList(rows = 4)
                SkeletonList(rows = 3)
            }
            view.error != null -> ErrorState(view.error!!, onRetry = { onAction(NotificationsAction.Retry) }, title = NotificationSettingsDisplay.LOAD_ERROR_TITLE)
            content != null -> {
                view.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(NotificationsAction.Retry) }) }
                Settings(content, onAction, onOpenSettings)
            }
        }
    }
}

@Composable
private fun Settings(content: NotificationsContent, onAction: (NotificationsAction) -> Unit, onOpenSettings: (NotificationChannelId?) -> Unit) {
    content.banner?.let { b ->
        PermissionBannerCard(b, onClick = {
            when (b.action) {
                PermissionBannerAction.Request -> onAction(NotificationsAction.RequestPermission)
                PermissionBannerAction.OpenSettings -> onOpenSettings(null)
            }
        })
    }
    QsListCard(content.events) { row ->
        when (row) {
            is NotificationEventRow.Toggle -> SwitchRow(row.title, row.description, row.checked, row.accessibilityLabel) {
                onAction(NotificationsAction.SetEnabled(row.switch, it))
            }
            is NotificationEventRow.ChannelOff -> NavigationRow(
                row.title, onClick = { onOpenSettings(row.channel) },
                subtitle = row.subtitle, trailing = row.trailing, onClickLabel = row.actionLabel,
                modifier = Modifier.semantics { contentDescription = row.accessibilityLabel },
            )
        }
    }
    QuietHours(content.quietHours, onAction)
}

@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, spokenName: String, onChange: (Boolean) -> Unit) {
    QsLabeledSwitch(
        label = title, checked = checked, onCheckedChange = onChange, description = description,
        // One stop: "Over budget alerts. When a category goes over its budget this month., switch, on".
        accessibilityLabel = "$spokenName. $description",
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun QuietHours(card: QuietHoursCard, onAction: (NotificationsAction) -> Unit) {
    val large = isLargeFontScale()
    QsListCard {
        SwitchRow(card.title, card.description, card.checked, card.accessibilityLabel) {
            onAction(NotificationsAction.SetEnabled(com.qualityspend.shared.model.NotificationSwitch.QuietHours, it))
        }
        card.times.forEach { t ->
            QsDivider()
            // At 1.5× the value moves under the title, so the title keeps the width.
            NavigationRow(
                t.title, onClick = { onAction(NotificationsAction.OpenTime(t.edge)) },
                trailing = t.value.takeUnless { large }, subtitle = t.value.takeIf { large }, onClickLabel = t.actionLabel,
            )
        }
    }
}

/** Neutral (surface, muted BellOff, ink text): an off permission isn't a warning state. */
@Composable
private fun PermissionBannerCard(banner: PermissionBanner, onClick: () -> Unit) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    QsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(QsIcons.BellOff, contentDescription = null, tint = c.muted, modifier = Modifier.padding(top = 2.dp).size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(banner.title, style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.semantics { heading() })
                Text(banner.body, style = QsTheme.type.caption, color = c.ink)
            }
            if (!large) QsSecondaryButton(banner.actionLabel, onClick, size = QsButtonSize.Small)
        }
        if (large) QsSecondaryButton(banner.actionLabel, onClick, Modifier.fillMaxWidth().padding(top = 12.dp))
    }
}

/** settings.md §2.5: 48 half-hour times, opened with the current one in the middle; a tap saves and goes back. */
@Composable
private fun TimeList(list: QuietTimeList, onAction: (NotificationsAction) -> Unit) {
    val density = LocalDensity.current
    val screenPx = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val rowPx = with(density) { PickerRowMinHeight.toPx() }
    // Opens with the selected time about mid-sheet (the sheet's list is most of the screen); clamped at the ends.
    val scroll = rememberScrollState((list.selectedIndex * rowPx - screenPx * 0.35f).toInt().coerceAtLeast(0))
    Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
        PickerList(list.options, onPick = { if (it.enabled) onAction(NotificationsAction.PickTime(it.id)) })
    }
}
