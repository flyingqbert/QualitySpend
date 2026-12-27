package com.qualityspend.shared

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.BalanceAlertDisplay
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.display.BalanceAlertSheetItem
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.spendable
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.BalanceAlertMath
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.ConnectionsRepositoryImpl
import com.qualityspend.shared.repo.TransactionStore
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/balance-alerts/plan.md §2.1, §3, §5, §9: the math, the levels, the sheet's words and the level saves. */
class BalanceAlertsTest {
    private fun card(current: Long?, available: Long? = null, limit: Long? = null, manual: Long? = null, percent: Int? = 90) = Account(
        "c", "BCU Visa Signature", "4417", "credit", "credit card",
        balance = current?.let(::Money), available = available?.let(::Money), creditLimit = limit?.let(::Money),
        manualCreditLimit = manual?.let(::Money), creditAlertPercent = percent,
    )

    private fun Account.inputs() = BalanceAlertMath.Inputs(
        type, subtype, balance?.cents, available?.cents, creditLimit?.cents, manualCreditLimit?.cents, creditAlertPercent, lowBalanceCents,
    )

    private fun checking(current: Long?, available: Long? = null, level: Long? = 50_000, subtype: String = "checking") = Account(
        "k", "BCU Checking", "0000", "depository", subtype, balance = current?.let(::Money), available = available?.let(::Money),
        lowBalanceCents = level,
    )

    // ---------- BalanceAlertMath (each a §2.1 edge-case vector)

    @Test fun `integer boundary, 89_99 percent is not 90 and 90_00 is`() {
        // $10,000.00 limit: $8,999.00 used is 89.99%, $9,000.00 is exactly 90%.
        assertFalse(BalanceAlertMath.credit(card(899_900, limit = 1_000_000).inputs())!!.past)
        assertTrue(BalanceAlertMath.credit(card(900_000, limit = 1_000_000).inputs())!!.past)
        // One cent under on an odd limit: 90% of $333.33 is $299.997, so $299.99 isn't past and $300.00 is.
        assertFalse(BalanceAlertMath.creditPast(29_999, 33_333, 90))
        assertTrue(BalanceAlertMath.creditPast(30_000, 33_333, 90))
    }

    @Test fun `re-arm is 5 points under the level`() {
        assertFalse(BalanceAlertMath.creditRearmed(850_000, 1_000_000, 90)) // exactly 85%: still in the episode
        assertTrue(BalanceAlertMath.creditRearmed(849_999, 1_000_000, 90))
        assertEquals(55_000, BalanceAlertMath.lowRearmCents(50_000))
        assertEquals(7_500, BalanceAlertMath.lowRearmCents(5_000)) // at least $25 above
        assertEquals(275_000, BalanceAlertMath.lowRearmCents(250_000))
        assertFalse(BalanceAlertMath.lowRearmed(54_999, 50_000))
        assertTrue(BalanceAlertMath.lowRearmed(55_000, 50_000))
    }

    @Test fun `overpaid card and available above the limit use nothing, so an episode re-arms`() {
        val overpaid = BalanceAlertMath.credit(card(-12_000, limit = 500_000).inputs())!!
        assertFalse(overpaid.past)
        assertTrue(overpaid.rearmed)
        assertEquals(0, BalanceAlertMath.creditUsedCents(-12_000, null, 500_000, null))
        val aboveLimit = BalanceAlertMath.credit(card(100, available = 520_000, limit = 500_000).inputs())!!
        assertFalse(aboveLimit.past)
        assertTrue(aboveLimit.rearmed)
        assertEquals(0, BalanceAlertMath.creditUsedCents(100, 520_000, 500_000, null))
    }

    @Test fun `manual limit wins, BCU's available 0 without a limit isn't reported, Plaid available beats current`() {
        // A typed-in $5,000 limit: what's left is from it, even when Plaid sends an available.
        assertEquals(50_000, BalanceAlertMath.creditLeftCents(450_000, 300_000, null, 500_000))
        assertTrue(BalanceAlertMath.credit(card(450_000, available = 0, manual = 500_000).inputs())!!.past)
        // BCU: available 0, no Plaid limit, no manual limit: nothing to measure.
        assertNull(BalanceAlertMath.creditLeftCents(450_000, 0, null, null))
        assertNull(BalanceAlertMath.credit(card(450_000, available = 0).inputs()))
        // Plaid's available (pending holds) counts over limit − current.
        assertEquals(40_000, BalanceAlertMath.creditLeftCents(400_000, 40_000, 500_000, null))
        assertTrue(BalanceAlertMath.credit(card(400_000, available = 40_000, limit = 500_000).inputs())!!.past) // 92% used
        assertFalse(BalanceAlertMath.credit(card(400_000, limit = 500_000).inputs())!!.past) // 80% from current
    }

