package com.qualityspend.app.snapshots

import com.qualityspend.app.ui.designsystem.catalog.CatalogButtons
import com.qualityspend.app.ui.designsystem.catalog.CatalogChips
import com.qualityspend.app.ui.designsystem.catalog.CatalogFeedback
import com.qualityspend.app.ui.designsystem.catalog.CatalogInputs
import com.qualityspend.app.ui.designsystem.catalog.CatalogProgress
import com.qualityspend.app.ui.designsystem.catalog.CatalogRows
import com.qualityspend.app.ui.designsystem.catalog.CatalogSheet
import com.qualityspend.app.ui.designsystem.catalog.CatalogStates
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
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

    /** NavigationRow(amount): money before the chevron; under the subtitle at 1.5×. */
    @Test fun navigationRowAmount() {
        for (look in Look.entries) paparazzi.snap("ds_navigation_row_amount", look) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                com.qualityspend.app.ui.designsystem.catalog.CatalogAmountRows()
            }
        }
    }

    /** ExpandableNavigationRow's leading + supporting slots (the connected banks summary header). */
    @Test fun expandableSlots() {
        for (look in Look.entries) paparazzi.snap("ds_expandable_slots", look) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                com.qualityspend.app.ui.designsystem.catalog.CatalogExpandableSlots()
            }
        }
    }

    /** Group headings (groupHeading): one open, one collapsed, and a long title that wraps at 1.5× in a 280dp card. */
    @Test fun expandableGroupHeading() {
        for (look in Look.entries) paparazzi.snap("ds_expandable_group_heading", look) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                com.qualityspend.app.ui.designsystem.catalog.CatalogGroupHeadings(
                    androidx.compose.ui.Modifier.width(280.dp),
                )
            }
        }
    }

    /** ExpandableNavigationRow with a subtitle, nested under another (Accounts › Signed-in devices groups). */
    @Test fun expandableNested() {
        for (look in Look.entries) paparazzi.snap("ds_expandable_nested", look) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                com.qualityspend.app.ui.designsystem.components.QsListCard {
                    com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow(
                        "Signed-in devices", expanded = true, onToggle = {},
                        icon = com.qualityspend.app.ui.designsystem.icons.QsIcons.Devices, trailing = "8",
                    ) {
                        com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow(
                            "Web", expanded = false, onToggle = {}, subtitle = "4 browsers · active now",
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 48.dp, end = 12.dp),
                        ) {}
                        com.qualityspend.app.ui.designsystem.components.QsDivider(startIndent = 48.dp)
                        com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow(
                            "Android", expanded = true, onToggle = {}, subtitle = "2 devices · last active 12 days ago",
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 48.dp, end = 12.dp),
                        ) {}
                    }
                }
            }
        }
    }
}
