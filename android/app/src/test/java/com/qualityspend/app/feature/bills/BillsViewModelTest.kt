package com.qualityspend.app.feature.bills

import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeBills
import com.qualityspend.shared.fake.FakeBillsRepository
import com.qualityspend.shared.fake.FakeAppClock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Instant
import org.junit.Test
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.fake.FakeBillCard
import com.qualityspend.shared.fake.FakeBillEntry
import com.qualityspend.shared.fake.FakeBillsServer
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.repo.BillsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(today: LocalDate = LocalDate(2026, 11, 28)) =
        BillsViewModel(FakeBillsRepository(), backend.labelsRepo, backend.session, FakeAppClock(Instant.parse("${today}T12:00:00Z"), today))

    private val november = FakeBills.month

    /** A household on [server], over the app's own repository: today is in November. */
    private fun vm(server: FakeBillsServer): BillsViewModel {
        backend.billsServer = server
        return BillsViewModel(backend.bills, backend.labelsRepo, backend.session, backend.clock)
    }

    private val BillsViewModel.ui get() = state.value
    private val BillsViewModel.said get() = (ui.message?.text as UiText.Plain).text
    private fun BillsViewModel.names() = ui.bills.map { it.name }
    private fun BillsViewModel.suggested() = ui.suggestions.map { it.key }
    private fun FakeBillsServer.sent(method: String) = calls.filter { it.startsWith(method) }

    @Test fun `maps the month's cards, totals and math`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        val s = vm.state.value
        assertEquals(listOf("Electric", "Gas", "Internet", "Phone"), s.bills.take(4).map { it.name })
        assertEquals("AT&T", s.bills.first { it.name == "Phone" }.payee)
        assertTrue(s.bills.first { it.name == "Trash" }.quiet) // $0.00 is muted
        assertEquals("\$2,615.60", s.billsTotal)
        assertEquals("\$1,500.00", s.withholdingTotal)
        assertEquals("\$4,600.00" to "\$484.40", s.balanceBefore to s.left)
        assertTrue(!s.leftNegative)
        // Another month with nothing: the empty state.
        vm.setMonth(YearMonth(2027, 6))
        assertTrue(vm.state.value.bills.isEmpty() && vm.state.value.withholding.isEmpty())
        assertNull(vm.state.value.emptyPastTitle)
    }

    @Test fun `a card opens its 12 months, a bar can be picked, and its label can be changed`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        vm.onAction(BillsAction.Open("bill-phone"))
        val sheet = assertNotNull(vm.state.value.sheet)
        assertEquals(12, sheet.points.size)
        assertEquals("Nov 2026 · \$155.00 · AT&T", sheet.caption)
        assertEquals("Verizon → AT&T", sheet.changes[11])
        vm.onAction(BillsAction.SelectBar(4))
        assertEquals("Apr 2026 · no amount · Verizon", vm.state.value.sheet!!.caption)
        assertEquals("Bill: Phone", vm.state.value.sheet!!.labelName)

        vm.onAction(BillsAction.OpenLabelPicker)
        assertEquals(BillsOver.LabelPicker, vm.state.value.over)
        vm.onAction(BillsAction.PickLabel(null))
        assertNull(vm.state.value.over)
        assertNull(vm.state.value.sheet!!.labelName)
    }

    @Test fun `withholding is set in its sheet, and Balance before is typed in`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        vm.onAction(BillsAction.Open("bill-mortgage"))
        val sheet = vm.state.value.sheet!!
        assertTrue(sheet.withholding)
        assertEquals("850", sheet.amountText)
        assertEquals(FakeBills.month, sheet.month)
        vm.onAction(BillsAction.EditAmount("abc"))
        vm.onAction(BillsAction.SaveAmount)
        assertTrue(vm.state.value.sheet!!.amountError)
        vm.onAction(BillsAction.EditAmount("900"))
        vm.onAction(BillsAction.SaveAmount)
        assertNull(vm.state.value.sheet) // saved and closed
        assertEquals("\$900.00", vm.state.value.withholding.first { it.name == "Mortgage holdout" }.amount)

        assertEquals("4600", vm.state.value.balanceText)
        vm.onAction(BillsAction.EditBalance("5,000.50"))
        vm.onAction(BillsAction.SaveBalance)
        assertEquals("\$5,000.50", vm.state.value.balanceBefore)
        // Blank clears it, and the math goes away.
        vm.onAction(BillsAction.EditBalance(""))
        vm.onAction(BillsAction.SaveBalance)
        assertNull(vm.state.value.balanceBefore)
        assertNull(vm.state.value.left)
    }

    @Test fun `past months are locked until tapped open`() = runVm {
        val vm = vm(today = LocalDate(2026, 12, 1)); collect(vm.state)
        vm.setMonth(FakeBills.month)
        assertTrue(vm.state.value.lockable && vm.state.value.locked)
        assertEquals("November 2026", vm.state.value.monthTitle)
        // Locked: the withholding sheet has no amount field, and saving does nothing.
        vm.onAction(BillsAction.Open("bill-mortgage"))
        assertTrue(vm.state.value.sheet!!.locked)
        vm.onAction(BillsAction.EditAmount("900"))
        vm.onAction(BillsAction.SaveAmount)
        assertEquals("\$850.00", vm.state.value.withholding.first { it.name == "Mortgage holdout" }.amount)
        vm.onAction(BillsAction.DismissSheet)

        vm.onAction(BillsAction.ToggleLock)
        assertTrue(!vm.state.value.locked)
        vm.onAction(BillsAction.Open("bill-mortgage"))
        assertTrue(!vm.state.value.sheet!!.locked)
        vm.onAction(BillsAction.DismissSheet)
        vm.onAction(BillsAction.ToggleLock)
        assertTrue(vm.state.value.locked)

        // This month has no lock.
        vm.setMonth(YearMonth(2026, 12))
        assertTrue(!vm.state.value.lockable && !vm.state.value.locked)
    }

    @Test fun `a bill's amount is typed while paying it, until its transaction posts`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        vm.onAction(BillsAction.Open("bill-phone"))
        assertTrue(vm.state.value.sheet!!.editable)
        vm.onAction(BillsAction.EditAmount("170"))
        vm.onAction(BillsAction.SaveAmount)
        assertNull(vm.state.value.sheet)
        val phone = vm.state.value.bills.first { it.name == "Phone" }
        assertEquals("\$170.00" to "Not posted yet", phone.amount to phone.payee)
        assertTrue(!phone.paid)
        // Removing it: the card shows "—" again.
        vm.onAction(BillsAction.Open("bill-phone"))
        assertTrue(vm.state.value.sheet!!.typed)
        vm.onAction(BillsAction.RemoveAmount)
        assertNull(vm.state.value.sheet)
        assertEquals("—", vm.state.value.bills.first { it.name == "Phone" }.amount)

        // Electric's transaction has posted: no amount field, and saving does nothing.
        vm.onAction(BillsAction.Open("bill-electric"))
        val sheet = vm.state.value.sheet!!
        assertTrue(sheet.posted && !sheet.editable)
        vm.onAction(BillsAction.EditAmount("1"))
        vm.onAction(BillsAction.SaveAmount)
        assertEquals("\$142.10", vm.state.value.bills.first { it.name == "Electric" }.amount)
    }

    // ---------- Suggestions and adding

    @Test fun `a suggestion adds in two taps, and a label tapped before the add returns waits for it`() = runVm {
        val server = FakeBillsServer()
        val vm = vm(server); collect(vm.state)
        vm.setMonth(november)
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        vm.onAction(BillsAction.AddSuggestion("electricity"))
        vm.onAction(BillsAction.AddSuggestion("electricity")) // a double tap
        assertEquals(listOf("Electricity"), vm.names())
        assertFalse("electricity" in vm.suggested())
        assertEquals(BillAddResult.New, vm.ui.sheet!!.setup)
        assertTrue(vm.ui.sheet!!.card.pending)
        assertEquals("Create \"Bill: Electricity\"", vm.ui.labelChoices!!.suggested!!.button)

        vm.onAction(BillsAction.CreateLabel("Bill: Electricity"))
        vm.onAction(BillsAction.CreateLabel("Bill: Electricity"))
        assertEquals(LabelSave.Creating, vm.ui.sheet!!.labelSave)
        assertEquals(1, server.sent("POST").size)
        assertTrue(server.sent("PATCH").isEmpty())

        gate.complete(Unit)
        assertEquals(listOf("PATCH /v1/bill-types/new-1"), server.sent("PATCH"))
        assertEquals(1, server.sent("POST").size)
        assertTrue(server.calls.none { "chart" in it })
        assertNull(vm.ui.sheet)
        assertEquals("Electricity added. Now put \"Bill: Electricity\" on its transactions.", vm.said)
        assertEquals("Nothing posted", vm.ui.bills.single().payee)
    }

    @Test fun `a card opened before its add returns has no chart until it does`() = runVm {
        val server = FakeBillsServer()
        val vm = vm(server); collect(vm.state)
        vm.setMonth(november)
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        vm.onAction(BillsAction.AddSuggestion("gas"))
        vm.onAction(BillsAction.DismissSheet)
        vm.onAction(BillsAction.Open(vm.ui.bills.single().typeId))
        assertTrue(server.calls.none { "chart" in it })
        assertFalse(vm.ui.sheet!!.editable)
        vm.onAction(BillsAction.OpenRename)
        gate.complete(Unit)
        assertEquals("new-1", vm.ui.sheet!!.typeId)
        assertEquals(1, server.calls.count { "chart" in it })
        assertTrue(vm.ui.sheet!!.editable)
        // The rename that was being typed goes on with the saved card.
        vm.onAction(BillsAction.EditRename("Natural gas"))
        vm.onAction(BillsAction.SaveRename)
        assertEquals("Natural gas", vm.ui.sheet!!.name)
        assertNull(vm.ui.over)
    }

    @Test fun `an add that fails closes its sheet, brings the suggestion back and says it once`() = runVm {
        val server = FakeBillsServer()
        backend.billsServer = server
        var fail = false
        val repo = FakeBillsRepository(failNext = { if (fail) AppError.Offline else null }, server = server)
        val vm = BillsViewModel(repo, backend.labelsRepo, backend.session, backend.clock); collect(vm.state)
        vm.setMonth(november)
        fail = true
        vm.onAction(BillsAction.AddSuggestion("water"))
        assertNull(vm.ui.sheet)
        assertTrue(vm.names().isEmpty())
        assertTrue("water" in vm.suggested())
        assertEquals(AppError.Offline.message, vm.said)
    }

    @Test fun `an add that fails takes a waiting label with it`() = runVm {
        // Someone in the family has Water/Sewer until January, which this phone hasn't loaded.
        val server = FakeBillsServer(listOf(FakeBillCard("w", "Water/Sewer", end = YearMonth(2027, 1), start = YearMonth(2026, 12))))
        val vm = vm(server); collect(vm.state)
        vm.setMonth(november)
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        vm.onAction(BillsAction.AddSuggestion("water"))
        vm.onAction(BillsAction.CreateLabel("Bill: Water/Sewer"))
        gate.complete(Unit)
        assertNull(vm.ui.sheet)
        assertTrue("water" in vm.suggested())
        assertTrue(server.sent("PATCH").isEmpty())
        assertTrue(vm.said.startsWith("Water/Sewer is on your bills until January 2027."), vm.said)
    }

    @Test fun `a label step that fails keeps the card and its sheet`() = runVm {
        val vm = vm(FakeBillsServer()); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.AddSuggestion("tv"))
        backend.failNext = AppError.Offline
        vm.onAction(BillsAction.CreateLabel("Bill: TV"))
        assertEquals(listOf("TV"), vm.names())
        assertEquals(BillAddResult.New, vm.ui.sheet!!.setup)
        assertNull(vm.ui.sheet!!.labelSave)
        assertEquals(AppError.Offline.message, vm.said)
        // A name of one's own, from the same sheet; closing it goes back.
        vm.onAction(BillsAction.OpenNewLabel)
        assertEquals("Bill: TV", assertIs<BillsOver.NewLabel>(vm.ui.over).text)
        vm.onAction(BillsAction.DismissOver)
        assertNotNull(vm.ui.sheet)
        vm.onAction(BillsAction.OpenNewLabel)
        vm.onAction(BillsAction.EditNewLabel("Streaming"))
        vm.onAction(BillsAction.SaveNewLabel)
        assertNull(vm.ui.sheet)
        assertNull(vm.ui.over)
        assertEquals("TV added. Now put \"Streaming\" on its transactions.", vm.said)
    }

    @Test fun `suggestions hide one at a time or all, with Undo, and come back from the hint`() = runVm {
        val vm = vm(FakeBillsServer()); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.HideSuggestion("tv"))
        assertEquals("TV suggestion hidden.", vm.said)
        assertFalse("tv" in vm.suggested())
        val one = vm.ui.message!!.undo!!
        vm.onAction(BillsAction.Undo(one))
        assertEquals(8, vm.suggested().size)

        vm.onAction(BillsAction.HideAllSuggestions)
        assertEquals("Suggestions hidden.", vm.said)
        assertTrue(vm.suggested().isEmpty() && vm.ui.canShowSuggestions)
        vm.onAction(BillsAction.OpenHint(BillsHint.Cards))
        vm.onAction(BillsAction.ShowSuggestions)
        assertNull(vm.ui.over)
        assertEquals(8, vm.suggested().size)
    }

    @Test fun `typed adds show their errors under the fields, then go on to the label or close`() = runVm {
        val vm = vm(FakeBillsServer(listOf(FakeBillCard("p", "Phone", start = november)))); collect(vm.state)
        vm.setMonth(november)
        fun form() = assertIs<BillsOver.Add>(vm.ui.over)
        vm.onAction(BillsAction.OpenAdd(BillKind.Bill))
        vm.onAction(BillsAction.SaveAdd)
        assertEquals(FieldProblem.BadName, form().nameError)
        vm.onAction(BillsAction.EditAddName("phone"))
        vm.onAction(BillsAction.SaveAdd)
        assertEquals(FieldProblem.Server("You already have a card called Phone."), form().nameError)
        assertNull(vm.ui.message)
        // Any other error is a snackbar, and the text stays.
        vm.onAction(BillsAction.EditAddName("Lawn care"))
        backend.failNext = AppError.Server("Something went wrong. Try again.")
        vm.onAction(BillsAction.SaveAdd)
        assertEquals("Lawn care", form().name)
        assertFalse(form().saving)
        assertNotNull(vm.ui.message)
        vm.onAction(BillsAction.SaveAdd)
        assertNull(vm.ui.over)
        assertEquals("Lawn care" to BillAddResult.New, vm.ui.sheet!!.let { it.name to it.setup })
        vm.onAction(BillsAction.DismissSheet)

        vm.onAction(BillsAction.OpenAdd(BillKind.Withholding))
        vm.onAction(BillsAction.EditAddName("Mortgage"))
        vm.onAction(BillsAction.SaveAdd)
        assertTrue(form().amountError)
        vm.onAction(BillsAction.EditAddAmount("850"))
        vm.onAction(BillsAction.SaveAdd)
        assertFalse(vm.ui.sheetOpen)
        assertEquals("\$850.00", vm.ui.withholding.single().amount)
    }

    @Test fun `an old import added again opens its own sheet when it still has its label`() = runVm {
        val old = FakeBillCard("g", "Gas", labelId = "l")
        val vm = vm(FakeBillsServer(listOf(old), listOf(Label("l", "Bill: Gas")), listOf(FakeBillEntry("g", YearMonth(2026, 3), 4000)))); collect(vm.state)
        vm.setMonth(november)
        assertTrue(vm.names().isEmpty())
        vm.onAction(BillsAction.AddSuggestion("gas"))
        val sheet = vm.ui.sheet!!
        assertNull(sheet.setup)
        assertEquals("g" to "Bill: Gas", sheet.typeId to sheet.labelName)
        assertTrue(sheet.history.hasAmounts)
    }

    // ---------- The card's sheet

    @Test fun `a card is renamed, and removed with Undo`() = runVm {
        val vm = vm(FakeBillsServer(listOf(FakeBillCard("p", "Phone", start = november), FakeBillCard("g", "Gas", position = 1, start = november)))); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("p"))
        vm.onAction(BillsAction.OpenRename)
        vm.onAction(BillsAction.EditRename("Gas"))
        vm.onAction(BillsAction.SaveRename)
        assertEquals(FieldProblem.Server("You already have a card called Gas."), assertIs<BillsOver.Rename>(vm.ui.over).error)
        vm.onAction(BillsAction.EditRename("Mobile"))
        vm.onAction(BillsAction.SaveRename)
        assertNull(vm.ui.over)
        assertEquals("Mobile", vm.ui.sheet!!.name)
        assertNull(vm.ui.message)

        vm.onAction(BillsAction.RemoveCard)
        assertNull(vm.ui.sheet)
        assertEquals(listOf("Gas"), vm.names())
        assertEquals("Mobile removed from November 2026 on.", vm.said)
        vm.onAction(BillsAction.Undo(vm.ui.message!!.undo!!))
        assertEquals(listOf("Mobile", "Gas"), vm.names())
    }

    @Test fun `a label from an old card brings its months into the open card's chart`() = runVm {
        val server = FakeBillsServer(
            listOf(FakeBillCard("c", "Cable", labelId = "l", end = november), FakeBillCard("t", "TV", position = 1, start = november)),
            listOf(Label("l", "Bill: Cable")),
            listOf(FakeBillEntry("c", YearMonth(2026, 9), 8900, "Metro Media")),
        )
        val vm = vm(server); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("t"))
        assertFalse(vm.ui.sheet!!.history.hasAmounts)
        vm.onAction(BillsAction.OpenLabelPicker)
        vm.onAction(BillsAction.PickLabel("l"))
        assertNull(vm.ui.over)
        assertEquals("TV fills in from \"Bill: Cable\", starting November 2026.", vm.said)
        val sheet = vm.ui.sheet!!
        assertEquals(listOf("Includes earlier amounts from Cable."), sheet.cardLines)
        assertEquals(listOf(9), sheet.dividers)
        // The month refetches by itself: once when it opened, once after the write.
        assertEquals(2, server.calls.count { it == "GET /v1/bills/2026-11" })
    }

    @Test fun `a locked month has nothing to add or remove, but keeps Name and Label`() = runVm {
        val vm = vm(today = LocalDate(2026, 12, 1)); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("bill-phone"))
        assertFalse(vm.ui.canAdd)
        assertEquals(Triple(false, true, false), vm.ui.sheet!!.actions.let { Triple(it.amount, it.nameAndLabel, it.remove) })
        vm.onAction(BillsAction.RemoveCard)
        assertNotNull(vm.ui.sheet)
        vm.onAction(BillsAction.DismissSheet)
        vm.onAction(BillsAction.ToggleLock)
        vm.onAction(BillsAction.Open("bill-phone"))
        assertTrue(vm.ui.canAdd && vm.ui.sheet!!.actions.remove)
    }

    // ---------- Walkthrough

    @Test fun `the walkthrough waits for the month and me, opens once, and leaving saves it`() = runVm {
        val server = FakeBillsServer()
        val vm = vm(server); collect(vm.state)
        backend.setSeenGuides(emptyList())
        assertFalse(vm.ui.guideDue) // no month yet
        backend.failNext = AppError.Offline
        vm.setMonth(november)
        assertNotNull(vm.ui.error)
        assertFalse(vm.ui.guideDue)
        vm.onAction(BillsAction.Retry)
        assertTrue(vm.ui.guideDue)

        vm.onAction(BillsAction.CloseGuide)
        assertFalse(vm.ui.guideDue)
        assertEquals(1, server.sent("PUT /v1/me/guides/bills").size)
        vm.setMonth(YearMonth(2026, 12))
        assertFalse(vm.ui.guideDue)
        // From the hint: nothing to save.
        vm.onAction(BillsAction.OpenHint(BillsHint.Cards))
        vm.onAction(BillsAction.OpenGuide)
        assertEquals(BillsOver.Guide, vm.ui.over)
        vm.onAction(BillsAction.CloseGuide)
        assertNull(vm.ui.over)
        assertEquals(1, server.sent("PUT /v1/me/guides/bills").size)
    }

    @Test fun `no walkthrough when it's been seen, from an older server, or over another sheet`() = runVm {
        val vm = vm(FakeBillsServer()); collect(vm.state)
        vm.setMonth(november)
        backend.setSeenGuides(null)
        assertFalse(vm.ui.guideDue)
        backend.setSeenGuides(listOf(Me.GUIDE_BILLS))
        assertFalse(vm.ui.guideDue)
        vm.onAction(BillsAction.OpenAdd(BillKind.Bill))
        backend.setSeenGuides(emptyList())
        assertFalse(vm.ui.guideDue)
        vm.onAction(BillsAction.DismissOver)
        assertTrue(vm.ui.guideDue)
    }

    @Test fun `a walkthrough that couldn't be saved stays closed and is sent again with the next load`() = runVm {
        val server = FakeBillsServer()
        val vm = vm(server); collect(vm.state)
        backend.setSeenGuides(emptyList())
        vm.setMonth(november)
        backend.failNext = AppError.Offline
        vm.onAction(BillsAction.CloseGuide)
        assertFalse(vm.ui.guideDue)
        assertNull(vm.ui.message)
        assertTrue(server.sent("PUT /v1/me/guides/bills").isEmpty())
        vm.setMonth(YearMonth(2026, 12))
        assertEquals(1, server.sent("PUT /v1/me/guides/bills").size)
    }

    // ---------- Failures and month changes

    private val december = YearMonth(2026, 12)

    private fun phoneAndGas() = FakeBillsServer(
        listOf(FakeBillCard("p", "Phone", start = november), FakeBillCard("g", "Gas", position = 1, start = november)),
        listOf(Label("l", "Utilities")),
    )

    @Test fun `a remove that fails brings the card back, and an Undo that fails leaves it removed`() = runVm {
        val vm = vm(phoneAndGas()); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("p"))
        backend.failNext = AppError.Offline
        vm.onAction(BillsAction.RemoveCard)
        assertEquals(listOf("Phone", "Gas"), vm.names())
        assertEquals(AppError.Offline.message, vm.said)
        assertNull(vm.ui.message!!.undo)

        vm.onAction(BillsAction.Open("p"))
        vm.onAction(BillsAction.RemoveCard)
        val undo = vm.ui.message!!.undo!!
        backend.failNext = AppError.Offline
        vm.onAction(BillsAction.Undo(undo))
        assertEquals(listOf("Gas"), vm.names())
        assertEquals(AppError.Offline.message, vm.said)
    }

    @Test fun `Undo after changing month brings the card back in both months`() = runVm {
        val vm = vm(phoneAndGas()); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("p"))
        vm.onAction(BillsAction.RemoveCard)
        val undo = vm.ui.message!!.undo!!
        vm.setMonth(december)
        assertEquals(listOf("Gas"), vm.names())
        vm.onAction(BillsAction.Undo(undo))
        assertEquals(listOf("Phone", "Gas"), vm.names())
        vm.setMonth(november)
        assertEquals(listOf("Phone", "Gas"), vm.names())
    }

    @Test fun `Undo of a hidden suggestion, and of Hide all, works after changing month`() = runVm {
        val vm = vm(FakeBillsServer()); collect(vm.state)
        vm.setMonth(november)
        val all = vm.suggested()
        listOf(BillsAction.HideSuggestion("tv"), BillsAction.HideAllSuggestions).forEach { hide ->
            vm.setMonth(november)
            vm.onAction(hide)
            val undo = vm.ui.message!!.undo!!
            vm.setMonth(december)
            assertFalse("tv" in vm.suggested())
            vm.onAction(BillsAction.Undo(undo))
            assertEquals(all, vm.suggested())
            vm.setMonth(november)
            assertEquals(all, vm.suggested())
        }
        // Only what Hide all hid comes back, not one hidden before it.
        vm.onAction(BillsAction.HideSuggestion("gas"))
        vm.onAction(BillsAction.HideAllSuggestions)
        vm.onAction(BillsAction.Undo(vm.ui.message!!.undo!!))
        assertEquals(all - "gas", vm.suggested())
    }

    @Test fun `changing month while an add is under way closes its sheet and keeps the card`() = runVm {
        val server = FakeBillsServer()
        val vm = vm(server); collect(vm.state)
        vm.setMonth(november)
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        vm.onAction(BillsAction.AddSuggestion("gas"))
        vm.setMonth(december)
        assertNull(vm.ui.sheet)
        vm.onAction(BillsAction.OpenHint(BillsHint.Cards))
        gate.complete(Unit)
        assertEquals(listOf("Gas"), vm.names())
        assertEquals("new-1", vm.ui.bills.single().typeId)
        assertFalse(vm.ui.sheet != null || "gas" in vm.suggested())
        assertEquals(BillsOver.Hint(BillsHint.Cards), vm.ui.over)
        assertNull(vm.ui.message)
    }

    @Test fun `changing month while a label saves leaves what was opened there`() = runVm {
        val server = phoneAndGas()
        val vm = vm(server); collect(vm.state)
        // Loaded before: the fake answers one call at a time, so nothing loads behind the gate.
        vm.setMonth(december)
        // Right after an add, whose sheet closes once the label is saved.
        vm.setMonth(november)
        vm.onAction(BillsAction.AddSuggestion("tv"))
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        vm.onAction(BillsAction.PickLabel("l"))
        vm.setMonth(december)
        vm.onAction(BillsAction.Open("new-1"))
        vm.onAction(BillsAction.OpenHint(BillsHint.Cards))
        gate.complete(Unit)
        assertEquals(BillsOver.Hint(BillsHint.Cards), vm.ui.over)
        val sheet = vm.ui.sheet!!
        assertEquals(Triple("new-1", december, "Utilities"), Triple(sheet.typeId, sheet.month, sheet.labelName))
        assertNull(sheet.labelSave)
        assertTrue(!sheet.loading && sheet.error == null)
        assertEquals("TV now fills in from \"Utilities\".", vm.said)
    }

    @Test fun `a saved label closes the label picker but not the walkthrough`() = runVm {
        val server = phoneAndGas()
        val vm = vm(server); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("p"))
        vm.onAction(BillsAction.OpenLabelPicker)
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        vm.onAction(BillsAction.PickLabel("l"))
        assertEquals(BillsOver.LabelPicker, vm.ui.over)
        vm.onAction(BillsAction.OpenGuide)
        gate.complete(Unit)
        assertEquals(BillsOver.Guide, vm.ui.over)
        assertEquals("Utilities", vm.ui.sheet!!.labelName)
    }

    @Test fun `a chart that arrives after changing month doesn't show on the card's sheet there`() = runVm {
        backend.billsServer = FakeBillsServer(
            listOf(FakeBillCard("p", "Phone", start = november)),
            entries = listOf(FakeBillEntry("p", november, 4000), FakeBillEntry("p", december, 5000)),
        )
        val waiting = mutableMapOf<YearMonth, CompletableDeferred<Unit>>()
        val slow = object : BillsRepository by backend.bills {
            override suspend fun history(typeId: String, month: YearMonth) =
                waiting.getOrPut(month) { CompletableDeferred() }.await().let { backend.bills.history(typeId, month) }
        }
        val vm = BillsViewModel(slow, backend.labelsRepo, backend.session, backend.clock); collect(vm.state)
        vm.setMonth(november)
        vm.onAction(BillsAction.Open("p"))
        vm.setMonth(december)
        assertNull(vm.ui.sheet)
        vm.onAction(BillsAction.Open("p"))
        waiting.getValue(november).complete(Unit)
        assertTrue(vm.ui.sheet!!.loading)
        waiting.getValue(december).complete(Unit)
        assertEquals(december, vm.ui.sheet!!.points.last().month)
        assertFalse(vm.ui.sheet!!.loading)
    }
}