    @Test fun `no balance, no limit, a zero limit or Off can't be measured`() {
        assertNull(BalanceAlertMath.credit(card(null, limit = 500_000).inputs()))
        assertNull(BalanceAlertMath.credit(card(400_000).inputs()))
        assertNull(BalanceAlertMath.credit(card(400_000, limit = 0).inputs()))
        assertNull(BalanceAlertMath.credit(card(400_000, limit = 500_000, percent = null).inputs()))
        assertNull(BalanceAlertMath.low(checking(null).inputs()))
        assertNull(BalanceAlertMath.low(checking(40_000, level = null).inputs()))
        // A loan without a limit is no credit line; a CD never gets the row.
        val loan = Account("l", "Car loan", "1", "loan", "auto", balance = Money(100), creditAlertPercent = 90)
        assertNull(BalanceAlertMath.credit(loan.inputs()))
        assertNull(BalanceAlertMath.low(checking(100, subtype = "cd").inputs()))
    }

    @Test fun `low balance is measured on the bank's spendable, available first`() {
        assertTrue(BalanceAlertMath.low(checking(60_000, available = 49_999).inputs())!!.past)
        assertFalse(BalanceAlertMath.low(checking(60_000, available = 50_000).inputs())!!.past) // at the level isn't below it
        assertTrue(BalanceAlertMath.low(checking(49_999).inputs())!!.past) // no available: the balance
        assertNull(BalanceAlertMath.spendableCents("credit", 100, 100))
    }

    @Test fun `the account row agrees with the alert math`() {
        val cases = listOf(
            card(41_238, available = 458_762, limit = 500_000), card(450_000, available = 0, manual = 500_000), card(450_000, available = 0),
            card(-12_000, limit = 500_000), card(100, available = 520_000, limit = 500_000), card(520_000, limit = 500_000),
            card(400_000, available = 40_000, limit = 500_000),
        )
        for (a in cases) {
            val left = BalanceAlertMath.creditLeftCents(a.balance?.cents, a.available?.cents, a.creditLimit?.cents, a.manualCreditLimit?.cents)
            val detail = a.balanceDisplay(visibility = AmountVisibility.Shown).detailText
            val expected = when {
                left == null -> null
                left < 0 -> "Over limit by ${Money(-left).format()}"
                else -> "${Money(left).format()} available of ${a.effectiveCreditLimit!!.format()}"
            }
            assertEquals(expected, detail, a.toString())
        }
        for (a in listOf(checking(60_000, available = 49_999), checking(49_999), checking(null))) {
            assertEquals(BalanceAlertMath.spendableCents(a.type, a.balance?.cents, a.available?.cents), a.spendable?.cents)
        }
    }

    // ---------- BalanceAlertLevels

    @Test fun `levels, defaults and who gets which alert`() {
        assertEquals(listOf(null, 50, 75, 80, 90, 95), BalanceAlertLevels.creditChoices)
        assertEquals(90, BalanceAlertLevels.CREDIT_DEFAULT)
        assertTrue(BalanceAlertLevels.creditChoices.filterNotNull().all(BalanceAlertLevels::creditAllowed))
        assertEquals((50..95 step 5).toList(), (0..100).filter(BalanceAlertLevels::creditAllowed))
        assertEquals(listOf(null, 5_000L, 10_000L, 25_000L, 50_000L, 100_000L, 250_000L), BalanceAlertLevels.lowChoices)
        assertFalse(BalanceAlertLevels.lowAllowed(0))
        assertTrue(BalanceAlertLevels.lowAllowed(1))
        assertTrue(BalanceAlertLevels.lowAllowed(100_000_000))
        assertFalse(BalanceAlertLevels.lowAllowed(100_000_001))
        assertEquals(90, BalanceAlertLevels.defaultCreditPercent("credit"))
        assertNull(BalanceAlertLevels.defaultCreditPercent("loan"))
        assertTrue(BalanceAlertLevels.canHaveCreditAlert("loan", 1))
        assertFalse(BalanceAlertLevels.canHaveCreditAlert("loan", null))
        assertFalse(BalanceAlertLevels.canHaveCreditAlert("depository", 1))
        for (s in listOf("checking", "savings", "money market", "cash management", "Checking")) assertTrue(BalanceAlertLevels.canHaveLowBalanceAlert("depository", s), s)
        for (s in listOf("cd", "hsa", null)) assertFalse(BalanceAlertLevels.canHaveLowBalanceAlert("depository", s), "$s")
        assertFalse(BalanceAlertLevels.canHaveLowBalanceAlert("investment", "529"))
        assertTrue(NotificationSettingsRules.CREDIT_LIMIT_DEFAULT && NotificationSettingsRules.LOW_BALANCE_DEFAULT)
        val d = NotificationSettingsRules.defaults(isOwner = false, mutesMonth = "2026-12")
        assertEquals(true to true, d.creditLimitEnabled to d.lowBalanceEnabled)
    }

