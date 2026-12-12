package com.qualityspend.app.feature.overview

import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.prefs.MemorySpendingGraphStore
import com.qualityspend.shared.prefs.SpendingGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Spent card's graph: its gear, the choice this device keeps, and months with nothing to draw. */
class OverviewGraphTest : VmTest() {
    @Test fun `the gear opens the sheet, a pick closes it and is remembered`() = runVm {
        val b = FakeBackend()
        val store = MemorySpendingGraphStore()
        val vm = OverviewViewModel(
            b.overview, b.transactions, b.connectionsRepo, b.categories, b.labelsRepo,
            PlaidLinkController(b.connectionsRepo, CoroutineScope(Dispatchers.Main)), b.clock, b.goals, b.retirement, b.session,
            FakeHideBalances(false), graphStore = store, upcoming = b.upcoming, ticker = b.dateTicker,
        ).also { collect(it.state) }
        assertNotNull(vm.state.value.spendingChart)
        assertEquals(SpendingGraph.Total, vm.state.value.spendingGraph)

        vm.onAction(OverviewAction.OpenGraphPicker)
        assertTrue(vm.state.value.graphPickerOpen)
        vm.onAction(OverviewAction.PickGraph(SpendingGraph.None))
        assertFalse(vm.state.value.graphPickerOpen)
        assertEquals(SpendingGraph.None, vm.state.value.spendingGraph)
        assertEquals(SpendingGraph.None, store.spendingGraph.value)
        // Still there with no graph, so the gear can bring it back.
        assertNotNull(vm.state.value.spendingChart)

        vm.onAction(OverviewAction.PickMonth(b.data.month.let { kotlinx.datetime.YearMonth(it.year, 10) }))
        assertNull(vm.state.value.spendingChart)
    }
}
