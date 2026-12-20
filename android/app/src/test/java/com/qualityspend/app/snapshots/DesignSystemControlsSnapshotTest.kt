package com.qualityspend.app.snapshots

import androidx.compose.runtime.Composable
import com.qualityspend.app.ui.designsystem.catalog.CatalogCharts
import com.qualityspend.app.ui.designsystem.catalog.CatalogFamily
import com.qualityspend.app.ui.designsystem.catalog.CatalogMonthAmounts
import com.qualityspend.app.ui.designsystem.catalog.CatalogMonthPicker
import com.qualityspend.app.ui.designsystem.catalog.CatalogMonthPickerSheet
import com.qualityspend.app.ui.designsystem.catalog.CatalogPrivacy
import com.qualityspend.app.ui.designsystem.catalog.CatalogSetup
import com.qualityspend.app.ui.designsystem.catalog.CatalogSliders
import com.qualityspend.app.ui.designsystem.catalog.CatalogStepper
import org.junit.Rule
import org.junit.Test

/** QsSlider, MonthGridPicker (inline and in its sheet), the person colors, QsStepper, the confirm dialog, role chips, the invite QR and Hide balances controls: light, dark and 150% font. */
class DesignSystemControlsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private fun allLooks(name: String, content: @Composable () -> Unit) {
        Look.entries.forEach { paparazzi.snap(name, it, content) }
    }

    @Test fun sliders() = allLooks("ds_sliders") { CatalogSliders() }
    @Test fun monthPicker() = allLooks("ds_month_picker") { CatalogMonthPicker() }
    @Test fun monthPickerSheet() = allLooks("ds_month_picker_sheet") { CatalogMonthPickerSheet() }
    @Test fun monthAmounts() = allLooks("ds_month_amounts") { CatalogMonthAmounts() }
    @Test fun stepper() = allLooks("ds_stepper") { CatalogStepper() }
    @Test fun setup() = allLooks("ds_setup") { CatalogSetup() }
    @Test fun family() = allLooks("ds_family") { CatalogFamily() }
    /** Hide balances: the switch with an icon and PeekButton (Eye / EyeOff). */
    @Test fun privacy() = allLooks("ds_privacy") { CatalogPrivacy() }
    /** BalanceAreaChart (one accent series, labels shown and hidden), its key, and the month grid's example hint. */
    @Test fun charts() = allLooks("ds_charts") { CatalogCharts() }
}
