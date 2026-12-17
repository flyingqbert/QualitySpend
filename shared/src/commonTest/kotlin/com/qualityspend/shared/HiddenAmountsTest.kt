package com.qualityspend.shared

import com.qualityspend.shared.display.RetirementBalanceDisplay

import com.qualityspend.shared.display.AccountBalanceDisplay
import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.AmountVisibility.Hidden
import com.qualityspend.shared.display.AmountVisibility.Shown
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.display.Hideable
import com.qualityspend.shared.display.Plan529Display
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.SetAsideBreakdown
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.overSetAsideText
import com.qualityspend.shared.display.retirementDeleteText
import com.qualityspend.shared.display.retirementSettingsUi
import com.qualityspend.shared.display.setAsideBreakdown
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Hide balances: with [AmountVisibility.Hidden], no Account balance or Retirement display function writes a dollar
 * amount, and nothing spoken has a "•". New amount-bearing Account / Retirement display functions take
 * [AmountVisibility] and join [checkedFunctions] (see shared/CONTRACT.md › Display logic).
 */
class HiddenAmountsTest {
    private val data = FakeQualitySpendData()
    private val today = YearMonth(2026, 12)
    private val zone = TimeZone.UTC
    private val amount = Regex("""\$\d""")

    /** "Checking ••0000": $7,184.07 balance, $7,134.07 available. */
    private val checking = data.sampleBank.accounts.single()
    private val accounts: List<Pair<Account, Money>> = listOf(
        data.bcuVisa to Money.ZERO, // credit with a limit
        data.bcuVisa.copy(creditLimit = null, available = Money(10_000)) to Money.ZERO, // credit, no limit
        data.bcuVisa.copy(balance = Money(501_200), available = Money(-1_200)) to Money.ZERO, // over limit
        checking to Money.ZERO, // available differs
        checking to Money(170_000), // set aside
        checking to Money(900_000), // free to spend below $0
        checking.copy(balance = null, available = null) to Money(170_000), // no balance
    )
    private val goalSets = listOf(data.goals, listOf(data.couch.copy(saved = Money(900_000))), null)

    private val matt = data.retirementMatt
    private val kelly = data.retirementKelly
    private val households: List<List<RetirementPerson>> = listOf(
        listOf(matt),
        listOf(matt, kelly),
        listOf(matt, kelly.copy(stopWorkMonth = YearMonth(2020, 1))), // past stop date
    )

    private fun visible(where: String, text: String?) {
        if (text != null && amount.containsMatchIn(text)) fail("$where shows an amount while hidden: \"$text\"")
    }

    private fun spoken(where: String, text: String?) {
        visible(where, text)
        if (text != null && "•" in text.replace(Regex("••\\d{4}"), "")) fail("$where speaks a bullet: \"$text\"")
    }

    private fun check(where: String, d: AccountBalanceDisplay) {
        visible("$where balanceText", d.balanceText)
        visible("$where detailText", d.detailText)
        visible("$where setAsideText", d.setAsideText)
        spoken("$where accessibilityLabel", d.accessibilityLabel)
    }

    private fun check(where: String, b: SetAsideBreakdown) {
        b.lines.forEach { visible("$where line ${it.label}", it.amountText) }
        visible("$where freeText", b.freeText)
        visible("$where overText", b.overText)
        spoken("$where accessibilityText", b.accessibilityText)
        assertNull(b.free, "$where keeps no real Free to spend while hidden")
    }

    @Test fun `account balances are masked but keep their words and warnings`() {
        accounts.forEachIndexed { i, (a, setAside) ->
            val hidden = a.balanceDisplay(setAside, Hidden)
            val shown = a.balanceDisplay(setAside, Shown)
            check("account $i", hidden)
            assertEquals(shown.creditUsed, hidden.creditUsed)
            assertEquals(shown.overLimit, hidden.overLimit)
            assertEquals(shown.freeOver, hidden.freeOver)
            assertEquals(shown.balanceText == null, hidden.balanceText == null)
            assertEquals(shown.setAsideText == null, hidden.setAsideText == null)
            assertEquals(shown.detailText == null, hidden.detailText == null)
        }
        val visa = data.bcuVisa.balanceDisplay(visibility = Hidden)
        assertEquals("$••••", visa.balanceText)
        assertEquals("$•••• available of $••••", visa.detailText)
        assertEquals("BCU Visa Signature ••4417, credit card, balance hidden, available hidden", visa.accessibilityLabel)
        val over = data.bcuVisa.copy(balance = Money(501_200), available = Money(-1_200)).balanceDisplay(visibility = Hidden)
        assertTrue(over.overLimit)
        assertEquals("Over limit by $••••", over.detailText)
        val setAside = checking.balanceDisplay(Money(170_000), Hidden)
        assertEquals("$•••• set aside", setAside.setAsideText)
        assertEquals("$•••• free to spend", setAside.detailText)
        val below = checking.balanceDisplay(Money(900_000), Hidden)
        assertTrue(below.freeOver)
        assertEquals("Checking ••0000, checking, balance hidden, hidden set aside, more set aside than in the account", below.accessibilityLabel)
        assertEquals("Balance not reported yet", checking.copy(balance = null).balanceDisplay(visibility = Hidden).detailText)
        assertEquals("More set aside than in the account", overSetAsideText(Money(-12_000), Hidden))
    }

