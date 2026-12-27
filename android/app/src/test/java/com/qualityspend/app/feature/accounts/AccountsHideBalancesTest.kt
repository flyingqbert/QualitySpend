package com.qualityspend.app.feature.accounts
import com.qualityspend.shared.display.accountSettingsModel

import com.qualityspend.shared.display.AccountsPeek

import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.AccountBalanceDisplay
import com.qualityspend.shared.display.SetAsideBreakdown
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Hide balances on Accounts: masked mapping, one peek at a time, timeouts, ON_STOP and switch flips. */
class AccountsHideBalancesTest : VmTest() {
    private val backend = FakeBackend()
    private val prefs = FakeHideBalances(true)
    private val groups = com.qualityspend.app.core.settings.MemoryAccountGroupsStore()
    private val visa = FakeQualitySpendData.ACCOUNT_BCU
    private val checking = FakeQualitySpendData.ACCOUNT_SAMPLE

    private fun vm() = AccountsViewModel(
        connections = backend.connectionsRepo, session = backend.session, rules = backend.rulesRepo, categories = backend.categories,
        signOut = {}, deleteAccount = { com.qualityspend.shared.core.ApiResult.Ok(Unit) },
        plaid = PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main)),
        clock = backend.clock, goals = backend.goals, family = backend.family, prefs = prefs, groupsStore = groups, retirement = backend.retirement, notificationSettings = backend.notificationSettings,
    )

    private fun TestScope.started() = vm().also { collect(it.state) }

    private val AccountsViewModel.rows get() = state.value.activeAccounts.associateBy { it.value.id }

    @Test fun `pref not read yet - every row is masked and the switch waits`() = runVm {
        prefs.value.value = null
        val vm = started()
        val s = vm.state.value
        assertNull(s.hideBalances)
        assertTrue(s.activeAccounts.isNotEmpty() && s.activeAccounts.all { it.hidden })
        assertNoAmounts(s)
        // A tap before the pref is read can't reveal anything.
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(visa), 5_000))
        assertTrue(vm.rows.getValue(visa).hidden)
    }

    @Test fun `pref on - masked rows, a peek shows only that row, then times out`() = runVm {
        val vm = started()
        assertTrue(vm.state.value.activeAccounts.all { it.hidden && it.peekable })
        assertNoAmounts(vm.state.value)

        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(visa), 5_000))
        val peeked = vm.rows.getValue(visa)
        assertFalse(peeked.hidden)
        assertEquals("$412.38", peeked.value.balanceText)
        assertTrue(vm.rows.getValue(checking).hidden)
        assertNoAmounts(vm.state.value.copy(activeAccounts = vm.state.value.activeAccounts.filter { it.value.id != visa }))

        // One at a time: peeking checking masks the card.
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(checking), 5_000))
        assertTrue(vm.rows.getValue(visa).hidden)
        assertFalse(vm.rows.getValue(checking).hidden)

        advanceTimeBy(5_001)
        assertTrue(vm.state.value.activeAccounts.all { it.hidden })
    }

    @Test fun `MaskAll (ON_STOP) masks at once and the old timer can't end a later peek early`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(visa), 5_000))
        vm.onAction(AccountsAction.MaskAll)
        assertTrue(vm.rows.getValue(visa).hidden)
        advanceTimeBy(4_000)
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(visa), 5_000))
        advanceTimeBy(2_000) // past the first peek's end
        assertFalse(vm.rows.getValue(visa).hidden)
    }

    @Test fun `flipping the switch during a peek - off shows everything, on again masks everything`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(visa), 5_000))
        vm.onAction(AccountsAction.SetHideBalances(false))
        assertEquals(false, prefs.value.value)
        val s = vm.state.value
        assertEquals(false, s.hideBalances)
        assertTrue(s.activeAccounts.none { it.hidden || it.peekable })
        vm.onAction(AccountsAction.SetHideBalances(true))
        assertTrue(vm.state.value.activeAccounts.all { it.hidden })
    }

    @Test fun `settings sheet breakdown is its own group, the credit limit editor stays real`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        val b = vm.state.value.accountSettings!!.breakdown!!
        assertTrue(b.hidden)
        assertNoAmounts(b.value)
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Breakdown(checking), 5_000))
        assertEquals("$2,434.07", vm.state.value.accountSettings!!.breakdown!!.value.freeText)
        assertTrue(vm.rows.getValue(checking).hidden) // the row is another group
        assertNoAmounts(vm.state.value.copy(accountSettings = null))

        // Closing the sheet hides the breakdown again; reopening starts masked.
        vm.onAction(AccountsAction.CloseAccountSettings)
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        assertTrue(vm.state.value.accountSettings!!.breakdown!!.hidden)
    }

    @Test fun `closing the settings sheet leaves a peeked row alone`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.TogglePeek(AccountsPeek.Row(visa), 5_000))
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertFalse(vm.rows.getValue(visa).hidden)
    }

    /** TalkBack: every spoken string in a hidden state says "hidden", never "•" (bar the account's own ••4417) or "$1". */
    @Test fun `hidden states speak no bullets and no amounts`() {
        val data = FakeQualitySpendData(includeBcuChecking = true)
        val extra = listOf(
            data.bcuVisa.copy(id = "over", name = "Travel Visa", mask = "7710", balance = Money(201_200), available = Money(-1_200), creditLimit = Money(200_000)),
        )
        val connections = data.connections.map { if (it.id == data.bcu.id) it.copy(accounts = it.accounts + extra) else it }
        val goals = listOf(data.couch.copy(saved = Money(900_000))) // free to spend below $0
        for (hide in listOf(null, true)) {
            val s = accountsUiState(
                Loadable(connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
                goals = goals, hideBalances = hide,
            )
            assertNoAmounts(s)
            s.activeAccounts.forEach { assertSpoken(it.value.accessibilityLabel) }
            val sheet = accountSettingsModel(AccountSettingsForm(checking, ""), connections, goals, hide, today = data.month)!!
            assertSpoken(sheet.breakdown!!.value.accessibilityText)
            assertNoAmounts(sheet.breakdown!!.value)
        }
    }

    private fun assertSpoken(text: String) {
        if ("•" in text.replace(ACCOUNT_MASK, "")) fail("speaks a bullet: \"$text\"")
        if (AMOUNT.containsMatchIn(text)) fail("speaks an amount: \"$text\"")
        assertTrue("hidden" in text, text)
    }

    private fun assertNoAmounts(s: AccountsUiState) = s.activeAccounts.forEach { assertNoAmounts(it.value) }

    private fun assertNoAmounts(a: AccountBalanceDisplay) =
        listOf(a.balanceText, a.detailText, a.setAsideText, a.accessibilityLabel).forEach(::assertNoAmount)

    private fun assertNoAmounts(b: SetAsideBreakdown) =
        (b.lines.flatMap { listOf(it.label, it.amountText) } + listOf(b.freeText, b.overText, b.accessibilityText)).forEach(::assertNoAmount)

    private fun assertNoAmount(text: String?) {
        if (text != null && AMOUNT.containsMatchIn(text)) fail("real amount in a masked model: \"$text\"")
        if (text != null && "•" in text.replace(ACCOUNT_MASK, "").replace("$••••", "")) fail("stray bullet: \"$text\"")
    }

    private companion object {
        val AMOUNT = Regex("\\$\\d")
        val ACCOUNT_MASK = Regex("••\\d{4}")
    }
}
