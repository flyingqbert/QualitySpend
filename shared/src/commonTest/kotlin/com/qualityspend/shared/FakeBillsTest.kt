package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.getOrNull
import com.qualityspend.shared.display.labelChoices
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeBills
import com.qualityspend.shared.fake.FakeBillsServer
import com.qualityspend.shared.model.BillKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The fakes the apps' previews and view model tests use for Bills. */
class FakeBillsTest {
    private val nov = FakeBills.month

    @Test fun `the sample is November as before and later months are empty`() = runTest {
        val bills = FakeBackend().bills
        val month = bills.refresh(nov).getOrNull()!!
        assertEquals(FakeBills.november.cards, month.cards)
        assertEquals(listOf(FakeBills.november.billsTotal, FakeBills.november.left), listOf(month.billsTotal, month.left))
        assertEquals(emptyList(), month.suggestions)
        assertEquals(emptyList(), bills.refresh(YearMonth(2027, 6)).getOrNull()!!.cards)
        assertEquals(FakeBills.history("bill-phone", nov), bills.history("bill-phone", nov).getOrNull()!!.points)
    }

    @Test fun `a first visit adds a suggestion and makes its label`() = runTest {
        val backend = FakeBackend().apply { billsServer = FakeBillsServer(); setSeenGuides(emptyList()) }
        val bills = backend.bills
        assertEquals(8, bills.refresh(nov).getOrNull()!!.suggestions.size)
        val gate = CompletableDeferred<Unit>()
        backend.billsServer.gate = gate
        val card = bills.newCard(nov, BillKind.Bill, "Electricity", suggestionKey = "electricity")
        val add = async(start = CoroutineStart.UNDISPATCHED) { bills.add(card) }
        assertTrue(bills.month(nov).value.value!!.cards.single().pending)
        gate.complete(Unit)
        val added = add.await().getOrNull()!!
        val choice = bills.month(nov).value.value!!.labelChoices(added.typeId, "Electricity", backend.labelsRepo.labels.value.value!!).suggested!!
        bills.createLabel(added.typeId, choice.name, nov)
        assertTrue(backend.labelsRepo.labels.value.value!!.any { it.name == "Bill: Electricity" })
        assertEquals("Bill: Electricity", bills.month(nov).value.value!!.cards.single().labelName)
        assertEquals(1, backend.billsServer.calls.count { it.startsWith("POST") })
        bills.markWalkthroughSeen()
        assertEquals(listOf("bills"), backend.session.me.value.value!!.seenGuides)
        // A failure rolls back.
        backend.failNext = AppError.DuplicateName("Taken.")
        assertIs<ApiResult.Err>(bills.remove(added.typeId, nov))
        assertEquals(1, bills.month(nov).value.value!!.cards.size)
    }
}
