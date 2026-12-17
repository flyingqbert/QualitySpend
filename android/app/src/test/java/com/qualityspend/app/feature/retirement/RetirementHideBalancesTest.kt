package com.qualityspend.app.feature.retirement

import com.qualityspend.shared.display.RetirementField
import com.qualityspend.shared.display.RetirementPeek
import com.qualityspend.shared.display.RetirementSheet
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Hide balances on Retirement: each group (chart, each person, Together, dock) is mapped masked unless it's peeking,
 * a null pref is masked, one group peeks at a time, ON_STOP and switch flips mask everything, editors stay real, and
 * nothing TalkBack reads has a "•" or an amount.
 */
class RetirementHideBalancesTest : VmTest() {
    private val backend = FakeBackend()
    private val prefs = FakeHideBalances(true)

    private fun TestScope.started() = RetirementViewModel(backend.retirement, backend.clock, prefs, backend.session, com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)), TimeZone.UTC).also { collect(it.state) }

    private val RetirementViewModel.s get() = state.value
    private fun RetirementViewModel.person(id: String) = s.people.first { it.value.id == id }

    /** Every group of a state, by name. */
    private fun groups(s: RetirementUiState): Map<String, Hideable<*>> = buildMap {
        s.chart?.let { put("chart", it) }
        s.people.forEach { put(it.value.id, it) }
        s.together?.let { put("together", it) }
        s.dock?.let { put("dock", it) }
    }

    @Test fun `pref not read yet - every group masked, and an Eye tap can't reveal anything`() = runVm {
        prefs.value.value = null
        val vm = started()
        assertEquals(null, vm.s.hideBalances)
        assertEquals(5, groups(vm.s).size)
        assertTrue(groups(vm.s).values.all { it.hidden && it.peekable })
        assertNoAmounts(vm.s)
        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Person(PERSON_MATT), 5_000))
        assertTrue(vm.person(PERSON_MATT).hidden)
        assertNoAmounts(vm.s)
    }

    @Test fun `a null pref never builds real text (the mapper)`() {
        val data = FakeQualitySpendData()
        val s = retirementUiState(Loadable(data.retirement), YearMonth(2026, 12), TimeZone.UTC, hideBalances = null, peeking = RetirementPeek.Chart)
        assertTrue(groups(s).values.all { it.hidden })
        assertNoAmounts(s)
    }

    @Test fun `a peek shows only that group, then times out`() = runVm {
        val vm = started()
        assertNoAmounts(vm.s)

        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Person(PERSON_MATT), 5_000))
        val matt = vm.person(PERSON_MATT)
        assertFalse(matt.hidden)
        assertTrue(AMOUNT.containsMatchIn(matt.value.card.balance))
        assertEquals(listOf(PERSON_MATT), groups(vm.s).filterValues { !it.hidden }.keys.toList())
        assertNoAmounts(vm.s, except = PERSON_MATT)

        // One at a time: the dock's Eye masks Matt's card.
        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Dock, 5_000))
        assertTrue(vm.person(PERSON_MATT).hidden)
        assertEquals(listOf("dock"), groups(vm.s).filterValues { !it.hidden }.keys.toList())
        assertTrue(AMOUNT.containsMatchIn(vm.s.dock!!.value.income.spendDownAfterTax))
        assertTrue(vm.s.dock!!.value.income.liveDescription.isNotEmpty())

        // The same Eye again masks it at once.
        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Dock, 5_000))
        assertTrue(groups(vm.s).values.all { it.hidden })

        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Chart, 5_000))
        assertFalse(vm.s.chart!!.hidden)
        advanceTimeBy(5_001)
        assertTrue(groups(vm.s).values.all { it.hidden })
        assertNoAmounts(vm.s)
    }

    @Test fun `MaskAll (ON_STOP) masks at once`() = runVm {
        val vm = started()
        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Together, 5_000))
        assertFalse(vm.s.together!!.hidden)
        vm.onAction(RetirementAction.MaskAll)
        assertTrue(groups(vm.s).values.all { it.hidden })
    }

    @Test fun `flipping the switch during a peek - off shows everything, on again masks everything`() = runVm {
        val vm = started()
        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Chart, 5_000))
        prefs.value.value = false
        assertTrue(groups(vm.s).values.none { it.hidden || it.peekable })
        assertTrue(AMOUNT.containsMatchIn(vm.person(PERSON_KELLY).value.card.balance))
        prefs.value.value = true
        assertTrue(groups(vm.s).values.all { it.hidden })
        assertNoAmounts(vm.s)
    }

    @Test fun `person settings follow the card, the Balance and Pay editors stay real`() = runVm {
        val vm = started()
        vm.onAction(RetirementAction.OpenSettings(PERSON_MATT))
        val rows = assertIs<RetirementSheetUi.Settings>(vm.s.sheet).rows
        val balance = rows.first { it.field == RetirementField.Balance }.value
        val pay = rows.first { it.field == RetirementField.Pay }.value
        assertEquals(HiddenAmounts.TEXT, balance)
        assertTrue(pay.startsWith("${HiddenAmounts.TEXT} · "), pay)
        rows.forEach { assertNoAmount(it.value) }

        // Peeking Matt's card shows his settings rows too.
        vm.onAction(RetirementAction.TogglePeek(RetirementPeek.Person(PERSON_MATT), 5_000))
        val peeked = assertIs<RetirementSheetUi.Settings>(vm.s.sheet).rows
        assertTrue(AMOUNT.containsMatchIn(peeked.first { it.field == RetirementField.Balance }.value))
        vm.onAction(RetirementAction.MaskAll)

        // Editors are a deliberate reveal: prefilled with the real value.
        vm.onAction(RetirementAction.OpenField(PERSON_MATT, RetirementField.Balance))
        assertTrue(Regex("\\d").containsMatchIn(assertIs<RetirementSheetUi.Balance>(vm.s.sheet).text))
        vm.onAction(RetirementAction.CloseSheet)
        vm.onAction(RetirementAction.OpenField(PERSON_MATT, RetirementField.Pay))
        val payForm = assertIs<RetirementSheetUi.Pay>(vm.s.sheet)
        assertTrue(Regex("\\d").containsMatchIn(payForm.form.salaryText))
    }

    @Test fun `the delete dialog is masked too (reaching it isn't a reveal)`() = runVm {
        val vm = started()
        vm.onAction(RetirementAction.OpenSettings(PERSON_MATT))
        vm.onAction(RetirementAction.AskDelete)
        val d = vm.s.confirmDelete!!
        val args = "${d.title} ${d.body}"
        assertFalse(Regex("\\d").containsMatchIn(args), args)
        assertTrue(HiddenAmounts.TEXT in d.body)
        // Off: the real amount.
        prefs.value.value = false
        assertTrue(Regex("\\$\\d").containsMatchIn(vm.s.confirmDelete!!.body))
    }

    /** TalkBack: every description, and the spoken form of every visible string, in a hidden state. */
    @Test fun `hidden states speak no bullets and no amounts`() {
        val data = FakeQualitySpendData()
        for (hide in listOf(null, true)) {
            for (people in listOf(data.retirement.people, data.retirement.people.take(1))) {
                val r = data.retirement.copy(people = people)
                val s = retirementUiState(
                    Loadable(r), YearMonth(2026, 12), TimeZone.UTC,
                    RetirementLocal(sheet = RetirementSheet.Settings(PERSON_MATT), showTable = true), hideBalances = hide,
                )
                assertNoAmounts(s)
                val spoken = described(s)
                spoken.forEach(::assertSpoken)
                assertTrue(spoken.any { HiddenAmounts.SPOKEN in it })
            }
        }
    }

    // ---- helpers ----

    /** Every visible string of the amount groups (and person settings' rows). */
    private fun visible(s: RetirementUiState, except: String? = null): List<String> = buildList {
        s.chart?.takeIf { except != "chart" }?.value?.let { c ->
            add(c.readout); addAll(c.scrubReadouts); addAll(c.yTicks.map { it.label })
            addAll(c.table.header); c.table.rows.forEach { addAll(it) }
        }
        s.people.filter { it.value.id != except }.forEach { p ->
            val c = p.value.card
            add(c.balance); add(c.atWithdrawal); add(c.atWithdrawalLabel); add(c.phaseCaption); addAll(c.parts.map { it.text })
        }
        s.together?.takeIf { except != "together" }?.value?.together?.let { t ->
            add(t.balanceToday); add(t.sumAtStarts); add(t.starts); addAll(t.parts.map { it.text })
        }
        s.dock?.takeIf { except != "dock" }?.value?.income?.let { i ->
            addAll(listOf(i.spendDownAfterTax, i.spendDownBeforeTax, i.keepPrincipalAfterTax, i.keepPrincipalBeforeTax, i.taxLink, i.fromPrefix))
        }
        (s.sheet as? RetirementSheetUi.Settings)?.takeIf { except == null }?.rows?.forEach { add(it.value) }
    }

    /** What TalkBack reads instead of the visible text (built in shared, never by rewriting visible text). */
    private fun described(s: RetirementUiState): List<String> = buildList {
        s.chart?.value?.let { c -> add(c.description); add(c.readoutSpoken); addAll(c.scrubSpoken); addAll(c.table.spokenRows) }
        s.people.forEach { p ->
            val c = p.value.card
            add(c.balanceDescription); add(c.timelineDescription); add(c.atWithdrawalSpoken); addAll(c.parts.map { it.spoken })
        }
        s.together?.value?.together?.let { t -> add(t.balanceTodaySpoken); add(t.sumAtStartsSpoken); addAll(t.parts.map { it.spoken }) }
        s.dock?.let { add(it.value.income.liveDescription); add(it.value.income.amountsDescription); add(it.value.income.taxLinkDescription) }
        (s.sheet as? RetirementSheetUi.Settings)?.rows?.forEach { r -> r.spokenValue?.let { add(it) } }
    }

    private fun assertNoAmounts(s: RetirementUiState, except: String? = null) {
        visible(s, except).forEach(::assertNoAmount)
        described(
            s.copy(
                chart = s.chart?.takeIf { except != "chart" },
                people = s.people.filter { it.value.id != except },
                together = s.together?.takeIf { except != "together" },
                dock = s.dock?.takeIf { except != "dock" },
                sheet = s.sheet.takeIf { except == null },
            ),
        )
            .forEach(::assertNoAmount)
    }

    private fun assertNoAmount(text: String) {
        if (AMOUNT.containsMatchIn(text)) fail("real amount in a masked model: \"$text\"")
        if ("•" in text.replace(HiddenAmounts.TEXT, "")) fail("stray bullet: \"$text\"")
    }

    private fun assertSpoken(text: String) {
        if ("•" in text) fail("speaks a bullet: \"$text\"")
        if (AMOUNT.containsMatchIn(text)) fail("speaks an amount: \"$text\"")
    }

    private companion object {
        val AMOUNT = Regex("\\$\\d")
    }
}
