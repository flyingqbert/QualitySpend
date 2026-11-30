package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.detail.AllCategoriesSheet
import com.qualityspend.app.feature.detail.DetailLocal
import com.qualityspend.app.feature.detail.NewCategorySheet
import com.qualityspend.app.feature.detail.NewLabelSheet
import com.qualityspend.app.feature.detail.TransactionDetailScreen
import com.qualityspend.app.feature.detail.TransactionDetailUiState
import com.qualityspend.app.feature.detail.previewDetailState
import com.qualityspend.shared.core.AppError
import org.junit.Rule
import org.junit.Test

/** m-txn-detail: tap a category to file it, Mark reviewed auto-advances, "Always categorize", labels, split, note. */
class TransactionDetailSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun chipotle() {
        for (look in Look.entries) paparazzi.snap("detail_chipotle", look) { TransactionDetailScreen(previewDetailState(), {}, {}, {}) }
    }

    @Test fun chipotleWithRuleChecked() = paparazzi.snap("detail_chipotle_rule") {
        TransactionDetailScreen(previewDetailState(local = DetailLocal(alwaysRule = true, noteDraft = "Lunch with Sam")), {}, {}, {})
    }

    @Test fun amazonUncategorized() = paparazzi.snap("detail_amazon") { TransactionDetailScreen(previewDetailState("txn-amazon"), {}, {}, {}) }

    @Test fun targetSplit() = paparazzi.snap("detail_target_split") { TransactionDetailScreen(previewDetailState("txn-target"), {}, {}, {}) }

    @Test fun pendingReviewed() = paparazzi.snap("detail_cub_pending") { TransactionDetailScreen(previewDetailState("txn-cub"), {}, {}, {}) }

    @Test fun newCategorySheet() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("detail_new_category", look) {
                SheetFrame { NewCategorySheet(previewDetailState("txn-amazon", local = DetailLocal(newCategory = CategoryForm(name = "Online", budgetText = "100"))), {}, asSheet = false) }
            }
        }
    }

    @Test fun allCategoriesSheet() = paparazzi.snap("detail_all_categories") {
        SheetFrame { AllCategoriesSheet(previewDetailState("txn-amazon"), {}, asSheet = false) }
    }

    @Test fun newLabelSheet() = paparazzi.snap("detail_new_label") { SheetFrame { NewLabelSheet("Date night", {}, asSheet = false) } }

    @Test fun error() = paparazzi.snap("detail_error") {
        TransactionDetailScreen(TransactionDetailUiState(error = AppError.Offline.readMessage), {}, {}, {})
    }
}
