package com.qualityspend.app.feature.overview

import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm() = OverviewViewModel(backend.overview, backend.transactions, backend.connectionsRepo, backend.categories, backend.labelsRepo, com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)), backend.clock, backend.goals, backend.retirement, backend.session, com.qualityspend.app.feature.common.FakeHideBalances(false))

    @Test fun `maps the November sample like m-home`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals("Nov 2026", s.monthLabel)
        val sum = assertNotNull(s.summary)
        assertEquals("\$2,219.36", sum.totalSpent)
        assertEquals("total, incl. \$34.99 uncategorized", sum.totalCaption)
        assertEquals("\$2,184.37", sum.budgetSpent)
        assertEquals("of \$2,800 · 78%", sum.budgetOf)
        assertEquals("\$615.63 left", sum.left)
        assertEquals("2 days left", sum.daysLeft)
        assertEquals(6, s.reviewCount)
        assertEquals(1, s.uncategorizedCount)
        assertEquals(listOf("Chipotle", "Amazon", "Caribou Coffee"), s.reviewRows.map { it.merchant })
        assertEquals("Dining out", s.reviewRows[0].suggestedName)
        assertNull(s.reviewRows[1].suggestedName) // Amazon: nothing to confirm, open to choose
        assertEquals(listOf("Groceries", "Dining out", "Shopping", "Kids & school"), s.topCategories.map { it.categoryName })
        assertTrue(s.topCategories[1].over)
        assertEquals("Over by \$39.40", s.topCategories[1].status)
        assertEquals("BCU Visa Signature ••4417", s.connections[0].title)
        assertEquals("synced 2 min ago", s.connections[0].detail)
        assertEquals(ConnectionState.NeedsReauth, s.connections[1].state)
    }

    @Test fun `one-tap confirm removes the row at once and offers undo`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(OverviewAction.Confirm("txn-chipotle"))
        val s = vm.state.value
        assertEquals(5, s.reviewCount)
        assertEquals("Amazon", s.reviewRows.first().merchant)
        val msg = assertNotNull(s.message)
        assertEquals(UiText.res(R.string.overview_confirmed, "Chipotle", "Dining out"), msg.text)
        vm.onAction(OverviewAction.MessageShown)
        vm.onAction(OverviewAction.Undo(assertNotNull(msg.undo)))
        assertEquals(6, vm.state.value.reviewCount)
        assertEquals("Chipotle", vm.state.value.reviewRows.first().merchant)
        assertEquals("Dining out", vm.state.value.reviewRows.first().suggestedName) // the suggestion is back, not a manual pick
    }

    @Test fun `confirm failure rolls back and says changes were not saved`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.onAction(OverviewAction.Confirm("txn-chipotle"))
        assertEquals(6, vm.state.value.reviewCount)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.state.value.message?.text)
    }

    @Test fun `pull to refresh syncs and reports read errors`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.onAction(OverviewAction.Sync)
        assertEquals(false, vm.state.value.syncing)
        assertEquals(UiText.Plain(AppError.Offline.readMessage), vm.state.value.message?.text)
    }

    @Test fun `recent transactions sheet shows the last 2 days, current month only`() = runVm {
        val vm = vm(); collect(vm.state); collect(vm.recent)
        assertTrue(vm.state.value.isCurrentMonth)
        assertNull(vm.recent.value)
        vm.onAction(OverviewAction.OpenRecent)
        val sheet = assertNotNull(vm.recent.value)
        assertTrue(sheet.days.isNotEmpty())
        assertTrue(sheet.days.first().header.startsWith("Today"))
        assertTrue(sheet.days.size <= 3)
        vm.onAction(OverviewAction.CloseRecent)
        assertNull(vm.recent.value)

        vm.onAction(OverviewAction.PickMonth(vm.state.value.monthOptions[1].first))
        kotlin.test.assertFalse(vm.state.value.isCurrentMonth)
    }

    @Test fun `month picker switches months`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(OverviewAction.OpenMonthPicker)
        assertTrue(vm.state.value.monthPickerOpen)
        assertEquals("November 2026", vm.state.value.monthOptions.first().second)
        vm.onAction(OverviewAction.PickMonth(vm.state.value.monthOptions[1].first))
        assertEquals("Oct 2026", vm.state.value.monthLabel)
        assertTrue(!vm.state.value.monthPickerOpen)
    }

    @Test fun `no connections shows the link-your-bank state`() = runVm {
        val data = FakeQualitySpendData(includeReauthExample = false)
        val b = FakeBackend(data)
        b.connectionsRepo.remove(FakeQualitySpendData.ITEM_BCU)
        val vm = OverviewViewModel(b.overview, b.transactions, b.connectionsRepo, b.categories, b.labelsRepo, com.qualityspend.app.core.plaid.PlaidLinkController(b.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)), b.clock, b.goals, b.retirement, b.session, com.qualityspend.app.feature.common.FakeHideBalances(false)); collect(vm.state)
        b.overview.refresh(data.month)
        assertTrue(vm.state.value.noConnections)
    }

    @Test fun `Saving card lists goals that hold money and follows goal edits`() = runVm {
        val vm = vm(); collect(vm.state)
        val rows = vm.state.value.goals
        assertEquals(listOf("Couch", "Summer trip"), rows.map { it.model.categoryName })
        assertEquals("Goal reached", rows[1].model.status)
        backend.goals.addMoney(com.qualityspend.shared.fake.FakeQualitySpendData.GOAL_COUCH, com.qualityspend.shared.model.Money(10_000))
        assertEquals("\$1,800", vm.state.value.goals.first().model.spent)
        backend.goals.setStatus(com.qualityspend.shared.fake.FakeQualitySpendData.GOAL_TRIP, com.qualityspend.shared.model.GoalStatus.Completed)
        assertEquals(listOf("Couch"), vm.state.value.goals.map { it.model.categoryName })
        vm.onAction(OverviewAction.PickMonth(kotlinx.datetime.YearMonth(2026, 10)))
        assertEquals(emptyList(), vm.state.value.goals)
    }

    @Test fun `Retirement card shows the household and follows edits`() = runVm {
        val vm = vm(); collect(vm.state)
        val card = assertIs<RetirementCardModel.Summary>(vm.state.value.retirement).overview.value
        assertEquals("Retirement savings today", card.title)
        assertEquals("\$1,424,373.39", card.balance)
        assertTrue(card.line.endsWith("/mo after tax starting in 2041"), card.line)
        backend.retirement.setBalance(FakeQualitySpendData.PERSON_KELLY, com.qualityspend.shared.model.Money(50_000_000))
        assertEquals("\$1,507,700.58", assertIs<RetirementCardModel.Summary>(vm.state.value.retirement).overview.value.balance)
        // Not tied to the month on screen: still there on October.
        vm.onAction(OverviewAction.PickMonth(kotlinx.datetime.YearMonth(2026, 10)))
        assertIs<RetirementCardModel.Summary>(vm.state.value.retirement)
    }

    @Test fun `Retirement card before setup`() = runVm {
        backend.setRetirement(com.qualityspend.shared.model.Retirement())
        val vm = vm(); collect(vm.state)
        assertEquals(RetirementCardModel.SetUp, vm.state.value.retirement)
    }
    @Test fun `a family member's Link bank doesn't start Plaid`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = vm(); collect(vm.state)
        assertFalse(vm.state.value.canManageBanks)
        vm.onAction(OverviewAction.LinkBank)
        assertNull(vm.state.value.linkPreparing)
        assertNull(vm.state.value.pendingPlaidLink)
    }

    @Test fun `Link bank waits until the role is known`() = runVm {
        // Session whose me hasn't loaded (and stays unloaded): no capabilities yet, so no Plaid.
        val unknownMe = object : com.qualityspend.shared.repo.SessionRepository by backend.session {
            override val me = kotlinx.coroutines.flow.MutableStateFlow(com.qualityspend.shared.core.Loadable<com.qualityspend.shared.model.Me>())
        }
        val vm = OverviewViewModel(backend.overview, backend.transactions, backend.connectionsRepo, backend.categories, backend.labelsRepo, com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)), backend.clock, backend.goals, backend.retirement, unknownMe, com.qualityspend.app.feature.common.FakeHideBalances(false))
        collect(vm.state)
        assertFalse(vm.state.value.canManageBanks)
        vm.onAction(OverviewAction.LinkBank)
        assertNull(vm.state.value.linkPreparing)
        assertNull(vm.state.value.pendingPlaidLink)
    }
}
