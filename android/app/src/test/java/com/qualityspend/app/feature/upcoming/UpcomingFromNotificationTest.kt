package com.qualityspend.app.feature.upcoming

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeUpcoming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** `UpcomingRoute(seriesId)` from an Upcoming notification (events.md §2.3). */
class UpcomingFromNotificationTest : VmTest() {
    private val backend = FakeBackend()
    private val ticker = TestDateTicker(backend.data.today)

    private fun vm(handle: SavedStateHandle) =
        UpcomingViewModel(backend.upcoming, backend.connectionsRepo, backend.categories, backend.labelsRepo, ticker, handle)

    @Test fun `the notification's series opens its sheet once`() = runVm {
        val handle = SavedStateHandle(mapOf("seriesId" to FakeUpcoming.XCEL))
        val vm = vm(handle); collect(vm.state); collect(vm.sheet)
        assertEquals("Xcel Energy", assertNotNull(vm.sheet.value).summary.title)
        assertNull(handle.get<String>("seriesId"))
        assertNull(vm.state.value.message)
    }

    @Test fun `a series that isn't coming up anymore says so instead`() = runVm {
        val vm = vm(SavedStateHandle(mapOf("seriesId" to "gone"))); collect(vm.state); collect(vm.sheet)
        assertNull(vm.sheet.value)
        assertEquals(UiText.Plain(NotificationCopy.seriesGone(null)), vm.state.value.message?.text)
    }

    @Test fun `no series, no sheet`() = runVm {
        val vm = vm(SavedStateHandle()); collect(vm.state); collect(vm.sheet)
        assertNull(vm.sheet.value)
        assertNull(vm.state.value.message)
    }
}
