package com.qualityspend.app.snapshots

import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.split.SplitCategorySheet
import com.qualityspend.app.feature.split.SplitScreen
import com.qualityspend.app.feature.split.previewSplitState
import org.junit.Rule
import org.junit.Test

/** m-split: the brief's Target $64.19 split. */
class SplitSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun target() {
        for (look in Look.entries) paparazzi.snap("split_target", look) { SplitScreen(previewSplitState(), {}, {}) }
    }

    @Test fun overAllocated() = paparazzi.snap("split_over") {
        SplitScreen(
            previewSplitState { d -> d.copy(lines = d.lines.mapIndexed { i, l -> if (i == 0) l.copy(amountText = "40.00") else l }) }
                .copy(error = UiText.Plain("Split lines add up to \$65.99 but the transaction is \$64.19")),
            {}, {},
        )
    }

    @Test fun newSplitNeedsCategory() = paparazzi.snap("split_new_chipotle") {
        SplitScreen(
            previewSplitState("txn-chipotle") { d ->
                d.copy(lines = d.lines.mapIndexed { i, l -> if (i == 0) l.copy(amountText = "15.00") else l.copy(amountText = "8.85", categoryError = true) })
            }.copy(error = UiText.res(R.string.split_error_category)),
            {}, {},
        )
    }

    @Test fun categorySheet() = paparazzi.snap("split_category_sheet") {
        SheetFrame { SplitCategorySheet(previewSplitState { it.copy(pickerFor = 1) }, {}, asSheet = false) }
    }
}
