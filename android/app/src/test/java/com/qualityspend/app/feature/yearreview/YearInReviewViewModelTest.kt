package com.qualityspend.app.feature.yearreview

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.repo.OverviewRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YearInReviewViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(year: Int = 2026, overview: OverviewRepository = backend.overview) =
        YearInReviewViewModel(SavedStateHandle(mapOf("year" to year)), overview, backend.connectionsRepo, backend.clock)

    /** Years that load only when the test says so. */
    private class SlowYears(private val real: OverviewRepository) : OverviewRepository by real {
        val flows = HashMap<Int, MutableStateFlow<Loadable<SpendingYear>>>()
        val asked = mutableListOf<Int>()
        override fun spendingYear(year: Int) = flows.getOrPut(year) { MutableStateFlow(Loadable()) }
        override suspend fun refreshSpendingYear(year: Int): ApiResult<SpendingYear> {
            asked += year
            return ApiResult.Err(AppError.Offline)
        }
        fun load(year: Int) { spendingYear(year).value = Loadable(real.spendingYear(year).value.value) }
        fun fail(year: Int) { spendingYear(year).value = spendingYear(year).value.copy(error = AppError.Offline) }
    }

    @Test fun `opens on the year asked for, with the month's total Overview shows`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertFalse(s.loading)
        assertEquals("2026", s.switcher.title)
        val november = assertNotNull(s.review).months[10]
        assertEquals("\$2,219", november.amount); assertEquals("so far", november.note)
        assertFalse(s.review!!.months[11].canOpen)
    }

    @Test fun `the arrows stop at this year and the first one with spending`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(YearInReviewAction.NextYear)
        assertEquals("2026", vm.state.value.switcher.title)
        vm.onAction(YearInReviewAction.PreviousYear)
        assertEquals("2025", vm.state.value.switcher.title)
        assertEquals("Spent in 2025", vm.state.value.review?.heading)
        vm.onAction(YearInReviewAction.PreviousYear) // nothing before March 2025
        assertEquals("2025", vm.state.value.switcher.title)
        vm.onAction(YearInReviewAction.NextYear)
        assertEquals("2026", vm.state.value.switcher.title)
    }

    @Test fun `a year that's loading or failed never shows another year's months, and the arrows still work`() = runVm {
        val years = SlowYears(backend.overview)
        val vm = vm(overview = years); collect(vm.state)
        assertTrue(vm.state.value.loading)
        assertNull(vm.state.value.switcher.previousYear) // how far back isn't known yet
        years.load(2026)
        vm.onAction(YearInReviewAction.PreviousYear)
        assertEquals(listOf(2026, 2025), years.asked)
        assertTrue(vm.state.value.loading); assertNull(vm.state.value.review)
        assertEquals(2026, vm.state.value.switcher.nextYear)
        assertNull(vm.state.value.switcher.previousYear)

        years.fail(2025)
        assertEquals(AppError.Offline.readMessage, vm.state.value.error)
        vm.onAction(YearInReviewAction.Retry)
        assertEquals(listOf(2026, 2025, 2025), years.asked)
        vm.onAction(YearInReviewAction.NextYear)
        assertNull(vm.state.value.error); assertNotNull(vm.state.value.review)

        years.fail(2026) // cached: keeps showing
        assertNull(vm.state.value.error); assertEquals(AppError.Offline.readMessage, vm.state.value.staleError)
        assertNotNull(vm.state.value.review)
    }

    @Test fun `follows edits, and keeps watching while another screen is on top`() = runVm {
        val years = SlowYears(backend.overview)
        val vm = vm(overview = years)
        // Nobody collects the screen's state, but the year stays watched (an unwatched one would be dropped on an edit).
        assertEquals(1, years.flows.getValue(2026).subscriptionCount.value)

        val live = vm(); collect(live.state)
        // A purchase paid from savings leaves November's total.
        val before = live.state.value.review?.total
        backend.goals.payFromGoal("txn-chipotle", FakeQualitySpendData.GOAL_COUCH)
        assertTrue(live.state.value.review?.total != before)
        assertTrue(vm.state.value.loading)
    }

    @Test fun `pull to refresh syncs and reports read errors`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.onAction(YearInReviewAction.Sync)
        assertFalse(vm.state.value.syncing)
        assertEquals(UiText.Plain(AppError.Offline.readMessage), vm.state.value.message?.text)
        vm.onAction(YearInReviewAction.MessageShown)
        assertNull(vm.state.value.message)
    }
}