    // ---------- BalanceAlertDisplay

    @Test fun `card sheet row, and the no-limit helper`() {
        val row = assertIs<BalanceAlertSheetItem.Row>(BalanceAlertDisplay.sheetItem(card(41_238, limit = 500_000)))
        assertEquals(BalanceAlertKind.NearLimit, row.kind)
        assertEquals("Near-limit alert", row.title)
        assertEquals("When this card passes 90% of its limit.", row.subtitle)
        assertEquals("90%", row.trailing)
        assertEquals("Near-limit alert, 90%, When this card passes 90% of its limit.", row.accessibilityLabel)
        assertEquals("Change", row.actionLabel)
        val off = assertIs<BalanceAlertSheetItem.Row>(BalanceAlertDisplay.sheetItem(card(1, limit = 500_000, percent = null)))
        assertEquals("Off" to "Get an alert before this card reaches its limit.", off.trailing to off.subtitle)
        assertEquals(
            BalanceAlertSheetItem.Helper(BalanceAlertKind.NearLimit, "Add a credit limit to get a near-limit alert."),
            BalanceAlertDisplay.sheetItem(card(450_000, available = 0)),
        )
        // A typed-in limit brings the row in.
        assertIs<BalanceAlertSheetItem.Row>(BalanceAlertDisplay.sheetItem(card(450_000, available = 0, manual = 500_000)))
    }

    @Test fun `checking sheet row Off and Below 500 dollars, and nothing for a CD or a 529`() {
        val off = assertIs<BalanceAlertSheetItem.Row>(BalanceAlertDisplay.sheetItem(checking(1, level = null)))
        assertEquals(listOf("Low balance alert", "Get an alert when this account runs low.", "Off"), listOf(off.title, off.subtitle, off.trailing))
        val on = assertIs<BalanceAlertSheetItem.Row>(BalanceAlertDisplay.sheetItem(checking(1)))
        assertEquals("When a sync brings it below $500." to "Below $500", on.subtitle to on.trailing)
        assertEquals("Low balance alert, Below $500, When a sync brings it below $500.", on.accessibilityLabel)
        assertNull(BalanceAlertDisplay.sheetItem(checking(1, subtype = "cd")))
        assertNull(BalanceAlertDisplay.sheetItem(Account("p", "Kids 529", "5521", "investment", "529")))
        assertNull(BalanceAlertDisplay.sheetItem(Account("l", "Car loan", "1", "loan", "auto")))
    }

    @Test fun `the near-limit list, with an off-for-you note only once settings are loaded and the switch is off`() {
        val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-12")
        val list = BalanceAlertDisplay.nearLimitList(card(1, limit = 500_000), owner)
        assertEquals("Near-limit alert", list.title)
        assertEquals("BCU Visa Signature ••4417", list.subtitle)
        assertEquals("Back to BCU Visa Signature ending in 4417 settings", list.backLabel)
        assertEquals(listOf("Off", "50% of the limit", "75% of the limit", "80% of the limit", "90% of the limit", "95% of the limit"), list.options.map { it.name })
        assertEquals(listOf(null, 50, 75, 80, 90, 95), list.options.map { it.id })
        assertEquals(4, list.selectedIndex)
        assertEquals(listOf(90), list.options.filter { it.selected }.map { it.id })
        assertEquals(
            listOf("Everyone in the family with Near credit limit on gets it.", "Count in Overview doesn't change this; hidden accounts get no alerts."),
            list.help,
        )
        assertNull(list.offNote)
        assertNull(BalanceAlertDisplay.nearLimitList(card(1, limit = 500_000), null).offNote) // not loaded: nothing waits
        val note = BalanceAlertDisplay.nearLimitList(card(1, limit = 500_000), owner.copy(creditLimitEnabled = false)).offNote!!
        assertEquals("Near credit limit alerts are off for you." to "Turn on", note.text to note.actionLabel)
        assertEquals(NotificationSwitch.CreditLimit, note.switch)
        // A level saved elsewhere that isn't a choice: an extra checked row, in order.
        val odd = BalanceAlertDisplay.nearLimitList(card(1, limit = 500_000, percent = 85), owner)
        assertEquals(listOf(null, 50, 75, 80, 85, 90, 95), odd.options.map { it.id })
        assertEquals(4, odd.selectedIndex)
        assertEquals(0, BalanceAlertDisplay.nearLimitList(card(1, limit = 500_000, percent = null), owner).selectedIndex)
    }