    @Test fun `the set-aside breakdown is masked, warning kept`() {
        accounts.map { it.first }.filter { it.type == "depository" }.forEachIndexed { i, a ->
            goalSets.forEach { goals ->
                (a.copy(setAside = Money(470_000)).setAsideBreakdown(goals, Hidden))?.let { check("breakdown $i", it) }
            }
        }
        val over = checking.setAsideBreakdown(listOf(data.couch.copy(saved = Money(900_000))), Hidden)!!
        assertTrue(over.over)
        assertEquals("More set aside than in the account", over.overText)
        assertEquals(List(over.lines.size) { "$••••" }, over.lines.map { it.amountText })
        assertEquals("Not reported yet", checking.copy(balance = null, available = null).setAsideBreakdown(data.goals, Hidden)!!.freeText)
    }

    @Test fun `retirement amounts are masked everywhere`() {
        households.forEach { people ->
            val r = Retirement(data.retirement.settings, people)
            val h = r.household(today)
            val c = r.chart(today)
            val where = people.joinToString { "${it.name} ${it.stopWorkMonth}" }
            people.forEachIndexed { i, p ->
                val card = RetirementDisplay.personCard(p, h.people[i], today, zone, Hidden)
                visible("$where card balance", card.balance)
                visible("$where card atWithdrawal", card.atWithdrawal)
                card.parts.forEach { visible("$where card part ${it.label}", it.text); spoken("$where card part spoken", it.spoken) }
                spoken("$where card atWithdrawalSpoken", card.atWithdrawalSpoken)
                spoken("$where balanceSpoken", RetirementDisplay.balanceSpoken(p, Hidden))
                spoken("$where paySpoken", RetirementDisplay.paySpoken(p.toDraft(), Hidden))
                spoken("$where card balanceDescription", card.balanceDescription)
                spoken("$where timelineDescription", card.timelineDescription)
                visible("$where balanceText", RetirementDisplay.balanceText(p, Hidden))
                visible("$where payText", RetirementDisplay.payText(p.toDraft(), Hidden))
            }
            RetirementDisplay.together(people, h, Hidden)?.let { t ->
                visible("$where together balanceToday", t.balanceToday)
                visible("$where together sumAtStarts", t.sumAtStarts)
                t.parts.forEach { visible("$where together part ${it.label}", it.text); spoken("$where together part spoken", it.spoken) }
                spoken("$where together balanceTodaySpoken", t.balanceTodaySpoken)
                spoken("$where together sumAtStartsSpoken", t.sumAtStartsSpoken)
            }
            val income = RetirementDisplay.income(h, r.settings, Hidden)!!
            listOf(income.spendDownAfterTax, income.spendDownBeforeTax, income.keepPrincipalAfterTax, income.keepPrincipalBeforeTax)
                .forEach { visible("$where income", it) }
            spoken("$where income liveDescription", income.liveDescription)
            spoken("$where income amountsDescription", income.amountsDescription)
            spoken("$where income taxLinkDescription", income.taxLinkDescription)
            val overview = RetirementDisplay.overview(r, today, Hidden)!!
            visible("$where overview balance", overview.balance)
            visible("$where overview line", overview.line)
            spoken("$where overview description", overview.description)
            visible("$where chartReadout", RetirementDisplay.chartReadout(c, people, Hidden))
            spoken("$where chartDescription", RetirementDisplay.chartDescription(c, people, Hidden))
            spoken("$where chartReadoutSpoken", RetirementDisplay.chartReadoutSpoken(c, people, Hidden))
            c.years.forEach { visible("$where scrub $it", RetirementDisplay.chartScrubReadout(c, people, it, Hidden)) }
            RetirementDisplay.chartSeries(c, people, Hidden).scrubSpoken.forEach { spoken("$where series scrub spoken", it) }
            RetirementDisplay.chartTable(c, people, Hidden).spokenRows.forEach { spoken("$where table spoken", it) }
            RetirementDisplay.chartSeries(c, people, Hidden).scrubReadouts.forEach { visible("$where series scrub", it) }
            RetirementDisplay.chartTable(c, people, Hidden).rows.flatten().forEach { visible("$where table", it) }

            val shownAxis = RetirementDisplay.chartValueAxis(c, Shown)
            val hiddenAxis = RetirementDisplay.chartValueAxis(c, Hidden)
            assertEquals(shownAxis.max, hiddenAxis.max)
            assertEquals(shownAxis.ticks.map { it.value }, hiddenAxis.ticks.map { it.value })
            assertTrue(hiddenAxis.ticks.all { it.label == "" })
        }
    }

