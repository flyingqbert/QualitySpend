package com.qualityspend.app.snapshots

import com.qualityspend.app.ui.designsystem.catalog.CatalogButtons
import com.qualityspend.app.ui.designsystem.catalog.CatalogChips
import com.qualityspend.app.ui.designsystem.catalog.CatalogFeedback
import com.qualityspend.app.ui.designsystem.catalog.CatalogInputs
import com.qualityspend.app.ui.designsystem.catalog.CatalogProgress
import com.qualityspend.app.ui.designsystem.catalog.CatalogRows
import com.qualityspend.app.ui.designsystem.catalog.CatalogSheet
import com.qualityspend.app.ui.designsystem.catalog.CatalogStates
import org.junit.Rule
import org.junit.Test

/** The design-system catalog, light and dark. */
class DesignSystemSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private fun both(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        paparazzi.snap(name, Look.Light, content)
        paparazzi.snap(name, Look.Dark, content)
    }

    @Test fun buttons() = both("ds_buttons") { CatalogButtons() }
    @Test fun chips() = both("ds_chips") { CatalogChips() }
    @Test fun rows() = both("ds_rows") { CatalogRows() }
    @Test fun progress() = both("ds_progress") { CatalogProgress() }
    @Test fun inputs() = both("ds_inputs") { CatalogInputs() }
    @Test fun states() = both("ds_states") { CatalogStates() }
    @Test fun sheet() = both("ds_sheet") { CatalogSheet() }
    @Test fun feedback() = both("ds_feedback") { CatalogFeedback() }
    @Test fun rowsLargeFont() = paparazzi.snap("ds_rows", Look.LargeFont) { CatalogRows() }
    @Test fun chipsLargeFont() = paparazzi.snap("ds_chips", Look.LargeFont) { CatalogChips() }
}