    @Test fun `the low balance list, with a level saved elsewhere`() {
        val member = NotificationSettingsRules.defaults(isOwner = false, mutesMonth = "2026-12")
        val list = BalanceAlertDisplay.lowBalanceList(checking(1, level = null), member)
        assertEquals(listOf("Off", "Below $50", "Below $100", "Below $250", "Below $500", "Below $1,000", "Below $2,500"), list.options.map { it.name })
        assertEquals(0, list.selectedIndex)
        assertEquals("Everyone in the family with Low balance on gets it.", list.help.first())
        val odd = BalanceAlertDisplay.lowBalanceList(checking(1, level = 30_000), member.copy(lowBalanceEnabled = false))
        assertEquals("Below $300", odd.options[4].name)
        assertTrue(odd.options[4].selected)
        assertEquals(4, odd.selectedIndex)
        assertEquals("Low balance alerts are off for you.", odd.offNote!!.text)
        assertEquals("Below $300.50", BalanceAlertDisplay.lowText(30_050))
        assertEquals("Couldn't save the alert", BalanceAlertDisplay.SAVE_FAILED)
        assertEquals("Couldn't turn on alerts", BalanceAlertDisplay.TURN_ON_FAILED)
        assertEquals("That account isn't in QualitySpend anymore.", BalanceAlertDisplay.ACCOUNT_GONE)
        assertEquals("Couldn't save the alert. You're offline.", BalanceAlertDisplay.saveFailed("You're offline."))
        assertEquals("Couldn't turn on alerts. You're offline.", BalanceAlertDisplay.turnOnFailed("You're offline."))
    }

    @Test fun `list rules - the owner's row kind guards opening, building and picking`() {
        val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-12")
        val visa = card(1, limit = 500_000)
        val noLimit = card(1, limit = null)
        val low = checking(1, level = 50_000)
        assertEquals(BalanceAlertKind.NearLimit, BalanceAlertDisplay.listKind(visa, editable = true))
        assertEquals(BalanceAlertKind.LowBalance, BalanceAlertDisplay.listKind(low, editable = true))
        assertNull(BalanceAlertDisplay.listKind(noLimit, editable = true)) // the helper line has no list
        assertNull(BalanceAlertDisplay.listKind(visa, editable = false)) // a member's read-only sheet
        assertNull(BalanceAlertDisplay.listKind(null, editable = true))
        assertTrue(BalanceAlertDisplay.canPick(visa, BalanceAlertKind.NearLimit, editable = true))
        assertFalse(BalanceAlertDisplay.canPick(visa, BalanceAlertKind.LowBalance, editable = true))
        assertFalse(BalanceAlertDisplay.canPick(visa, BalanceAlertKind.NearLimit, editable = false))
        assertEquals(BalanceAlertDisplay.nearLimitList(visa, owner), BalanceAlertDisplay.nearLimitListFor(visa, owner, editable = true))
        assertNull(BalanceAlertDisplay.lowBalanceListFor(visa, owner, editable = true))
        assertNull(BalanceAlertDisplay.nearLimitListFor(visa, owner, editable = false))
        assertNull(BalanceAlertDisplay.nearLimitListFor(noLimit, owner, editable = true))
        assertEquals(BalanceAlertDisplay.lowBalanceList(low, owner), BalanceAlertDisplay.lowBalanceListFor(low, owner, editable = true))
        assertNull(BalanceAlertDisplay.nearLimitListFor(low, owner, editable = true))
        assertNull(BalanceAlertDisplay.lowBalanceListFor(null, owner, editable = true))
        // The level already saved is no change; Off is null.
        assertTrue(BalanceAlertDisplay.isNoChange(visa, BalanceAlertKind.NearLimit, 90))
        assertFalse(BalanceAlertDisplay.isNoChange(visa, BalanceAlertKind.NearLimit, 80))
        assertFalse(BalanceAlertDisplay.isNoChange(visa, BalanceAlertKind.NearLimit, null))
        assertTrue(BalanceAlertDisplay.isNoChange(card(1, limit = 500_000, percent = null), BalanceAlertKind.NearLimit, null))
        assertTrue(BalanceAlertDisplay.isNoChange(low, BalanceAlertKind.LowBalance, 50_000))
        assertFalse(BalanceAlertDisplay.isNoChange(low, BalanceAlertKind.LowBalance, null))
        assertTrue(BalanceAlertDisplay.isNoChange(checking(1, level = null), BalanceAlertKind.LowBalance, null))
    }

