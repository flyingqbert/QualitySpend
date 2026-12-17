package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.catalog.CatalogCheckboxAmountRows
import org.junit.Rule
import org.junit.Test

/** QsCheckboxRow with an amount in a list card (Retirement's Balance sheet): checked, unchecked, read-only. */
class DesignSystemCheckboxSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun checkboxAmountRows() {
        for (look in Look.entries) paparazzi.snap("ds_checkbox_row_amount", look) {
            Box(Modifier.padding(16.dp)) { CatalogCheckboxAmountRows() }
        }
    }
}
