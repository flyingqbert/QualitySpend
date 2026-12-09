package com.qualityspend.app.feature.categories

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_ENTERTAINMENT
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GROCERIES
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_SHOPPING
import com.qualityspend.shared.model.Money
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.qualityspend.shared.display.categoryOptions

class CategoriesViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun manage() = ManageCategoriesViewModel(backend.categories)

    @Test fun `picker options put the suggestion first`() {
        val opts = categoryOptions(backend.data.categories, selectedId = null, suggestedId = CAT_SHOPPING, includeUncategorized = true)
        assertEquals("Shopping", opts.first().name)
        assertTrue(opts.first().suggested)
        assertEquals("Uncategorized", opts.last().name)
        assertTrue(opts.last().selected)
    }

    @Test fun `form validation`() {
        val (f, input) = CategoryForm(name = " ", budgetText = "x").validate()
        assertNull(input)
        assertEquals(UiText.res(R.string.categories_error_name), f.nameError)
        assertEquals(UiText.res(R.string.categories_error_amount), f.budgetError)
        val (_, ok) = CategoryForm(name = "Pets", noBudget = true, rollover = true).validate()
        assertEquals(CategoryInput("Pets", null, rollover = false), ok)
        // A blank amount is track-only, not an error.
        val (blank, input2) = CategoryForm(name = "Gifts", budgetText = "  ", rollover = true).validate()
        assertNull(blank.budgetError)
        assertEquals(CategoryInput("Gifts", null, rollover = false), input2)
    }

    @Test fun `the form's Done saves only when the button would`() {
        assertFalse(CategoryForm().canSave) // blank name
        assertTrue(CategoryForm(name = "Pets", noBudget = true).canSave)
        assertTrue(CategoryForm(name = "Pets", budgetText = "50").canSave)
        assertFalse(CategoryForm(name = "Pets", budgetText = "x").canSave)
        // A server name error (duplicate) stands until the name changes.
        assertFalse(CategoryForm(name = "Groceries", noBudget = true, nameError = UiText.res(R.string.categories_error_name)).canSave)
    }

    @Test fun `manage maps captions`() = runVm {
        val vm = manage(); collect(vm.state)
        val g = vm.state.value.active.first()
        assertEquals("Groceries", g.name)
        assertEquals(UiText.res(R.string.categories_caption_rolls_over, "\$900"), g.caption)
    }

    @Test fun `rename duplicate shows under the name, rename ok saves`() = runVm {
        val vm = manage(); collect(vm.state)
        vm.onAction(ManageCategoriesAction.Edit(CAT_DINING))
        val form = assertNotNull(vm.state.value.editing).form
        vm.onAction(ManageCategoriesAction.EditForm(form.copy(name = "Groceries")))
        vm.onAction(ManageCategoriesAction.SaveEdit)
        assertNotNull(vm.state.value.editing?.form?.nameError)
        vm.onAction(ManageCategoriesAction.EditForm(form.copy(name = "Eating out", budgetText = "375")))
        vm.onAction(ManageCategoriesAction.SaveEdit)
        assertNull(vm.state.value.editing)
        val c = backend.categories.allCategories.value.value!!.first { it.id == CAT_DINING }
        assertEquals("Eating out", c.name)
        assertEquals(Money(37500), c.monthlyBudget)
    }

    @Test fun `archive is undoable, restore works`() = runVm {
        val vm = manage(); collect(vm.state)
        vm.onAction(ManageCategoriesAction.Edit(CAT_ENTERTAINMENT))
        vm.onAction(ManageCategoriesAction.ArchiveEditing)
        assertEquals(listOf("Entertainment"), vm.state.value.archived.map { it.name })
        val undo = assertNotNull(vm.state.value.message?.undo)
        vm.onAction(ManageCategoriesAction.Undo(undo))
        assertTrue(vm.state.value.archived.isEmpty())
    }

    @Test fun `merge asks for a target then confirms`() = runVm {
        val vm = manage(); collect(vm.state)
        vm.onAction(ManageCategoriesAction.Edit(CAT_DINING))
        vm.onAction(ManageCategoriesAction.StartMerge)
        val picker = assertNotNull(vm.state.value.mergePicker)
        assertTrue(picker.options.none { it.id == CAT_DINING })
        vm.onAction(ManageCategoriesAction.PickMergeTarget(CAT_GROCERIES))
        assertEquals("Groceries", vm.state.value.confirmMerge?.targetName)
        vm.onAction(ManageCategoriesAction.ConfirmMerge)
        assertTrue(vm.state.value.active.none { it.id == CAT_DINING })
        assertEquals(CAT_GROCERIES, (backend.transactions.get("txn-chipotle") as ApiResult.Ok).value.categoryId)
    }

    @Test fun `reorder moves a category`() = runVm {
        val vm = manage(); collect(vm.state)
        vm.onAction(ManageCategoriesAction.Move(CAT_DINING, -1))
        assertEquals(listOf("Dining out", "Groceries"), vm.state.value.active.take(2).map { it.name })
    }

    @Test fun `reorder with an archived category keeps it archived and last`() = runVm {
        val vm = manage(); collect(vm.state)
        vm.onAction(ManageCategoriesAction.Edit(CAT_ENTERTAINMENT))
        vm.onAction(ManageCategoriesAction.ArchiveEditing)
        vm.onAction(ManageCategoriesAction.Move(CAT_DINING, -1))
        assertEquals(listOf("Dining out", "Groceries"), vm.state.value.active.take(2).map { it.name })
        assertEquals(listOf("Entertainment"), vm.state.value.archived.map { it.name })
        val all = backend.categories.allCategories.value.value!!
        assertEquals(CAT_ENTERTAINMENT, all.maxBy { it.position }.id)
        assertEquals(all.indices.toList(), all.map { it.position }.sorted())
    }

    @Test fun `new category screen creates and assigns`() = runVm {
        val vm = NewCategoryViewModel(SavedStateHandle(mapOf("assignToTransactionId" to "txn-amazon")), backend.categories, backend.transactions)
        assertEquals("Amazon", vm.state.value.assignToMerchant)
        vm.onAction(NewCategoryAction.Edit(CategoryForm(name = "Online", budgetText = "100", rollover = true)))
        vm.onAction(NewCategoryAction.Save)
        assertTrue(vm.state.value.done)
        val c = backend.categories.categories.value.value!!.first { it.name == "Online" }
        assertEquals(Money(10000), c.monthlyBudget)
        assertTrue(c.rollover)
        assertEquals(c.id, (backend.transactions.get("txn-amazon") as ApiResult.Ok).value.categoryId)
    }
}