    @Test fun `person settings and the delete text are masked`() {
        for (people in households) {
            val r = data.retirement.copy(people = people)
            for (p in people) {
                retirementSettingsUi(p, r.settings, today, Hidden).rows.forEach {
                    visible("settings ${it.field}", it.value)
                    spoken("settings ${it.field} spoken", it.spokenValue ?: it.value)
                }
                val delete = retirementDeleteText(r, r.settings, p.id, today, Hidden)!!
                visible("delete", "${delete.title} ${delete.body}")
            }
        }
        assertTrue(amount.containsMatchIn(retirementDeleteText(data.retirement, data.retirement.settings, matt.id, today, Shown)!!.body))
    }

    @Test fun `retirement words stay while amounts go`() {
        val r = data.retirement
        val overview = RetirementDisplay.overview(r, today, Hidden)!!
        assertEquals("$••••", overview.balance)
        assertEquals("$••••/mo after tax starting in 2041", overview.line)
        assertEquals("Retirement savings today hidden, income hidden a month after tax, starting in 2041. Open Retirement", overview.description)
        val c = r.chart(today)
        assertEquals("Together, peaks at $•••• in ${RetirementDisplay.chartReadout(c, r.people, Shown).substringAfter(" in ")}",
            RetirementDisplay.chartReadout(c, r.people, Hidden))
        assertEquals("$•••• · 4%, employer 75% up to 4%", RetirementDisplay.payText(kelly.toDraft(), Hidden))
        val table = RetirementDisplay.chartTable(c, r.people, Hidden)
        assertEquals(RetirementDisplay.chartTable(c, r.people, Shown).rows.map { it.first() }, table.rows.map { it.first() })
        assertEquals("", RetirementDisplay.income(r.household(today), r.settings, Hidden)!!.liveDescription)
        // Spoken forms say "hidden" where the amount was, built at the source.
        assertEquals("Together, peaks at hidden in ${Formatters.monthShort(c.peakMonth)}", RetirementDisplay.chartReadoutSpoken(c, r.people, Hidden))
        assertEquals("hidden, 4%, employer 75% up to 4%", RetirementDisplay.paySpoken(kelly.toDraft(), Hidden))
        assertEquals("hidden", RetirementDisplay.balanceSpoken(kelly, Hidden))
        assertEquals("${table.rows.first().first()}, Matt hidden, Kelly hidden, Together hidden", table.spokenRows.first())
        assertEquals(
            "Spend it down hidden a month after tax, hidden before tax. Keep the principal hidden a month after tax, hidden before tax.",
            RetirementDisplay.income(r.household(today), r.settings, Hidden)!!.amountsDescription,
        )
        // Parts keep their amounts for the bars.
        val h = r.household(today)
        assertEquals(RetirementDisplay.parts(h.parts, Shown).map { it.amount }, RetirementDisplay.parts(h.parts, Hidden).map { it.amount })
    }

    @Test fun `synced retirement balances speak no amount while hidden`() {
        val now = data.now
        for (r in listOf(data.retirement, data.retirementLinked)) for (p in r.people) {
            spoken("cardDescription ${p.name} ${p.balanceSource}", RetirementBalanceDisplay.cardDescription(r, p, now, TimeZone.UTC, Hidden))
            visible("caption ${p.name}", RetirementBalanceDisplay.caption(r, p, now, TimeZone.UTC)?.text)
            visible("settingsSuffix ${p.name}", RetirementBalanceDisplay.settingsSuffix(p, now, TimeZone.UTC))
        }
        assertEquals(
            "Matt's balance today hidden, synced yesterday from 2 accounts. Open",
            RetirementBalanceDisplay.cardDescription(data.retirementLinked, data.retirementLinked.people.first(), now, TimeZone.UTC, Hidden),
        )
    }

