package com.qualityspend.app.feature.upcoming

import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeUpcoming
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpcomingViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private val today = backend.data.today
    private val ticker = TestDateTicker(today)

    private fun vm() = UpcomingViewModel(backend.upcoming, backend.connectionsRepo, backend.categories, backend.labelsRepo, ticker)

    private val UpcomingUiState.merchants get() = content.sections.flatMap { s -> s.rows.map { it.merchant } }

    @Test fun `opening a row loads its sheet with the newest charges`() = runVm {
        val vm = vm(); collect(vm.state); collect(vm.sheet)
        vm.onAction(UpcomingAction.OpenSeries(FakeUpcoming.XCEL))
        val sheet = assertNotNull(vm.sheet.value)
        assertEquals("Xcel Energy", sheet.summary.title)
        assertEquals(6, sheet.charges.size)
        assertFalse(sheet.chargesLoading)
    }

    @Test fun `Not recurring closes the sheet, hides the row, and Undo brings it back`() = runVm {
        val vm = vm(); collect(vm.state); collect(vm.sheet)
        vm.onAction(UpcomingAction.OpenSeries(FakeUpcoming.XCEL))
        vm.series.notRecurring(FakeUpcoming.XCEL)
        assertNull(vm.sheet.value)
        assertFalse("Xcel Energy" in vm.state.value.merchants)
        val message = assertNotNull(vm.series.message.value)
        assertEquals(UiText.Plain("Xcel Energy won't show as upcoming."), message.text)
        vm.series.messageShown()
        vm.series.undo(assertNotNull(message.undo))
        assertTrue("Xcel Energy" in vm.state.value.merchants)
    }

    @Test fun `a failed Not recurring rolls back and shows the save error`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.series.notRecurring(FakeUpcoming.NETFLIX)
        assertTrue("Netflix" in vm.state.value.merchants)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.series.message.value?.text)
    }

    @Test fun `a failed Undo keeps the row hidden and shows the save error`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.series.notRecurring(FakeUpcoming.XCEL)
        val undo = assertNotNull(vm.series.message.value?.undo)
        vm.series.messageShown()
        backend.failNext = AppError.Offline
        vm.series.undo(undo)
        assertFalse("Xcel Energy" in vm.state.value.merchants)
        assertTrue("Xcel Energy" in vm.state.value.content.dismissed.map { it.merchant })
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.series.message.value?.text)
    }

    @Test fun `Bring back takes the merchant off the hidden list`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(UpcomingAction.BringBack(FakeUpcoming.VENMO))
        assertEquals(listOf("YMCA"), vm.state.value.content.dismissed.map { it.merchant })
        assertEquals(UiText.Plain("Venmo is back in Upcoming."), vm.series.message.value?.text)
    }

    @Test fun `a failed Bring back keeps the merchant hidden and shows the save error`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.onAction(UpcomingAction.BringBack(FakeUpcoming.VENMO))
        assertEquals(listOf("Venmo", "YMCA"), vm.state.value.content.dismissed.map { it.merchant })
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.series.message.value?.text)
    }

    @Test fun `after midnight the list reads absolute dates with no total, and a failed refetch shows the banner`() = runVm {
        val vm = vm(); collect(vm.state)
        assertEquals("Next 30 days · about \$2,356", vm.state.value.content.sections[1].title)
        ticker.date.value = today.plus(DatePeriod(days = 1))
        val stale = vm.state.value.content
        assertEquals("Next 30 days", stale.sections[1].title)
        assertEquals("Sun, Nov 29 · Weekly", stale.sections[1].rows.first().subtitle)
        assertNull(stale.staleError)
        // The refetch for the new day fails: the cached rows stay under the banner.
        backend.setUpcoming(Loadable(backend.data.upcoming, error = AppError.Offline))
        assertEquals(AppError.Offline.readMessage, vm.state.value.content.staleError)
        assertEquals("Next 30 days", vm.state.value.content.sections[1].title)
    }

    @Test fun `a load error with nothing cached is the full error`() = runVm {
        backend.setUpcoming(Loadable(error = AppError.Offline))
        val vm = vm(); collect(vm.state)
        assertEquals(AppError.Offline.readMessage, vm.state.value.content.error)
        assertTrue(vm.state.value.content.sections.isEmpty())
    }

    @Test fun `Sync now refetches, and a failed sync says why with the read message`() = runVm {
        val upcoming = CountingUpcoming(backend.upcoming)
        val vm = UpcomingViewModel(upcoming, backend.connectionsRepo, backend.categories, backend.labelsRepo, ticker); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.onAction(UpcomingAction.Sync)
        assertFalse(vm.state.value.syncing)
        assertEquals(1, upcoming.refreshCalls)
        assertEquals(UiText.Plain(AppError.Offline.readMessage), vm.state.value.message?.text)
    }

    @Test fun `resume refetches only through refreshIfStale`() = runVm {
        val upcoming = CountingUpcoming(backend.upcoming)
        val vm = UpcomingViewModel(upcoming, backend.connectionsRepo, backend.categories, backend.labelsRepo, ticker); collect(vm.state)
        val before = upcoming.refreshIfStaleCalls
        vm.onAction(UpcomingAction.Resumed)
        assertEquals(before + 1, upcoming.refreshIfStaleCalls)
        assertEquals(0, upcoming.refreshCalls)
    }
}
