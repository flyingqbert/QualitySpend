package com.qualityspend.app.feature.detail

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GROCERIES
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_SHOPPING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.LABEL_REIMBURSABLE
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransactionDetailViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(id: String = "txn-chipotle") = TransactionDetailViewModel(
        SavedStateHandle(mapOf("id" to id, "fromReview" to true)),
        backend.transactions, backend.categories, backend.labelsRepo, backend.rulesRepo, backend.budgets, backend.connectionsRepo,
    )
    private suspend fun txn(id: String) = (backend.transactions.get(id) as com.qualityspend.shared.core.ApiResult.Ok).value

    @Test fun `maps Chipotle like m-txn-detail`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals("Chipotle", s.merchant)
        assertEquals("\$23.85", s.amount)
        assertEquals("Fri, Nov 27 · BCU Visa Signature ••4417", s.meta)
        assertTrue(s.needsReview)
        assertEquals(UiText.res(R.string.detail_source_plaid), s.categorySource)
        // Suggested first, and it's the selected one.
        assertEquals("Dining out", s.categoryOptions.first().name)
        assertTrue(s.categoryOptions.first().suggested && s.categoryOptions.first().selected)
        assertEquals("Dining out is over by \$39.40 this month", s.overBudgetNote)
        assertEquals(UiText.res(R.string.detail_rule, "Chipotle", "Dining out"), s.ruleText)
        assertEquals(5, s.remainingAfter)
    }

    @Test fun `tapping a category files it and stays until mark reviewed`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionDetailAction.PickCategory(CAT_GROCERIES))
        var s = vm.state.value
        assertEquals("Chipotle", s.merchant) // no auto-advance
        assertTrue(s.needsReview)
        assertEquals(5, s.remainingAfter)
        assertEquals(UiText.res(R.string.detail_filed, "Chipotle", "Groceries"), s.message?.text)
        assertEquals(CAT_GROCERIES, txn("txn-chipotle").categoryId)
        assertTrue(txn("txn-chipotle").needsReview)

        vm.onAction(TransactionDetailAction.MessageShown)
        vm.onAction(TransactionDetailAction.MarkReviewed)
        s = vm.state.value
        assertEquals("Amazon", s.merchant) // next in the queue, same screen
        assertEquals(4, s.remainingAfter)
        assertEquals(CAT_GROCERIES, txn("txn-chipotle").categoryId)
        assertFalse(txn("txn-chipotle").needsReview)
    }

    @Test fun `mark reviewed keeps the suggestion and can add a rule`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionDetailAction.SetAlwaysRule(true))
        vm.onAction(TransactionDetailAction.MarkReviewed)
        assertEquals("Amazon", vm.state.value.merchant)
        assertFalse(vm.state.value.alwaysRule) // per-item
        assertEquals(UiText.res(R.string.detail_reviewed_rule, "Chipotle"), vm.state.value.message?.text)
        val rule = backend.rulesRepo.rules.value.value!!.last()
        assertEquals(RuleField.Merchant, rule.field)
        assertEquals(RuleOp.Is, rule.op)
        assertEquals("Chipotle", rule.value)
        assertEquals(CAT_DINING, rule.categoryId)
        assertFalse(txn("txn-chipotle").needsReview)
    }

    @Test fun `undo puts it back and reopens it`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionDetailAction.PickCategory(CAT_SHOPPING))
        val token = assertNotNull(vm.state.value.message?.undo)
        vm.onAction(TransactionDetailAction.MessageShown)
        vm.onAction(TransactionDetailAction.Undo(token))
        val s = vm.state.value
        assertEquals("Chipotle", s.merchant)
        assertTrue(s.needsReview)
        assertEquals(CAT_DINING, txn("txn-chipotle").categoryId)
        assertEquals(com.qualityspend.shared.model.CategorySource.Plaid, txn("txn-chipotle").categorySource) // restored exactly
        assertEquals(6, backend.transactions.reviewQueue.value.count)
    }

    @Test fun `the last item finishes the queue`() = runVm {
        // Review everything but Barnes & Noble first.
        backend.transactions.reviewQueue.value.items.filter { it.id != "txn-barnes" }.forEach { backend.transactions.markReviewed(it.id) }
        val vm = vm("txn-barnes"); collect(vm.state)
        assertEquals(0, vm.state.value.remainingAfter)
        vm.onAction(TransactionDetailAction.MarkReviewed)
        assertTrue(vm.state.value.finished)
        assertNull(vm.state.value.message?.undo) // the screen is closing; no dead Undo
    }

    @Test fun `failed categorize rolls back and stays on the item`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.failNext = AppError.Offline
        vm.onAction(TransactionDetailAction.PickCategory(CAT_GROCERIES))
        assertEquals("Chipotle", vm.state.value.merchant)
        assertTrue(vm.state.value.needsReview)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.state.value.message?.text)
    }

    @Test fun `new category while categorizing creates it and files the transaction without advancing`() = runVm {
        val vm = vm("txn-amazon"); collect(vm.state)
        vm.onAction(TransactionDetailAction.OpenNewCategory)
        vm.onAction(TransactionDetailAction.EditNewCategory(CategoryForm(name = "Gifts", noBudget = true)))
        vm.onAction(TransactionDetailAction.SaveNewCategory)
        assertNull(vm.state.value.newCategory)
        val gifts = backend.categories.categories.value.value!!.first { it.name == "Gifts" }
        assertEquals(null, gifts.monthlyBudget)
        assertEquals(gifts.id, txn("txn-amazon").categoryId)
        assertEquals(UiText.res(R.string.detail_filed, "Amazon", "Gifts"), vm.state.value.message?.text)
        assertEquals("Amazon", vm.state.value.merchant)
        assertTrue(txn("txn-amazon").needsReview)
    }

    @Test fun `duplicate new category name shows under the field`() = runVm {
        val vm = vm("txn-amazon"); collect(vm.state)
        vm.onAction(TransactionDetailAction.OpenNewCategory)
        vm.onAction(TransactionDetailAction.EditNewCategory(CategoryForm(name = "groceries", budgetText = "10")))
        vm.onAction(TransactionDetailAction.SaveNewCategory)
        assertNotNull(vm.state.value.newCategory?.nameError)
        assertEquals("Amazon", vm.state.value.merchant)
    }

    @Test fun `reviewed transactions change category without advancing`() = runVm {
        val vm = vm("txn-costco"); collect(vm.state)
        assertFalse(vm.state.value.needsReview)
        vm.onAction(TransactionDetailAction.PickCategory(CAT_SHOPPING))
        assertEquals("Costco", vm.state.value.merchant)
        assertEquals(CAT_SHOPPING, txn("txn-costco").categoryId)
    }

    @Test fun `labels toggle and new labels attach`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionDetailAction.ToggleLabel(LABEL_REIMBURSABLE))
        assertTrue(vm.state.value.labels.first { it.id == LABEL_REIMBURSABLE }.checked)
        vm.onAction(TransactionDetailAction.OpenNewLabel)
        vm.onAction(TransactionDetailAction.NewLabelText("Date night"))
        vm.onAction(TransactionDetailAction.SaveNewLabel)
        assertNull(vm.state.value.newLabel)
        assertTrue(vm.state.value.labels.any { it.name == "Date night" && it.checked })
    }

    @Test fun `note saves after typing stops`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionDetailAction.NoteChanged("Lunch with Sam"))
        assertEquals(null, txn("txn-chipotle").note)
        advanceTimeBy(900)
        assertEquals("Lunch with Sam", txn("txn-chipotle").note)
    }

    @Test fun `split transactions show their lines instead of the picker`() = runVm {
        val vm = vm("txn-target"); collect(vm.state)
        assertEquals(listOf("Household" to "\$38.20", "Kids & school" to "\$25.99"), vm.state.value.splitLines)
        assertNull(vm.state.value.ruleText)
    }
}
