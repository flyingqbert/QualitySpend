package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.categories.EditCategorySheet
import com.qualityspend.app.feature.categories.EditCategoryState
import com.qualityspend.app.feature.categories.ManageCategoriesScreen
import com.qualityspend.app.feature.categories.MergePickerSheet
import com.qualityspend.app.feature.categories.MergePickerState
import com.qualityspend.app.feature.categories.ExistingCategory
import com.qualityspend.app.feature.categories.NewCategoryScreen
import com.qualityspend.app.feature.categories.NewCategoryUiState
import com.qualityspend.app.feature.categories.categoryOptions
import com.qualityspend.app.feature.categories.previewManageCategoriesState
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.junit.Rule
import org.junit.Test

/** New screens (no wireframe): Manage categories, Edit category, Merge into…, New category. */
class CategoriesSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()

    @Test fun manage() {
        for (look in Look.entries) paparazzi.snap("categories_manage", look) { ManageCategoriesScreen(previewManageCategoriesState(), {}, {}, {}) }
    }

    @Test fun reorder() = paparazzi.snap("categories_reorder") {
        ManageCategoriesScreen(previewManageCategoriesState().copy(reordering = true), {}, {}, {})
    }

    @Test fun editSheet() {
        for (look in listOf(Look.Light, Look.Dark)) {
            paparazzi.snap("categories_edit_sheet", look) {
                SheetFrame { EditCategorySheet(EditCategoryState(data.dining.id, data.dining.name, CategoryForm.from(data.dining)), {}, asSheet = false) }
            }
        }
    }

    @Test fun mergePicker() = paparazzi.snap("categories_merge_sheet") {
        val opts = categoryOptions(data.categories, selectedId = null).filter { it.id != data.dining.id }
        SheetFrame { MergePickerSheet(MergePickerState(data.dining.id, data.dining.name, opts), {}, asSheet = false) }
    }

    @Test fun newCategory() {
        for (look in Look.entries) {
            paparazzi.snap("category_new", look) { NewCategoryScreen(NewCategoryUiState(CategoryForm(name = "Pets", budgetText = "75", rollover = true)), {}, {}) }
        }
    }

    @Test fun newCategoryTrackOnlyWithError() = paparazzi.snap("category_new_track_only") {
        NewCategoryScreen(
            NewCategoryUiState(CategoryForm(
                name = "Groceries",
                noBudget = true,
                nameError = UiText.Plain("You already have a category called Groceries."),
                existing = data.categories.first { it.name == "Groceries" }.let { ExistingCategory(it.id, it.name) },
            ), assignToMerchant = "Amazon"),
            {}, {},
        )
    }
}
