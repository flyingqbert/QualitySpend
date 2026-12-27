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
import com.qualityspend.shared.model.BalanceAlertInput
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.BalanceAlertMath
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.ConnectionsRepositoryImpl
import com.qualityspend.shared.repo.TransactionStore
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/balance-alerts/custom-amounts.md §2, §3, §6, §9: the math, the amounts, the sheet's words and the save queue. */
class BalanceAlertsTest {
    private fun card(current: Long?, available: Long? = null, limit: Long? = null, manual: Long? = null, left: Long? = 50_000) = Account(
        "c", "BCU Visa Signature", "4417", "credit", "credit card",
        balance = current?.let(::Money), available = available?.let(::Money), creditLimit = limit?.let(::Money),
        manualCreditLimit = manual?.let(::Money), creditAlertLeftCents = left,
    )

    private fun Account.inputs() = BalanceAlertMath.Inputs(
        type, subtype, balance?.cents, available?.cents, creditLimit?.cents, manualCreditLimit?.cents, creditAlertLeftCents, lowBalanceCents,
    )

    private fun checking(current: Long?, available: Long? = null, level: Long? = 50_000, subtype: String = "checking") = Account(
        "k", "BCU Checking", "0000", "depository", subtype, balance = current?.let(::Money), available = available?.let(::Money),
        lowBalanceCents = level,
    )

    // ---------- BalanceAlertMath (§2.1)

    @Test fun `past at exactly the amount left, not a cent above it`() {
        // $5,000 limit, $500 alert: $4,500.00 owed leaves exactly $500.00, $4,499.99 leaves $500.01.
        assertTrue(BalanceAlertMath.credit(card(450_000, limit = 500_000).inputs())!!.past)
        assertFalse(BalanceAlertMath.credit(card(449_999, limit = 500_000).inputs())!!.past)
        assertTrue(BalanceAlertMath.creditPast(50_000, 50_000))
        assertFalse(BalanceAlertMath.creditPast(50_001, 50_000))
        assertTrue(BalanceAlertMath.creditAtLimit(0))
        assertTrue(BalanceAlertMath.creditAtLimit(-1))
        assertFalse(BalanceAlertMath.creditAtLimit(1))
    }

    @Test fun `re-arm is a tenth past the amount, at least 25 dollars, capped at the limit`() {
        assertEquals(55_000, BalanceAlertMath.creditRearmCents(50_000, 500_000))
        assertEquals(12_500, BalanceAlertMath.creditRearmCents(10_000, 500_000))
        assertEquals(1_000, BalanceAlertMath.creditRearmCents(900, 1_000)) // $9 on a $10 line: paid off
        assertFalse(BalanceAlertMath.creditRearmed(54_999, 50_000, 500_000))
        assertTrue(BalanceAlertMath.creditRearmed(55_000, 50_000, 500_000))
        assertEquals(55_000, BalanceAlertMath.lowRearmCents(50_000))
        assertEquals(7_500, BalanceAlertMath.lowRearmCents(5_000))
        assertEquals(275_000, BalanceAlertMath.lowRearmCents(250_000))
        assertFalse(BalanceAlertMath.lowRearmed(54_999, 50_000))
        assertTrue(BalanceAlertMath.lowRearmed(55_000, 50_000))
    }

    @Test fun `overpaid card and available above the limit are not past and re-armed`() {
        val overpaid = BalanceAlertMath.credit(card(-12_000, limit = 500_000).inputs())!!
        assertFalse(overpaid.past)
        assertTrue(overpaid.rearmed)
        assertEquals(0, BalanceAlertMath.creditUsedCents(-12_000, null, 500_000, null))
        val aboveLimit = BalanceAlertMath.credit(card(100, available = 520_000, limit = 500_000).inputs())!!
        assertFalse(aboveLimit.past)
        assertTrue(aboveLimit.rearmed)
    }

