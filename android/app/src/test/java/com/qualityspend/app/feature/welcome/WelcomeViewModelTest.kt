package com.qualityspend.app.feature.welcome

import com.qualityspend.app.R
import com.qualityspend.app.core.push.NotificationDeviceRead
import com.qualityspend.app.core.welcome.WelcomeRequests
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.ShellSheet
import com.qualityspend.shared.display.WelcomeText
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.prefs.MemoryNotificationPermissionStore
import kotlinx.coroutines.flow.first
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** Getting started (design/onboarding/plan.md §1, §8): when it opens, when it counts as seen, the permission ask. */
class WelcomeViewModelTest : VmTest() {
    private val backend = FakeBackend().apply { setSeenGuides(listOf(Me.GUIDE_BILLS)) }
    private val permissionStore = MemoryNotificationPermissionStore()
    private val requests = WelcomeRequests()
    private val person get() = backend.data.me.userId

    private fun vm(canAsk: Boolean = true) = WelcomeViewModel(backend.session, backend.pendingGuides, permissionStore, requests, canAsk = { canAsk })
    private fun WelcomeViewModel.shell(busy: Set<ShellSheet> = emptySet(), thisRun: Set<ShellSheet> = emptySet()) = onAction(WelcomeAction.Shell(busy, thisRun))

    /** Android 13+, POST_NOTIFICATIONS not granted; [rationale] after a deny. */
    private fun android13(granted: Boolean = false, rationale: Boolean = false) =
        WelcomeAction.DeviceRead(NotificationDeviceRead(33, granted, rationale, appNotificationsEnabled = true, blockedChannels = emptySet(), is24Hour = false))

    private suspend fun pending() = backend.pendingGuides.pending(person).first()

    @Test fun `opens by itself once the shell says nothing is above it, with the owner's five pages`() = runVm {
        val vm = vm()
        assertFalse(vm.state.value.open) // the shell hasn't reported yet
        vm.shell()
        val s = vm.state.value
        assertTrue(s.open)
        assertFalse(s.replay)
        assertEquals(5, s.pages.size)
        assertEquals(WelcomeText.BANK_TITLE, s.pages.first().title)
    }

    @Test fun `never opens for an older server, a person who has seen it, or one with it pending on this device`() = runVm {
        backend.setSeenGuides(null)
        vm().also { it.shell() }.let { assertFalse(it.state.value.open) }
        backend.setSeenGuides(listOf(Me.GUIDE_WELCOME))
        vm().also { it.shell() }.let { assertFalse(it.state.value.open) }
        backend.setSeenGuides(emptyList())
        backend.pendingGuides.add(person, Me.GUIDE_WELCOME)
        vm().also { it.shell() }.let { assertFalse(it.state.value.open) }
    }

    @Test fun `waits for Join a family, and skips a run that started from a notification tap`() = runVm {
        val vm = vm()
        vm.shell(busy = setOf(ShellSheet.JoinFamily))
        assertFalse(vm.state.value.open)
        vm.shell()
        assertTrue(vm.state.value.open)

        val fromTap = vm()
        fromTap.shell(busy = setOf(ShellSheet.NotificationRoute), thisRun = setOf(ShellSheet.NotificationRoute))
        fromTap.shell() // the tap was handled; still this run
        assertFalse(fromTap.state.value.open)
    }

