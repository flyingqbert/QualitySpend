package com.qualityspend.app.feature.retirement

import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.RetirementBalanceOrder
import com.qualityspend.shared.display.RetirementField
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_401K
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_IRA
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_ROTH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ITEM_VANGUARD
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.shared.model.RetirementUndo
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.RetirementRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.TimeZone
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Retirement balances from Plaid on Android (design/retirement-balances/plan.md §3, R2): the Balance sheet, ticks, Undo, Fix. */
class RetirementLinkedViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private val plaid by lazy { PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main)) }

    private fun TestScope.vm() =
        RetirementViewModel(backend.retirement, backend.clock, FakeHideBalances(false), backend.session, plaid, TimeZone.UTC).also { collect(it.state) }

    private fun person(id: String) = backend.retirement.person(id)!!
    private val RetirementViewModel.s get() = state.value

    @Test fun `typed with accounts - field first with the accounts under it, and a member gets today's sheet`() = runVm {
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        val b = assertNotNull(vm.s.balance)
        assertEquals(RetirementBalanceOrder.FieldFirst, b.order)
        assertTrue(b.focusField)
        assertEquals(listOf("Sync from your accounts", "Not marked as retirement"), b.sections.map { it.header })
        assertTrue(b.showSave)

        backend.setFamily(backend.data.memberFamily)
        val member = assertNotNull(vm.s.balance)
        assertTrue(member.sections.isEmpty())
        assertNull(member.helper)
    }

    @Test fun `ticking links at once and unticking the last account prefills the field with Undo`() = runVm {
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_401K, true))
        assertEquals(RetirementBalanceSource.Linked, person(PERSON_MATT).balanceSource)
        assertNotNull(vm.s.balance!!.total)
        assertFalse(vm.s.balance!!.showSave, "a linked balance has no Save")
        assertNull(vm.s.message, "a plain link says nothing")

        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_401K, false))
        assertEquals(RetirementBalanceSource.Typed, person(PERSON_MATT).balanceSource)
        // The field is back, prefilled with the synced total.
        assertEquals("612,400.12", (vm.s.sheet as RetirementSheetUi.Balance).text)
        val message = assertNotNull(vm.s.message)
        assertEquals(UiText.Plain("Matt's balance is typed in again."), message.text)
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.Undo(message.undo!!))
        assertEquals(listOf(ACCOUNT_401K), person(PERSON_MATT).accountIds)
    }

    @Test fun `ticking Kelly's account moves it, and when it was her last she's typed again, and Undo moves it back`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_IRA, true))
        assertEquals(listOf(ACCOUNT_401K, ACCOUNT_ROTH, ACCOUNT_IRA), person(PERSON_MATT).accountIds)
        assertEquals(RetirementBalanceSource.Typed, person(PERSON_KELLY).balanceSource)
        val message = assertNotNull(vm.s.message)
        assertEquals(UiText.Plain("IRA ••5521 moved to Matt. Kelly's balance is typed in again."), message.text)
        assertEquals(RetirementUndo(PERSON_KELLY, ACCOUNT_IRA), message.undo)

        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.Undo(message.undo!!))
        assertEquals(listOf(ACCOUNT_IRA), person(PERSON_KELLY).accountIds)
        assertNull(person(PERSON_KELLY).released, "her note is cleared")
        assertEquals(listOf(ACCOUNT_401K, ACCOUNT_ROTH), person(PERSON_MATT).accountIds)
    }

    @Test fun `a failed tick rolls back and says why`() = runVm {
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_ROTH, true))
        assertTrue(person(PERSON_MATT).accountIds.isEmpty())
        assertEquals(RetirementBalanceSource.Typed, person(PERSON_MATT).balanceSource)
        assertEquals(UiText.Plain(AppError.Offline.message), vm.s.message!!.text)
    }

    @Test fun `a failed Undo puts the tick back and says why`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_IRA, true))
        val undo = assertNotNull(vm.s.message).undo!!
        vm.onAction(RetirementAction.MessageShown)
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.Undo(undo))
        assertEquals(listOf(ACCOUNT_401K, ACCOUNT_ROTH, ACCOUNT_IRA), person(PERSON_MATT).accountIds, "the move stands")
        assertTrue(person(PERSON_KELLY).accountIds.isEmpty())
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.s.message!!.text)
        assertNull(vm.s.message!!.undo)
    }

    @Test fun `Undo after the person was deleted does nothing`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_IRA, true))
        val undo = assertNotNull(vm.s.message).undo!!
        vm.onAction(RetirementAction.MessageShown)
        backend.retirement.deletePerson(PERSON_KELLY)
        vm.onAction(RetirementAction.Undo(undo))
        assertEquals(listOf(ACCOUNT_401K, ACCOUNT_ROTH, ACCOUNT_IRA), person(PERSON_MATT).accountIds)
        assertNull(backend.retirement.person(PERSON_KELLY))
        assertNull(vm.s.message)
    }

    @Test fun `the wizard's notice shows here after it closes, with its Undo`() = runVm {
        val vm = vm()
        vm.onAction(RetirementAction.ShowNotice(RetirementLinkOutcome("IRA ••5521 moved to Kelly. Matt's balance is typed in again.", RetirementUndo(PERSON_MATT, ACCOUNT_IRA))))
        val message = assertNotNull(vm.s.message)
        assertEquals(UiText.Plain("IRA ••5521 moved to Kelly. Matt's balance is typed in again."), message.text)
        assertEquals(RetirementUndo(PERSON_MATT, ACCOUNT_IRA), message.undo)
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.ShowNotice(RetirementLinkOutcome(AppError.Offline.message, null)))
        assertEquals(UiText.Plain(AppError.Offline.message), vm.s.message!!.text)
        assertNull(vm.s.message!!.undo)
    }

    @Test fun `a refresh that fails after Fix says so`() = runVm {
        // Vanguard is a real connection here, so Fix's re-auth completes.
        val backend = FakeBackend(com.qualityspend.shared.fake.FakeQualitySpendData(includeRetirementExample = true))
        val plaid = PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main))
        backend.setRetirement(backend.data.retirementLinked)
        var failRefresh = false
        val repo = object : RetirementRepository by backend.retirement {
            override suspend fun refresh() = if (failRefresh) ApiResult.Err(AppError.Offline) else backend.retirement.refresh()
        }
        val vm = RetirementViewModel(repo, backend.clock, FakeHideBalances(false), backend.session, plaid, TimeZone.UTC).also { collect(it.state) }
        vm.onAction(RetirementAction.OpenBalance(PERSON_KELLY))
        vm.onAction(RetirementAction.FixConnection(ITEM_VANGUARD))
        vm.onAction(RetirementAction.PlaidLaunched)
        vm.onAction(RetirementAction.PlaidFinished(PlaidLinkOutcome.Success("public-sandbox", ITEM_VANGUARD, "Vanguard")))
        assertNotNull(vm.s.message, "Fixed")
        failRefresh = true
        vm.onAction(RetirementAction.MessageShown)
        assertEquals(UiText.Plain(AppError.Offline.readMessage), vm.s.message!!.text)
    }

    @Test fun `members can't tick, and get no Fix`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        backend.setFamily(backend.data.memberFamily)
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_KELLY))
        assertNull(vm.s.balance!!.paused!!.fixLabel)
        assertTrue(vm.s.balance!!.paused!!.body!!.endsWith("Ask Matt to fix it in Accounts."))
        vm.onAction(RetirementAction.ToggleAccount(ACCOUNT_IRA, false))
        assertEquals(listOf(ACCOUNT_IRA), person(PERSON_KELLY).accountIds)
        vm.onAction(RetirementAction.FixConnection(ITEM_VANGUARD))
        assertNull(vm.s.pendingPlaidLink)
    }

    @Test fun `paused for re-auth - Fix opens Plaid's update mode from here, and only here`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        val vm = vm()
        vm.onAction(RetirementAction.OpenBalance(PERSON_KELLY))
        val paused = assertNotNull(vm.s.balance!!.paused)
        assertTrue(paused.isReauth)
        assertEquals("Fix Vanguard", paused.fixLabel)
        assertEquals("Balance until it syncs again", vm.s.balance!!.fieldLabel)
        assertEquals("416,672.81", (vm.s.sheet as RetirementSheetUi.Balance).text, "prefilled, not focused")
        assertFalse(vm.s.balance!!.focusField)

        // A link token Accounts asked for doesn't open here.
        plaid.link()
        assertNull(vm.s.pendingPlaidLink)
        plaid.launched()
        plaid.finished(PlaidLinkOutcome.Exited(null))

        vm.onAction(RetirementAction.FixConnection(paused.itemId))
        assertEquals(ITEM_VANGUARD, assertNotNull(vm.s.pendingPlaidLink).fixItemId)
        vm.onAction(RetirementAction.PlaidLaunched)
        assertNull(vm.s.pendingPlaidLink)
        vm.onAction(RetirementAction.PlaidFinished(PlaidLinkOutcome.Exited(null)))
        assertNull(vm.s.message)
    }

    @Test fun `person card caption and settings suffix say how it syncs, never an amount`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        val vm = vm()
        val matt = vm.s.people.first { it.value.id == PERSON_MATT }.value
        assertEquals("Synced yesterday · 2 accounts", matt.caption!!.text)
        assertTrue(matt.card.balanceDescription.contains("synced yesterday from 2 accounts"))
        val kelly = vm.s.people.first { it.value.id == PERSON_KELLY }.value
        assertTrue(kelly.caption!!.isReauth)
        assertEquals("Vanguard needs re-auth", kelly.caption!!.text)

        vm.onAction(RetirementAction.OpenSettings(PERSON_MATT))
        val row = (vm.s.sheet as RetirementSheetUi.Settings).rows.first { it.field == RetirementField.Balance }
        assertEquals("$1,007,700.58 · synced yesterday", row.value)
    }

    @Test fun `Hide balances masks the card but keeps its caption, and the Balance sheet stays real`() = runVm {
        backend.setRetirement(backend.data.retirementLinked)
        val vm = RetirementViewModel(backend.retirement, backend.clock, FakeHideBalances(true), backend.session, plaid, TimeZone.UTC)
        collect(vm.state)
        val matt = vm.s.people.first { it.value.id == PERSON_MATT }
        assertTrue(matt.hidden)
        assertEquals("Synced yesterday · 2 accounts", matt.value.caption!!.text)
        assertFalse(matt.value.card.balanceDescription.contains("$"))
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        assertEquals("$1,007,700.58", vm.s.balance!!.total!!.amount)
    }
}