    @Test fun `manual limit wins, BCU's available 0 without a limit isn't reported, Plaid available beats current`() {
        assertEquals(50_000, BalanceAlertMath.creditLeftCents(450_000, 300_000, null, 500_000))
        assertTrue(BalanceAlertMath.credit(card(450_000, available = 0, manual = 500_000).inputs())!!.past)
        assertNull(BalanceAlertMath.creditLeftCents(450_000, 0, null, null))
        assertNull(BalanceAlertMath.credit(card(450_000, available = 0).inputs()))
        assertEquals(40_000, BalanceAlertMath.creditLeftCents(400_000, 40_000, 500_000, null))
        assertTrue(BalanceAlertMath.credit(card(400_000, available = 40_000, limit = 500_000).inputs())!!.past)
        assertFalse(BalanceAlertMath.credit(card(400_000, limit = 500_000).inputs())!!.past) // $1,000 left from current
    }

    @Test fun `no balance, no limit, a zero limit, Paused or off can't be measured`() {
        assertNull(BalanceAlertMath.credit(card(null, limit = 500_000).inputs()))
        assertNull(BalanceAlertMath.credit(card(400_000).inputs()))
        assertNull(BalanceAlertMath.credit(card(400_000, limit = 0).inputs()))
        assertNull(BalanceAlertMath.credit(card(400_000, limit = 500_000, left = null).inputs()))
        // Paused: the limit was lowered to (or under) the amount.
        assertNull(BalanceAlertMath.credit(card(290_000, limit = 300_000, left = 300_000).inputs()))
        assertNull(BalanceAlertMath.credit(card(290_000, limit = 300_000, left = 400_000).inputs()))
        assertTrue(BalanceAlertMath.credit(card(290_000, limit = 300_000, left = 299_999).inputs())!!.past)
        assertTrue(BalanceAlertLevels.isPaused(300_000, 300_000))
        assertFalse(BalanceAlertLevels.isPaused(299_999, 300_000))
        assertFalse(BalanceAlertLevels.isPaused(300_000, null))
        assertNull(BalanceAlertMath.low(checking(null).inputs()))
        assertNull(BalanceAlertMath.low(checking(40_000, level = null).inputs()))
        val loan = Account("l", "Car loan", "1", "loan", "auto", balance = Money(100), creditAlertLeftCents = 10)
        assertNull(BalanceAlertMath.credit(loan.inputs()))
        assertNull(BalanceAlertMath.low(checking(100, subtype = "cd").inputs()))
    }

