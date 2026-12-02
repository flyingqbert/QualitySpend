package com.qualityspend.app.snapshots

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.qualityspend.app.feature.bills.BillsContent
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

    /** Phone, with an amount typed in while paying: Remove amount under Save. */
    @Test fun typedSheet() = paparazzi.snap("bills_typed_sheet") {
        val s = previewBillsState(sheetFor = "bill-phone").sheet!!
        SheetFrame { BillSheet(s.copy(typed = true), {}, asSheet = false) }
    }

    /** Electric's labeled transaction has posted: a note instead of the amount field. */
    @Test fun postedSheet() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) paparazzi.snap("bills_posted_sheet", look) {
            SheetFrame { BillSheet(previewBillsState(sheetFor = "bill-electric").sheet!!, {}, asSheet = false) }
        }
    }

    /** Withholding: the amount for this month (carries to the next), no label. */
    @Test fun withholdingSheet() {
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("bills_withholding_sheet", look) {
            SheetFrame { BillSheet(previewBillsState(sheetFor = "bill-mortgage").sheet!!, {}, asSheet = false) }
        }
    }

    /** The bottom of Bills: withholding, the "Balance before" field and the month's math. */
    @Test fun balance() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) paparazzi.snap("bills_balance", look) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                BillsContent(previewBillsState().copy(bills = emptyList()), {})
            }
        }
    }

    /** A past month, locked: the lock on Withholding, no "Balance before" field; the math stays. */
    @Test fun locked() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) paparazzi.snap("bills_locked", look) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                BillsContent(previewBillsState(locked = true).copy(bills = emptyList()), {})
            }
        }
    }

    /** A past month, unlocked: the open lock, and the field is back. */
    @Test fun unlocked() = paparazzi.snap("bills_unlocked") {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
            BillsContent(previewBillsState(locked = false).copy(bills = emptyList()), {})
        }
    }

    /** A locked month's withholding sheet: just the chart, no amount field. */
    @Test fun lockedWithholdingSheet() = paparazzi.snap("bills_withholding_sheet_locked") {
        SheetFrame { BillSheet(previewBillsState(sheetFor = "bill-mortgage", locked = true).sheet!!, {}, asSheet = false) }
    }

    @Test fun labelPicker() = paparazzi.snap("bills_label_picker") {
        BillsSheets(previewBillsState(sheetFor = "bill-electric", picker = true)) {}
    }
}
