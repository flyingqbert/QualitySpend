package com.qualityspend.app.feature.overview

import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.fake.FakeBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/** Hide balances on Overview: the Retirement card is one peek group; everything else on Overview is never masked. */
class OverviewHideBalancesTest : VmTest() {
    private val backend = FakeBackend()
    private val prefs = FakeHideBalances(true)

    private fun TestScope.started() = OverviewViewModel(
        backend.overview, backend.transactions, backend.connectionsRepo, backend.categories, backend.labelsRepo,
        PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main)), backend.clock, backend.goals,
        backend.retirement, backend.session, prefs, upcoming = backend.upcoming, ticker = backend.dateTicker,
    ).also { collect(it.state) }

    private val OverviewViewModel.card get() = assertIs<RetirementCardModel.Summary>(state.value.retirement).overview

    @Test fun `pref not read yet - the card is masked and its Eye does nothing`() = runVm {
        prefs.value.value = null
        val vm = started()
        assertTrue(vm.card.hidden)
        assertMasked(vm.card.value)
        vm.onAction(OverviewAction.TogglePeek(OverviewPeek.Retirement, 5_000))
        assertTrue(vm.card.hidden)
    }

    @Test fun `peek shows the real card, then times out, and spending stays real`() = runVm {
        val vm = started()
        assertMasked(vm.card.value)
        assertTrue(AMOUNT.containsMatchIn(vm.state.value.summary!!.totalSpent), "spending is never masked")

        vm.onAction(OverviewAction.TogglePeek(OverviewPeek.Retirement, 5_000))
        assertFalse(vm.card.hidden)
        assertEquals("\$1,424,373.39", vm.card.value.balance)
        advanceTimeBy(5_001)
        assertTrue(vm.card.hidden)
        assertMasked(vm.card.value)
    }

    @Test fun `ON_STOP and a switch flip mask the card`() = runVm {
        val vm = started()
        vm.onAction(OverviewAction.TogglePeek(OverviewPeek.Retirement, 5_000))
        vm.onAction(OverviewAction.MaskAll)
        assertTrue(vm.card.hidden)

        vm.onAction(OverviewAction.TogglePeek(OverviewPeek.Retirement, 5_000))
        prefs.value.value = false
        assertFalse(vm.card.hidden || vm.card.peekable)
        prefs.value.value = true
        assertTrue(vm.card.hidden)
        assertMasked(vm.card.value)
    }

    private fun assertMasked(o: com.qualityspend.shared.display.RetirementOverview) {
        for (text in listOf(o.title, o.balance, o.monthly, o.rest, o.line)) {
            if (AMOUNT.containsMatchIn(text)) fail("real amount: \"$text\"")
        }
        // TalkBack: one sentence, "hidden" for each amount, no bullets.
        assertFalse("•" in o.description || AMOUNT.containsMatchIn(o.description), o.description)
        assertTrue(HiddenAmounts.SPOKEN in o.description, o.description)
        assertEquals(HiddenAmounts.TEXT, o.balance)
    }

    private companion object {
        val AMOUNT = Regex("\\$\\d")
    }
}
