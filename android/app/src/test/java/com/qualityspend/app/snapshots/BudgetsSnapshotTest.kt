package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.budgets.ColorsInfoSheet
import com.qualityspend.app.feature.budgets.BudgetEditScreen
import com.qualityspend.app.feature.budgets.BudgetsScreen
import com.qualityspend.app.feature.budgets.BudgetsUiState
import com.qualityspend.app.feature.budgets.previewBudgetEditState
import com.qualityspend.app.feature.budgets.previewBudgetsState
import com.qualityspend.app.feature.goals.previewGoalsState
import org.junit.Rule
import org.junit.Test

/** m-budgets + m-budget-edit. */
class BudgetsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun budgets() {
        for (look in Look.entries) paparazzi.snap("budgets", look) { BudgetsScreen(previewBudgetsState(), {}, {}, {}, {}, goals = previewGoalsState()) }
    }

    /** Budgets › Saving: the set-aside summary, then the goals (no month switcher). */
    @Test fun saving() {
        for (look in Look.entries) paparazzi.snap("budgets_saving", look) {
            BudgetsScreen(previewBudgetsState().copy(view = com.qualityspend.app.feature.budgets.BudgetsView.Saving), {}, {}, {}, {}, goals = previewGoalsState())
        }
    }

    /** The chart card's info button: why colors stay put. */
    @Test fun colorsInfo() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) paparazzi.snap("budgets_colors_info", look) { SheetFrame { ColorsInfoSheet({}, asSheet = false) } }
    }

    @Test fun loading() = paparazzi.snap("budgets_loading") {
        BudgetsScreen(BudgetsUiState(monthTitle = "November 2026", prevTitle = "October 2026", nextTitle = "December 2026", loading = true), {}, {}, {}, {})
    }

    @Test fun edit() {
        for (look in Look.entries) paparazzi.snap("budget_edit", look) { BudgetEditScreen(previewBudgetEditState(), {}, {}) }
    }

    @Test fun editWithError() = paparazzi.snap("budget_edit_error") {
        val s = previewBudgetEditState()
        BudgetEditScreen(s.copy(rows = s.rows.mapIndexed { i, r -> if (i == 1) r.copy(amountText = "35O", error = true) else if (i == 2) r.copy(amountText = "") else r }), {}, {})
    }
}