    @Test fun `low balance is measured on the bank's spendable, available first`() {
        assertTrue(BalanceAlertMath.low(checking(60_000, available = 49_999).inputs())!!.past)
        assertFalse(BalanceAlertMath.low(checking(60_000, available = 50_000).inputs())!!.past)
        assertTrue(BalanceAlertMath.low(checking(49_999).inputs())!!.past)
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

    // ---------- BalanceAlertLevels and BalanceAlertInput (§2.2, §3.3)

    @Test fun `the default is 10 percent of the limit rounded to 10 dollars, always under the limit`() {
        assertEquals(50_000L, BalanceAlertLevels.defaultLeftCents(500_000)) // $5,000 → $500
        assertEquals(74_000L, BalanceAlertLevels.defaultLeftCents(735_000)) // $7,350 → $740 (735 rounds half up)
        assertEquals(3_000L, BalanceAlertLevels.defaultLeftCents(25_000)) // $250 → $30 (25 rounds half up)
        assertEquals(120_000L, BalanceAlertLevels.defaultLeftCents(1_200_000))
        assertEquals(1_000L, BalanceAlertLevels.defaultLeftCents(1_500)) // at least $10
        assertEquals(100L, BalanceAlertLevels.defaultLeftCents(1_000)) // $10: 10% in cents
        assertEquals(10L, BalanceAlertLevels.defaultLeftCents(100)) // $1 → 10¢
        assertEquals(1L, BalanceAlertLevels.defaultLeftCents(2))
        assertNull(BalanceAlertLevels.defaultLeftCents(1))
        assertNull(BalanceAlertLevels.defaultLeftCents(0))
        assertEquals(BalanceAlertLevels.MAX_CENTS, BalanceAlertLevels.defaultLeftCents(2_000_000_000))
        for (l in listOf(2L, 3L, 99L, 100L, 999L, 1_000L, 1_001L, 1_999L, 9_999L, 10_000L, 500_000L)) {
            val d = BalanceAlertLevels.defaultLeftCents(l)!!
            assertTrue(d in 1 until l, "$l → $d")
        }
    }

    @Test fun `amounts, defaults and who gets which alert`() {
        assertEquals(50_000L, BalanceAlertLevels.LOW_DEFAULT_CENTS)
        assertEquals(2_500L, BalanceAlertLevels.REARM_MIN_CENTS)
        assertFalse(BalanceAlertLevels.amountAllowed(0))
        assertTrue(BalanceAlertLevels.amountAllowed(1))
        assertTrue(BalanceAlertLevels.amountAllowed(100_000_000))
        assertFalse(BalanceAlertLevels.amountAllowed(100_000_001))
        assertTrue(BalanceAlertLevels.canHaveCreditAlert("loan", 1))
        assertFalse(BalanceAlertLevels.canHaveCreditAlert("loan", null))
        assertFalse(BalanceAlertLevels.canHaveCreditAlert("depository", 1))
        for (s in listOf("checking", "savings", "money market", "cash management", "Checking")) assertTrue(BalanceAlertLevels.canHaveLowBalanceAlert("depository", s), s)
        for (s in listOf("cd", "hsa", null)) assertFalse(BalanceAlertLevels.canHaveLowBalanceAlert("depository", s), "$s")
        assertTrue(NotificationSettingsRules.CREDIT_LIMIT_DEFAULT && NotificationSettingsRules.LOW_BALANCE_DEFAULT)
        assertEquals("Enter an amount less than the $5,000.00 limit.", BalanceAlertLevels.Errors.belowLimit(500_000))
    }

    @Test fun `the amount field's parse table`() {
        val e = BalanceAlertLevels.Errors
        fun p(t: String, limit: Long? = 500_000) = BalanceAlertInput.parse(t, limit)
        assertEquals(BalanceAlertInput.Result.Ok(50_000), p("500"))
        assertEquals(BalanceAlertInput.Result.Ok(125_050), p("$1,250.50"))
        assertEquals(BalanceAlertInput.Result.Ok(30_050), p("300.50"))
        assertEquals(BalanceAlertInput.Result.Ok(30_050), p(" 300.5 "))
        assertEquals(BalanceAlertInput.Result.Error(e.EMPTY), p(""))
        assertEquals(BalanceAlertInput.Result.Error(e.EMPTY), p("   "))
        assertEquals(BalanceAlertInput.Result.Error(e.AMOUNT), p("0"))
        assertEquals(BalanceAlertInput.Result.Error(e.AMOUNT), p("-5"))
        assertEquals(BalanceAlertInput.Result.Error(e.NOT_A_NUMBER), p("abc"))
        assertEquals(BalanceAlertInput.Result.Error(e.NOT_A_NUMBER), p("1.234"))
        assertEquals(BalanceAlertInput.Result.Error(e.AMOUNT), p("1000000.01", limit = null))
        assertEquals(BalanceAlertInput.Result.Ok(100_000_000), p("1,000,000", limit = null))
        assertEquals(BalanceAlertInput.Result.Error("Enter an amount less than the $5,000.00 limit."), p("5000"))
        assertEquals(BalanceAlertInput.Result.Ok(499_999), p("4999.99"))
        assertEquals("Enter an amount, or turn the alert off.", e.EMPTY)
        assertEquals("Enter an amount like 500 or 500.50.", e.NOT_A_NUMBER)
        assertEquals("Enter an amount from $0.01 to $1,000,000.", e.AMOUNT)
        assertEquals(listOf("500", "300.50", "1250"), listOf(50_000L, 30_050L, 125_000L).map(BalanceAlertInput::text))
    }

    // ---------- BalanceAlertDisplay (§3, §6)

    @Test fun `card switch on, off, paused and the no-limit helper`() {
        val on = assertIs<BalanceAlertSheetItem.Control>(BalanceAlertDisplay.sheetItem(card(41_238, limit = 500_000)))
        assertEquals(BalanceAlertKind.NearLimit, on.kind)
        assertEquals("Near-limit alert" to "When $500 or less of credit is left.", on.title to on.description)
        assertEquals(listOf("Credit left at or below", "500", "500"), listOf(on.fieldLabel, on.fieldText, on.placeholder))
        assertTrue(on.on)
        assertFalse(on.paused)
        assertEquals(listOf("Everyone in the family with Near credit limit on gets it.", "Count in Overview doesn't change this; hidden accounts get no alerts."), on.help)
        assertEquals("When $412.50 or less of credit is left.", (BalanceAlertDisplay.sheetItem(card(1, limit = 500_000, left = 41_250)) as BalanceAlertSheetItem.Control).description)

        val off = assertIs<BalanceAlertSheetItem.Control>(BalanceAlertDisplay.sheetItem(card(1, limit = 735_000, left = null)))
        assertEquals(false to "Get an alert before this card reaches its limit.", off.on to off.description)
        assertEquals("" to "740", off.fieldText to off.placeholder)
        assertEquals(emptyList(), off.help)
        assertNull(off.offNote)

        val paused = assertIs<BalanceAlertSheetItem.Control>(BalanceAlertDisplay.sheetItem(card(1, limit = 300_000, left = 300_000)))
        assertTrue(paused.on && paused.paused)
        assertEquals("Paused: the amount isn't less than the $3,000.00 limit.", paused.description)
        assertEquals("3000", paused.fieldText)

        assertEquals(
            BalanceAlertSheetItem.Helper(BalanceAlertKind.NearLimit, "Add a credit limit to get a near-limit alert."),
            BalanceAlertDisplay.sheetItem(card(450_000, available = 0)),
        )
        // A typed-in limit brings the switch in, with the kept amount.
        assertEquals("When $500 or less of credit is left.", (BalanceAlertDisplay.sheetItem(card(450_000, available = 0, manual = 500_000)) as BalanceAlertSheetItem.Control).description)
    }

    @Test fun `checking switch off and below 500 dollars, nothing for a CD, a 529 or a loan`() {
        val off = assertIs<BalanceAlertSheetItem.Control>(BalanceAlertDisplay.sheetItem(checking(1, level = null)))
        assertEquals(listOf("Low balance alert", "Get an alert when this account runs low.", "", "500"), listOf(off.title, off.description, off.fieldText, off.placeholder))
        assertFalse(off.on)
        val on = assertIs<BalanceAlertSheetItem.Control>(BalanceAlertDisplay.sheetItem(checking(1, level = 30_050)))
        assertEquals(listOf("When a sync brings it below $300.50.", "Balance below", "300.50"), listOf(on.description, on.fieldLabel, on.fieldText))
        assertEquals("Everyone in the family with Low balance on gets it.", on.help.first())
        assertNull(BalanceAlertDisplay.sheetItem(checking(1, subtype = "cd")))
        assertNull(BalanceAlertDisplay.sheetItem(Account("p", "Kids 529", "5521", "investment", "529")))
        assertNull(BalanceAlertDisplay.sheetItem(Account("l", "Car loan", "1", "loan", "auto")))
    }

    @Test fun `the off-for-you note only when on, settings loaded and the viewer's switch is off`() {
        val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-12")
        fun note(a: Account, s: com.qualityspend.shared.model.NotificationSettings?) = (BalanceAlertDisplay.sheetItem(a, s) as BalanceAlertSheetItem.Control).offNote
        assertNull(note(card(1, limit = 500_000), owner))
        assertNull(note(card(1, limit = 500_000), null))
        val n = note(card(1, limit = 500_000), owner.copy(creditLimitEnabled = false))!!
        assertEquals("Near credit limit alerts are off for you." to "Turn on", n.text to n.actionLabel)
        assertEquals(NotificationSwitch.CreditLimit, n.switch)
        assertNull(note(card(1, limit = 500_000, left = null), owner.copy(creditLimitEnabled = false)))
        assertEquals("Low balance alerts are off for you.", note(checking(1), owner.copy(lowBalanceEnabled = false))!!.text)
    }

    @Test fun `pre-fill - remembered amount if it still fits, else the default`() {
        val visa = card(1, limit = 500_000, left = null)
        assertEquals(50_000L, BalanceAlertDisplay.prefillCents(visa, BalanceAlertKind.NearLimit, null))
        assertEquals(30_000L, BalanceAlertDisplay.prefillCents(visa, BalanceAlertKind.NearLimit, 30_000))
        assertEquals(50_000L, BalanceAlertDisplay.prefillCents(visa, BalanceAlertKind.NearLimit, 500_000)) // not under the limit
        assertNull(BalanceAlertDisplay.prefillCents(card(1, left = null), BalanceAlertKind.NearLimit, 30_000)) // no limit
        assertEquals(50_000L, BalanceAlertDisplay.prefillCents(checking(1, level = null), BalanceAlertKind.LowBalance, null))
        assertEquals(30_050L, BalanceAlertDisplay.prefillCents(checking(1, level = null), BalanceAlertKind.LowBalance, 30_050))
    }

    @Test fun `words`() {
        assertEquals("Couldn't save the alert. You're offline.", BalanceAlertDisplay.saveFailed("You're offline."))
        assertEquals("Couldn't turn on alerts. You're offline.", BalanceAlertDisplay.turnOnFailed("You're offline."))
        assertEquals("Alert amount not saved." to "Credit limit not saved.", BalanceAlertDisplay.AMOUNT_NOT_SAVED to BalanceAlertDisplay.LIMIT_NOT_SAVED)
        assertEquals("Alert amount not saved. Enter an amount like 500 or 500.50.", BalanceAlertDisplay.amountNotSaved("Enter an amount like 500 or 500.50."))
        assertEquals("That account isn't in QualitySpend anymore.", BalanceAlertDisplay.ACCOUNT_GONE)
    }

    @Test fun `the account settings sheet carries the alert for the owner, never for a member`() {
        val data = com.qualityspend.shared.fake.FakeQualitySpendData()
        fun model(id: String, editable: Boolean = true) = com.qualityspend.shared.display.accountSettingsModel(
            com.qualityspend.shared.display.AccountSettingsForm(id, ""), data.connections + data.plans529, hideBalances = false, today = data.month, editable = editable,
        )
        val visa = assertIs<BalanceAlertSheetItem.Control>(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_BCU)!!.balanceAlert)
        assertEquals("When $500 or less of credit is left.", visa.description)
        assertFalse(assertIs<BalanceAlertSheetItem.Control>(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_SAMPLE)!!.balanceAlert).on)
        assertNull(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_KIDS_529)!!.balanceAlert)
        assertNull(model(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_KIDS_529, editable = false)!!.balanceAlert)
    }

    // ---------- AccountSettingsFields: keyboard Done, blur, close (§3.3)

    @Test fun `alert amount commit - saves only parsed, changed text, bad text is an error or a closed message`() {
        val fields = com.qualityspend.shared.display.AccountSettingsFields
        val visa = card(1, limit = 500_000, left = 50_000)
        assertEquals(com.qualityspend.shared.display.FieldCommit.Unchanged, fields.alert(visa, null))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Unchanged, fields.alert(visa, "500.00"))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Save(30_050), fields.alert(visa, "$300.50"))
        val above = assertIs<com.qualityspend.shared.display.FieldCommit.Invalid>(fields.alert(visa, "5,000"))
        assertEquals("Enter an amount less than the $5,000.00 limit.", above.error)
        assertEquals("Alert amount not saved. Enter an amount less than the $5,000.00 limit.", above.closedMessage)
        assertEquals("Enter an amount, or turn the alert off.", assertIs<com.qualityspend.shared.display.FieldCommit.Invalid>(fields.alert(visa, " ")).error)
        // Off, or a card with no limit: no field, so a typed amount never turns it on.
        assertEquals(com.qualityspend.shared.display.FieldCommit.Unchanged, fields.alert(card(1, limit = 500_000, left = null), "300"))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Unchanged, fields.alert(card(1, left = 50_000), "300"))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Save(2_000_000), fields.alert(checking(1), "20000")) // no limit to stay under
    }

    @Test fun `credit limit commit - cleared removes it, bad text says so`() {
        val fields = com.qualityspend.shared.display.AccountSettingsFields
        val typed = card(1, limit = 500_000, manual = 300_000)
        assertEquals(com.qualityspend.shared.display.FieldCommit.Unchanged, fields.limit(typed, "3,000"))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Save(null), fields.limit(typed, ""))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Unchanged, fields.limit(card(1, limit = 500_000), ""))
        assertEquals(com.qualityspend.shared.display.FieldCommit.Save(250_050), fields.limit(typed, "2500.50"))
        val bad = assertIs<com.qualityspend.shared.display.FieldCommit.Invalid>(fields.limit(typed, "0"))
        assertEquals("Enter a limit like 5,000", bad.error)
        assertEquals("Credit limit not saved. Enter a limit like 5,000", bad.closedMessage)
    }

    @Test fun `the sheet's field shows typed text and its error while the alert is on`() {
        val data = com.qualityspend.shared.fake.FakeQualitySpendData()
        val id = com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_BCU
        fun item(form: com.qualityspend.shared.display.AccountSettingsForm, connections: List<com.qualityspend.shared.model.Connection> = data.connections) =
            assertIs<BalanceAlertSheetItem.Control>(
                com.qualityspend.shared.display.accountSettingsModel(form, connections, hideBalances = false, today = data.month)!!.balanceAlert,
            )
        val saved = item(com.qualityspend.shared.display.AccountSettingsForm(id, ""))
        assertEquals("500" to null, saved.fieldText to saved.fieldError)
        val typed = item(com.qualityspend.shared.display.AccountSettingsForm(id, "", alertText = "abc", alertError = "Enter an amount like 500 or 500.50."))
        assertEquals("abc" to "Enter an amount like 500 or 500.50.", typed.fieldText to typed.fieldError)
        val off = data.connections.map { c -> c.copy(accounts = c.accounts.map { if (it.id == id) it.copy(creditAlertLeftCents = null) else it }) }
        val offItem = item(com.qualityspend.shared.display.AccountSettingsForm(id, "", alertText = "abc", alertError = "x"), off)
        assertEquals("" to null, offItem.fieldText to offItem.fieldError)
    }

    // ---------- ConnectionsRepository: the per-account save queue (§3.4)

    private class Env {
        val server = FakeServer()
        val connections = ConnectionsRepositoryImpl(testApi(server), TransactionStore(), CacheCoordinator(), CoroutineScope(SupervisorJob()))
        /** The server's copy of the account. */
        val stored = MutableStateFlow(AccountDto("acc-1", "BCU Visa Signature", "4417", "credit", "credit card", balanceCents = 1, creditLimitCents = 500_000))
        /** Each PATCH, by arrival: (succeed, the gate it waits for first). Missing: succeed at once. */
        val answers = HashMap<Int, Pair<Boolean, CompletableDeferred<Unit>?>>()
        val arrived = List(8) { CompletableDeferred<Unit>() }
        @Volatile var calls = 0
        fun account() = connections.connections.value.value!!.single().accounts.single()
        fun bodies() = server.requests.filter { it.method.value == "PATCH" }.map { QualitySpendJson.decodeFromString(AccountUpdate.serializer(), server.bodyOf(it)) }
        fun gate(i: Int, succeed: Boolean = true) = CompletableDeferred<Unit>().also { answers[i] = succeed to it }
    }

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private suspend fun Env.shows(predicate: (Account) -> Boolean) = connections.connections.await { predicate(it.value!!.single().accounts.single()) }

    private fun test(left: Long? = 50_000, block: suspend kotlinx.coroutines.test.TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val env = Env()
        env.stored.update { it.copy(creditAlertLeftCents = left) }
        env.server.on("GET /v1/connections") { ok(json(listOf(ConnectionDto("item-1", "BCU", "connected", null, false, listOf(env.stored.value))))) }
        env.server.on("PATCH /v1/accounts/acc-1") { req ->
            val i = env.calls++
            env.arrived.getOrNull(i)?.complete(Unit)
            val (succeed, gate) = env.answers[i] ?: (true to null)
            gate?.await()
            if (!succeed) return@on error(HttpStatusCode.BadRequest, "invalid", BalanceAlertLevels.Errors.AMOUNT)
            val u = QualitySpendJson.decodeFromString(AccountUpdate.serializer(), env.server.bodyOf(req))
            env.stored.update { a ->
                a.copy(
                    creditAlertLeftCents = if (u.clearCreditAlert) null else u.creditAlertLeftCents ?: a.creditAlertLeftCents,
                    lowBalanceCents = if (u.clearLowBalance) null else u.lowBalanceCents ?: a.lowBalanceCents,
                    manualCreditLimitCents = if (u.clearCreditLimit) null else u.creditLimitCents ?: a.manualCreditLimitCents,
                )
            }
            ok(json(env.stored.value))
        }
        env.connections.refresh()
        block(env)
    }

    private val near = BalanceAlertKind.NearLimit

    @Test fun `each save sends one field, and off sends its clear`() = test { env ->
        assertEquals(ApiResult.Ok(Unit), env.connections.saveBalanceAlertAmount("acc-1", near, 40_000))
        assertEquals(40_000L, env.account().creditAlertLeftCents)
        assertEquals(ApiResult.Ok(Unit), env.connections.setBalanceAlert("acc-1", near, null))
        assertNull(env.account().creditAlertLeftCents)
        env.connections.setBalanceAlert("acc-1", near, 50_000)
        env.connections.setBalanceAlert("acc-1", BalanceAlertKind.LowBalance, 50_000)
        env.connections.setBalanceAlert("acc-1", BalanceAlertKind.LowBalance, null)
        env.connections.setCreditLimit("acc-1", Money(600_000))
        env.connections.setCreditLimit("acc-1", null)
        assertEquals(
            listOf(
                AccountUpdate(creditAlertLeftCents = 40_000), AccountUpdate(clearCreditAlert = true), AccountUpdate(creditAlertLeftCents = 50_000),
                AccountUpdate(lowBalanceCents = 50_000), AccountUpdate(clearLowBalance = true), AccountUpdate(creditLimitCents = 600_000),
                AccountUpdate(clearCreditLimit = true),
            ),
            env.bodies(),
        )
        assertIs<ApiResult.Err>(env.connections.setBalanceAlert("nope", near, null))
    }

    @Test fun `keyboard Done then blur with the same text sends once`() = test { env ->
        env.connections.saveBalanceAlertAmount("acc-1", near, 30_000)
        env.connections.saveBalanceAlertAmount("acc-1", near, 30_000)
        // And while the first is still in flight.
        val gate = env.gate(1)
        val a = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 20_000) }
        env.arrived[1].await()
        assertEquals(ApiResult.Ok(Unit), env.connections.saveBalanceAlertAmount("acc-1", near, 20_000))
        gate.complete(Unit)
        a.await()
        assertEquals(listOf(AccountUpdate(creditAlertLeftCents = 30_000), AccountUpdate(creditAlertLeftCents = 20_000)), env.bodies())
        // The saved amount itself sends nothing.
        env.connections.saveBalanceAlertAmount("acc-1", near, 20_000)
        assertEquals(2, env.bodies().size)
    }

    @Test fun `rapid on, off, on sends in order and ends on`() = test(left = null) { env ->
        val gate = env.gate(0)
        val on1 = async(Dispatchers.Default) { env.connections.setBalanceAlert("acc-1", near, 50_000) }
        env.arrived[0].await()
        val off = async(Dispatchers.Default) { env.connections.setBalanceAlert("acc-1", near, null) }
        env.shows { it.creditAlertLeftCents == null }
        val on2 = async(Dispatchers.Default) { env.connections.setBalanceAlert("acc-1", near, 60_000) }
        env.shows { it.creditAlertLeftCents == 60_000L }
        gate.complete(Unit)
        listOf(on1, off, on2).forEach { assertEquals(ApiResult.Ok(Unit), it.await()) }
        // The queued off was replaced by the newer on (one queued save per field).
        assertEquals(listOf(AccountUpdate(creditAlertLeftCents = 50_000), AccountUpdate(creditAlertLeftCents = 60_000)), env.bodies())
        assertEquals(60_000L, env.account().creditAlertLeftCents)
        assertEquals(60_000L, env.stored.value.creditAlertLeftCents)
    }

    @Test fun `an amount queued behind an off is dropped and never turns it on`() = test { env ->
        val gate = env.gate(0)
        val off = async(Dispatchers.Default) { env.connections.setBalanceAlert("acc-1", near, null) }
        env.arrived[0].await()
        // The field's close-time save after the switch went off: nothing to send.
        assertEquals(ApiResult.Ok(Unit), env.connections.saveBalanceAlertAmount("acc-1", near, 30_000))
        assertNull(env.account().creditAlertLeftCents)
        gate.complete(Unit)
        off.await()
        assertEquals(listOf(AccountUpdate(clearCreditAlert = true)), env.bodies())
        assertNull(env.account().creditAlertLeftCents)
    }

    @Test fun `an amount queued behind an on that fails is dropped too`() = test(left = null) { env ->
        val gate = env.gate(0, succeed = false)
        val on = async(Dispatchers.Default) { env.connections.setBalanceAlert("acc-1", near, 50_000) }
        env.arrived[0].await()
        val amount = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 30_000) }
        env.shows { it.creditAlertLeftCents == 30_000L }
        gate.complete(Unit)
        // The switch reports the failure; the amount had nothing to save once the alert was off on the server.
        assertIs<ApiResult.Err>(on.await())
        assertEquals(ApiResult.Ok(Unit), amount.await())
        assertEquals(listOf(AccountUpdate(creditAlertLeftCents = 50_000)), env.bodies())
        assertNull(env.account().creditAlertLeftCents)
    }

    @Test fun `a failure rolls back to confirmed plus still queued, never over a newer save`() = test { env ->
        val gate = env.gate(0, succeed = false)
        val first = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 40_000) }
        env.arrived[0].await()
        val second = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 30_000) }
        env.shows { it.creditAlertLeftCents == 30_000L }
        gate.complete(Unit)
        // The newer amount of the same field reports for both: no error for a value nobody sees any more.
        assertEquals(ApiResult.Ok(Unit), first.await())
        assertEquals(ApiResult.Ok(Unit), second.await())
        assertEquals(30_000L, env.account().creditAlertLeftCents)
        assertEquals(listOf(AccountUpdate(creditAlertLeftCents = 40_000), AccountUpdate(creditAlertLeftCents = 30_000)), env.bodies())

        // On its own, a failure rolls back to what the server confirmed and returns the server's message.
        env.answers[2] = false to null
        val r = env.connections.saveBalanceAlertAmount("acc-1", near, 20_000)
        assertIs<ApiResult.Err>(r)
        assertEquals(BalanceAlertLevels.Errors.AMOUNT, r.error.message)
        assertEquals(30_000L, env.account().creditAlertLeftCents)
    }

    @Test fun `closing during an in-flight save still sends the close-time save, and the first failing doesn't undo it`() = test { env ->
        val gate = env.gate(0, succeed = false)
        val limit = async(Dispatchers.Default) { env.connections.setCreditLimit("acc-1", Money(600_000)) }
        env.arrived[0].await()
        // The sheet closes: its alert field's typed amount joins the queue behind the limit.
        val amount = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 45_000) }
        env.shows { it.creditAlertLeftCents == 45_000L && it.manualCreditLimit == Money(600_000) }
        gate.complete(Unit)
        assertIs<ApiResult.Err>(limit.await())
        assertEquals(ApiResult.Ok(Unit), amount.await())
        // The limit rolled back; the amount, sent after it, stays.
        assertNull(env.account().manualCreditLimit)
        assertEquals(45_000L, env.account().creditAlertLeftCents)
        assertEquals(listOf(AccountUpdate(creditLimitCents = 600_000), AccountUpdate(creditAlertLeftCents = 45_000)), env.bodies())
    }

    @Test fun `credit limit and alert saves on one account stay in order`() = test { env ->
        val gate = env.gate(0)
        val a = async(Dispatchers.Default) { env.connections.setCreditLimit("acc-1", Money(300_000)) }
        env.arrived[0].await()
        val b = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 20_000) }
        val c = async(Dispatchers.Default) { env.connections.setCreditLimit("acc-1", Money(400_000)) }
        env.shows { it.manualCreditLimit == Money(400_000) && it.creditAlertLeftCents == 20_000L }
        gate.complete(Unit)
        listOf(a, b, c).forEach { assertEquals(ApiResult.Ok(Unit), it.await()) }
        assertEquals(
            listOf(AccountUpdate(creditLimitCents = 300_000), AccountUpdate(creditAlertLeftCents = 20_000), AccountUpdate(creditLimitCents = 400_000)),
            env.bodies(),
        )
        assertEquals(Money(400_000), env.account().manualCreditLimit)
    }

    @Test fun `a refresh while a save is queued keeps what's on screen`() = test { env ->
        val gate = env.gate(0)
        val a = async(Dispatchers.Default) { env.connections.saveBalanceAlertAmount("acc-1", near, 20_000) }
        env.arrived[0].await()
        env.connections.refresh() // the server still says $500
        assertEquals(20_000L, env.account().creditAlertLeftCents)
        gate.complete(Unit)
        a.await()
        env.connections.refresh()
        assertEquals(20_000L, env.account().creditAlertLeftCents)
    }
}
