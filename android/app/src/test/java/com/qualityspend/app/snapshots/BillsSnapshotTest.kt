package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.bills.BillSheet
import com.qualityspend.app.feature.bills.BillsSheets
import com.qualityspend.app.feature.bills.previewBillsState
import com.qualityspend.app.feature.budgets.BudgetsScreen
import com.qualityspend.app.feature.budgets.BudgetsView
import com.qualityspend.app.feature.budgets.previewBudgetsState
import org.junit.Rule
import org.junit.Test

/** Budgets › Bills: the cards, a card's 12-month sheet, the label picker. */
class BillsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun bills() {
        for (look in Look.entries) paparazzi.snap("bills", look) {
            BudgetsScreen(previewBudgetsState().copy(view = BudgetsView.Bills), {}, {}, {}, {}, bills = previewBillsState())
        }
    }

    /** Phone: the payee change from Verizon to AT&T is marked; April has no amount (dashed). */
    @Test fun sheet() {
        for (look in Look.entries) paparazzi.snap("bills_sheet", look) {
            SheetFrame { BillSheet(previewBillsState(sheetFor = "bill-phone").sheet!!, {}, asSheet = false) }
        }
    }

    @Test fun labelPicker() = paparazzi.snap("bills_label_picker") {
        BillsSheets(previewBillsState(sheetFor = "bill-electric", picker = true)) {}
    }
}