    @Test fun `the 529 projection is masked everywhere`() {
        val start = YearMonth(2031, 8)
        val plans = listOf(
            Plan529(600, 25_000, start, 4), Plan529(600, 0, YearMonth(2025, 9), 4), Plan529(600, 0, today, 1),
            Plan529(600, 0, YearMonth(2020, 9), 4), null,
        )
        plans.forEach { p ->
            listOf(Money(3_241_000), Money.ZERO, null).forEach { b ->
                val where = "529 $p $b"
                val v = Plan529Display.view(p, b, today, Hidden)
                visible("$where readout", v.readout)
                spoken("$where readoutSpoken", v.readoutSpoken)
                visible("$where message", v.message)
                v.chart?.let { c ->
                    c.axis.ticks.forEach { visible("$where axis", it.label) }
                    c.scrubReadouts.forEach { visible("$where scrub", it) }
                    c.scrubSpoken.forEach { spoken("$where scrubSpoken", it) }
                    spoken("$where description", c.description)
                }
                v.summary?.let { s ->
                    visible("$where headline", s.headline); visible("$where detail", s.detail); visible("$where basis", s.basis)
                    spoken("$where summary spoken", s.spoken)
                }
                v.table?.rows?.forEach { r ->
                    listOf(r.added, r.drawn, r.endBalance, r.addedCompact, r.drawnCompact, r.endBalanceCompact).forEach { visible("$where cell", it) }
                    spoken("$where row", r.spoken)
                }
                // Dates and the shape stay.
                assertEquals(Plan529Display.view(p, b, today, Shown).chart?.values, v.chart?.values)
            }
            Plan529Display.memberValues(p ?: Plan529(600, 25_000, start, 4), Hidden).forEach { visible("529 member", it.value); spoken("529 member", it.spoken) }
        }
        RetirementDisplay.valueAxis(Money(8_000_000), Hidden).ticks.forEach { visible("valueAxis", it.label) }
    }

    @Test fun `editors stay real and Shown is the real text`() {
        val h = data.retirement.household(today)
        assertTrue(amount.containsMatchIn(RetirementDisplay.personCard(matt, h.people[0], today, zone, Shown).balance))
        assertTrue(amount.containsMatchIn(RetirementDisplay.review(kelly.toDraft(), data.retirement.settings, today).pay))
        assertTrue(amount.containsMatchIn(RetirementDisplay.review(kelly.toDraft(), data.retirement.settings, today).projection))
        assertTrue(amount.containsMatchIn(checking.balanceDisplay(visibility = Shown).balanceText!!))
    }

    @Test fun `a pref not read yet is hidden, and peeks are one group at a time`() {
        assertEquals(Hidden, HiddenAmounts.visibility(null))
        assertEquals(Hidden, HiddenAmounts.visibility(null, peeking = true))
        assertEquals(Hidden, HiddenAmounts.visibility(true))
        assertEquals(Shown, HiddenAmounts.visibility(true, peeking = true))
        assertEquals(Shown, HiddenAmounts.visibility(false))
        assertFalse(HiddenAmounts.PREF_DEFAULT)
        assertEquals("hide_balances", HiddenAmounts.PREF_KEY)
        assertEquals(5_000L, HiddenAmounts.PEEK_MILLIS)
        assertEquals("a", HiddenAmounts.togglePeek(null, "a"))
        assertEquals("b", HiddenAmounts.togglePeek("a", "b"))
        assertNull(HiddenAmounts.togglePeek("a", "a"))
        assertFalse("•" in HiddenAmounts.SPOKEN)
    }

    @Test fun `Hideable maps a group masked unless the pref is off or it is peeking`() {
        assertEquals(Hideable(Hidden, hidden = true, peekable = true), Hideable.of(null, peeking = true) { it })
        assertEquals(Hideable(Hidden, hidden = true, peekable = true), Hideable.of(true, peeking = false) { it })
        assertEquals(Hideable(Shown, hidden = false, peekable = true), Hideable.of(true, peeking = true) { it })
        assertEquals(Hideable(Shown, hidden = false, peekable = false), Hideable.of(false, peeking = false) { it })
    }
}

/**
 * Every non-private function in commonMain that takes an [AmountVisibility], each checked above for leaks while Hidden.
 * `HiddenFunctionsRegistryTest` (jvmTest) scans the sources and fails when one is added without being listed here.
 */
internal val HIDDEN_CHECKED_FUNCTIONS = setOf(
    "retirementSettingsUi", "retirementDeleteText",
    "balanceDisplay", "setAsideBreakdown", "overSetAsideText", "personCard", "balanceDescription", "balanceText",
    "parts", "payText", "together", "income", "overview", "chartReadout", "chartScrubReadout", "chartDescription",
    "chartSeries", "chartValueAxis", "chartTable", "balanceSpoken", "paySpoken", "chartReadoutSpoken", "chartScrubSpoken",
    "valueAxis", "view", "memberValues", "cardDescription",
    // Hideable.of: passes the mask through to the group's own mapper (checked in the Hideable test above).
    "of",
)