    @Test fun `the account settings sheet carries the alert row for the owner, never for a member`() {
        val data = com.qualityspend.shared.fake.FakeQualitySpendData()
        val month = data.month
        fun model(id: String, editable: Boolean = true) = com.qualityspend.shared.display.accountSettingsModel(
            com.qualityspend.shared.display.AccountSettingsForm(id, ""), data.connections + data.plans529, hideBalances = false, today = month, editable = editable,
        )
        assertEquals("90%", assertIs<BalanceAlertSheetItem.Row>(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_BCU)!!.balanceAlert).trailing)
        assertEquals("Off", assertIs<BalanceAlertSheetItem.Row>(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_SAMPLE)!!.balanceAlert).trailing)
        assertNull(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_KIDS_529)!!.balanceAlert)
        assertNull(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_KIDS_529, editable = false)!!.balanceAlert)
    }

    // ---------- ConnectionsRepository: optimistic, rolled back on failure

    private class Env {
        val server = FakeServer()
        val connections = ConnectionsRepositoryImpl(testApi(server), TransactionStore(), CacheCoordinator(), CoroutineScope(SupervisorJob()))
        var fail = false
        val bodies = ArrayList<AccountUpdate>()
        fun account() = connections.connections.value.value!!.single().accounts.single()
    }

    private fun test(block: suspend kotlinx.coroutines.test.TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val env = Env()
        val start = AccountDto("acc-1", "BCU Visa Signature", "4417", "credit", "credit card", balanceCents = 1, creditLimitCents = 500_000, creditAlertPercent = 90)
        env.server.on("GET /v1/connections") { ok(json(listOf(ConnectionDto("item-1", "BCU", "connected", null, false, listOf(start))))) }
        env.server.on("PATCH /v1/accounts/acc-1") { req ->
            val body = QualitySpendJson.decodeFromString(AccountUpdate.serializer(), env.server.bodyOf(req))
            env.bodies += body
            if (env.fail) {
                error(HttpStatusCode.BadRequest, "invalid", BalanceAlertLevels.Errors.PERCENT)
            } else {
                ok(
                    json(
                        start.copy(
                            creditAlertPercent = if (body.clearCreditAlert) null else body.creditAlertPercent ?: start.creditAlertPercent,
                            lowBalanceCents = if (body.clearLowBalance) null else body.lowBalanceCents,
                        ),
                    ),
                )
            }
        }
        env.connections.refresh()
        block(env)
    }

    @Test fun `a level saves with one field and Off sends its clear`() = test { env ->
        assertEquals(ApiResult.Ok(Unit), env.connections.setCreditAlert("acc-1", 80))
        assertEquals(80, env.account().creditAlertPercent)
        assertEquals(AccountUpdate(creditAlertPercent = 80), env.bodies.last())
        assertEquals(ApiResult.Ok(Unit), env.connections.setCreditAlert("acc-1", null))
        assertNull(env.account().creditAlertPercent)
        assertEquals(AccountUpdate(clearCreditAlert = true), env.bodies.last())
        // The same value again sends nothing.
        env.connections.setCreditAlert("acc-1", null)
        assertEquals(2, env.bodies.size)
        env.connections.setLowBalanceAlert("acc-1", 50_000)
        assertEquals(AccountUpdate(lowBalanceCents = 50_000), env.bodies.last())
        env.connections.setLowBalanceAlert("acc-1", null)
        assertEquals(AccountUpdate(clearLowBalance = true), env.bodies.last())
    }

    @Test fun `a failed save rolls back to the confirmed level and returns the server's message`() = test { env ->
        env.fail = true
        val r = env.connections.setCreditAlert("acc-1", 75)
        assertIs<ApiResult.Err>(r)
        assertEquals(BalanceAlertLevels.Errors.PERCENT, r.error.message)
        assertEquals(90, env.account().creditAlertPercent)
        assertIs<ApiResult.Err>(env.connections.setCreditAlert("nope", 75))
    }
}