    @Test fun `a member gets the member pages`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        backend.setSeenGuides(emptyList())
        val vm = vm().also { it.shell() }
        assertEquals(WelcomeText.memberBankTitle("Matt"), vm.state.value.pages.first().title)
        assertEquals(WelcomeText.ALERTS_TEXT_MEMBER, vm.state.value.pages.last().text)
    }

    @Test fun `reaching the alerts page writes seen once, and leaving after it doesn't write again or reopen`() = runVm {
        val vm = vm().also { it.shell() }
        vm.onAction(WelcomeAction.PageShown(0))
        assertTrue(backend.guidePuts.isEmpty())
        vm.onAction(WelcomeAction.PageShown(4))
        assertEquals(listOf(Me.GUIDE_WELCOME), backend.guidePuts)
        vm.onAction(WelcomeAction.Leave)
        assertFalse(vm.state.value.open)
        assertEquals(listOf(Me.GUIDE_WELCOME), backend.guidePuts)
        vm.shell()
        assertFalse(vm.state.value.open)
    }

    @Test fun `leaving on page 1 writes seen, a failed PUT keeps it pending on disk and it never reopens`() = runVm {
        val vm = vm().also { it.shell() }
        backend.failNext = AppError.Offline
        vm.onAction(WelcomeAction.Leave)
        assertTrue(backend.guidePuts.isEmpty())
        // Pending was written before the PUT, and the PUT failing left it there.
        assertEquals(setOf(Me.GUIDE_WELCOME), pending())
        assertFalse(vm().also { it.shell() }.state.value.open)
    }

    @Test fun `a replay opens even when seen, and never PUTs or touches the pending set`() = runVm {
        backend.setSeenGuides(listOf(Me.GUIDE_WELCOME))
        val vm = vm().also { it.shell() }
        requests.replay()
        assertTrue(vm.state.value.open)
        assertTrue(vm.state.value.replay)
        vm.onAction(WelcomeAction.PageShown(4))
        vm.onAction(WelcomeAction.Leave)
        assertFalse(vm.state.value.open)
        assertTrue(backend.guidePuts.isEmpty())
        assertTrue(pending().isEmpty())
    }

    @Test fun `Turn on notifications asks, then closes with the result either way`() = runVm {
        val vm = vm().also { it.shell() }
        vm.onAction(android13())
        assertEquals(PermissionStatus.NotAsked, vm.state.value.permission)
        vm.onAction(WelcomeAction.PageShown(4))
        vm.onAction(WelcomeAction.Primary)
        assertTrue(vm.state.value.askPermission)
        assertTrue(vm.state.value.open) // stays up behind the system prompt
        vm.onAction(WelcomeAction.PermissionAsked)
        vm.onAction(WelcomeAction.PermissionResult(granted = false))
        val s = vm.state.value
        assertFalse(s.open)
        assertEquals(R.string.welcome_notifications_off, (s.message!!.text as UiText.Res).id)
        assertEquals(listOf(Me.GUIDE_WELCOME), backend.guidePuts)

        vm.onAction(WelcomeAction.MessageShown)
        requests.replay()
        vm.onAction(WelcomeAction.Primary)
        vm.onAction(WelcomeAction.PermissionResult(granted = true))
        assertEquals(R.string.welcome_notifications_on, (vm.state.value.message!!.text as UiText.Res).id)
        assertEquals(listOf(Me.GUIDE_WELCOME), backend.guidePuts) // the replay sent nothing
    }

    @Test fun `first deny reads Can ask again, the second Blocked, whose Open settings closes and opens the phone's settings`() = runVm {
        val vm = vm().also { it.shell() }
        permissionStore.setRequestedOnce()
        vm.onAction(android13(rationale = true))
        assertEquals(PermissionStatus.CanAskAgain, vm.state.value.permission)
        vm.onAction(android13(rationale = false))
        assertEquals(PermissionStatus.Blocked, vm.state.value.permission)
        vm.onAction(WelcomeAction.Primary)
        assertFalse(vm.state.value.open)
        assertTrue(vm.state.value.openSettings)
        assertFalse(vm.state.value.askPermission)
        assertEquals(listOf(Me.GUIDE_WELCOME), backend.guidePuts)
    }

    @Test fun `Done when already granted closes, and there's no prompt below Android 13`() = runVm {
        val vm = vm(canAsk = false).also { it.shell() }
        vm.onAction(android13(granted = true))
        assertEquals(PermissionStatus.Granted, vm.state.value.permission)
        vm.onAction(WelcomeAction.Primary)
        assertFalse(vm.state.value.open)
        assertFalse(vm.state.value.askPermission)
        assertNull(vm.state.value.message)
    }
}
