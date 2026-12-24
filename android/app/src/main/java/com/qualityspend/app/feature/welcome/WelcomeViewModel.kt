package com.qualityspend.app.feature.welcome

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.core.push.NotificationDeviceRead
import com.qualityspend.app.core.welcome.WelcomeRequests
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.display.ShellSheet
import com.qualityspend.shared.display.ShellSheetOrder
import com.qualityspend.shared.display.WelcomeFinishAction
import com.qualityspend.shared.display.WelcomePage
import com.qualityspend.shared.display.WelcomePlatform
import com.qualityspend.shared.display.WelcomeSeen
import com.qualityspend.shared.display.welcomeDue
import com.qualityspend.shared.display.welcomeFinish
import com.qualityspend.shared.display.welcomePages
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.prefs.NotificationPermissionStore
import com.qualityspend.shared.prefs.PendingGuidesStore
import com.qualityspend.shared.repo.SessionRepository
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val Platform = WelcomePlatform.Phone

/**
 * Getting started's sheet. [pages] are what it opened with (a role change while it's open waits for the next open).
 * [permission]: this phone's notification state (null until read), which picks the header's Skip and the last page's
 * buttons. [askPermission] / [openSettings]: one-off events for the host. [instance]: changes with every new ViewModel
 * (a process death), so the sheet's remembered page isn't restored then: it opens at page 1 again (plan §1.3 rule 5).
 */
@Immutable
data class WelcomeUiState(
    val open: Boolean = false,
    val replay: Boolean = false,
    val pages: List<WelcomePage> = emptyList(),
    val permission: PermissionStatus? = null,
    val askPermission: Boolean = false,
    val openSettings: Boolean = false,
    val message: UiMessage? = null,
    val instance: Int = 0,
)

sealed interface WelcomeAction {
    /** What the shell has open or waiting ([busy]) and what this run went through ([thisRun]: a notification tap, a re-auth). */
    data class Shell(val busy: Set<ShellSheet>, val thisRun: Set<ShellSheet>) : WelcomeAction
    /** A page settled on screen. */
    data class PageShown(val page: Int) : WelcomeAction
    /** Any way out: Skip that closes, ×, Not now, Done, a swipe down, a tap outside, Back. */
    data object Leave : WelcomeAction
    /** The last page's primary button. */
    data object Primary : WelcomeAction
    data object PermissionAsked : WelcomeAction
    /** The system prompt's answer (a dismissed prompt is a no). */
    data class PermissionResult(val granted: Boolean) : WelcomeAction
    data class DeviceRead(val read: NotificationDeviceRead) : WelcomeAction
    data object SettingsOpened : WelcomeAction
    data object MessageShown : WelcomeAction
}

/**
 * Getting started (design/onboarding/plan.md), hosted once in the shell. Opens by itself when shared [welcomeDue] says so
 * (`me` loaded with `seenGuides` lacking `welcome`, nothing in this person's [PendingGuidesStore], nothing above it in
 * [ShellSheetOrder]); [WelcomeRequests] replays it (Accounts, Developer options), which never marks it seen. Seen is
 * written once ([WelcomeSeen]): when the alerts page opens or at the first way out, through
 * [SessionRepository.markGuideSeen] (pending on disk first, then `me`, then the PUT).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WelcomeViewModel(
    private val session: SessionRepository,
    pending: PendingGuidesStore,
    permissionStore: NotificationPermissionStore,
    requests: WelcomeRequests,
    /** Android 13+: there's a system prompt to show. */
    private val canAsk: () -> Boolean = { NotificationDeviceRead.hasRuntimePermission },
) : ViewModel() {
    private data class Local(
        val open: Boolean = false,
        val replay: Boolean = false,
        val pages: List<WelcomePage> = emptyList(),
        /** Seen was written this run (or the sheet already opened by itself and closed): never auto-open again. */
        val written: Boolean = false,
        val ask: Boolean = false,
        val openSettings: Boolean = false,
        val message: UiMessage? = null,
        /** Null until the shell has said what it has open. */
        val busy: Set<ShellSheet>? = null,
        val thisRun: Set<ShellSheet> = emptySet(),
    )

    private val local = MutableStateFlow(Local())
    private val device = MutableStateFlow<NotificationDeviceRead?>(null)
    private val instance = Random.nextInt()

    private val permission: StateFlow<PermissionStatus?> = combine(device, permissionStore.requestedOnce) { d, asked ->
        d?.let { NotificationPermission.from(it.inputs(asked)).status }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<WelcomeUiState> = combine(local, permission) { l, p ->
        WelcomeUiState(l.open, l.replay, l.pages, p, l.ask, l.openSettings, l.message, instance)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, WelcomeUiState(instance = instance))

    init {
        val pendingSeen = session.me.map { it.value?.userId }.distinctUntilChanged()
            .flatMapLatest { id -> if (id == null) flowOf(emptySet()) else pending.pending(id) }
        viewModelScope.launch {
            combine(session.me, pendingSeen, local) { me, seen, l ->
                val busy = l.busy ?: return@combine false
                !l.open && !l.written &&
                    welcomeDue(me.value, Platform, seen, ShellSheetOrder.blocks(ShellSheet.Welcome, busy, l.thisRun))
            }.distinctUntilChanged().collect { due -> if (due) open(replay = false) }
        }
        viewModelScope.launch { requests.replays.collect { open(replay = true) } }
    }

    private fun open(replay: Boolean) {
        val me = session.me.value.value
        val caps = FamilyCapabilities.of(me)
        local.update {
            if (it.open) it
            else it.copy(open = true, replay = replay, pages = welcomePages(caps.canManageBanks, caps.canJoinFamily, me?.familyOwnerName, Platform))
        }
    }

    fun onAction(action: WelcomeAction) {
        when (action) {
            is WelcomeAction.Shell -> local.update { it.copy(busy = action.busy, thisRun = it.thisRun + action.thisRun) }
            is WelcomeAction.PageShown -> {
                val l = local.value
                if (l.open && WelcomeSeen.writesOnPage(action.page, Platform, l.written, l.replay)) markSeen()
            }
            WelcomeAction.Leave -> leave()
            WelcomeAction.Primary -> when (welcomeFinish(permission.value, Platform).action) {
                WelcomeFinishAction.RequestPermission -> if (canAsk()) local.update { it.copy(ask = true) } else leave()
                WelcomeFinishAction.OpenSettings -> {
                    leave()
                    local.update { it.copy(openSettings = true) }
                }
                WelcomeFinishAction.Close -> leave()
            }
            WelcomeAction.PermissionAsked -> local.update { it.copy(ask = false) }
            is WelcomeAction.PermissionResult -> {
                // Closes whatever the answer; the snackbar shows behind, on the screen the sheet was over.
                if (local.value.open) leave()
                val text = if (action.granted) R.string.welcome_notifications_on else R.string.welcome_notifications_off
                local.update { it.copy(message = UiMessage(UiText.res(text))) }
            }
            is WelcomeAction.DeviceRead -> device.value = action.read
            WelcomeAction.SettingsOpened -> local.update { it.copy(openSettings = false) }
            WelcomeAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun leave() {
        val l = local.value
        if (!l.open) return
        if (WelcomeSeen.writesOnLeave(l.written, l.replay)) markSeen()
        local.update { it.copy(open = false, replay = false, ask = false) }
    }

    /** No error is shown: the pending entry is on disk and is sent again after the next `me` load. */
    private fun markSeen() {
        local.update { it.copy(written = true) }
        viewModelScope.launch { session.markGuideSeen(Me.GUIDE_WELCOME) }
    }
}
