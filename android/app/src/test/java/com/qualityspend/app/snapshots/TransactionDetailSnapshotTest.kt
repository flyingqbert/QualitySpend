package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.detail.AllCategoriesSheet
import com.qualityspend.app.feature.detail.DetailLocal
import com.qualityspend.app.feature.detail.GoalPickerSheet
import com.qualityspend.app.feature.detail.MoneyLeftPrompt
import com.qualityspend.app.feature.detail.MoneyLeftSheet
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_COUCH
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaidFromGoal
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

    // Paid from savings: the paid row (Remove), the goal picker, and the Keep / Release sheet.
    @Test fun paidFromSavings() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("detail_costco_paid", look, TallPhone) {
                TransactionDetailScreen(previewDetailState("txn-costco", paidFrom = PaidFromGoal(GOAL_COUCH, "Couch", "e1", Money(21_263))), {}, {}, {})
            }
        }
    }

    @Test fun payFromSavingsRow() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("detail_costco_pay_row", look, TallPhone) { TransactionDetailScreen(previewDetailState("txn-costco"), {}, {}, {}) }
        }
    }

    @Test fun paidStillSaving() = paparazzi.snap("detail_costco_paid_saving", Look.Light, TallPhone) {
        TransactionDetailScreen(previewDetailState("txn-costco", paidFrom = PaidFromGoal(GOAL_COUCH, "Couch", "pending-1", Money(21_263))), {}, {}, {})
    }

    // A goal with less than the purchase says how much it covers.
    @Test fun goalPickerShort() {
        val data = com.qualityspend.shared.fake.FakeQualitySpendData()
        val goals = data.goals.map { if (it.id == GOAL_COUCH) it.copy(saved = Money(10_000)) else it }
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("detail_goal_picker_short", look) { SheetFrame { GoalPickerSheet(previewDetailState("txn-costco", data, goals = goals), {}, asSheet = false) } }
        }
    }

    @Test fun goalPickerSheet() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("detail_goal_picker", look) { SheetFrame { GoalPickerSheet(previewDetailState("txn-costco"), {}, asSheet = false) } }
        }
    }

    @Test fun moneyLeftSheet() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("detail_money_left", look) {
                SheetFrame { MoneyLeftSheet(MoneyLeftPrompt(GOAL_COUCH, "\$1,487.37 left in Couch", "Keep \$1,487.37 in Couch", "Take \$1,487.37 out"), {}, asSheet = false) }
            }
        }
    }

    @Test fun error() {
        for (look in Look.entries) paparazzi.snap("detail_error", look) {
            TransactionDetailScreen(TransactionDetailUiState(error = AppError.Offline.readMessage), {}, {}, {})
        }
    }
}
