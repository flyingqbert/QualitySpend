package com.qualityspend.app.snapshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import com.qualityspend.app.feature.retirement.RetirementDeleteDialog
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.overview.RetirementCard
import com.qualityspend.app.feature.overview.retirementCard
import com.qualityspend.app.feature.retirement.RetirementDock
import com.qualityspend.app.feature.retirement.RetirementLocal
import com.qualityspend.app.feature.retirement.RetirementPeek
import com.qualityspend.app.feature.retirement.RetirementScreen
import com.qualityspend.app.feature.retirement.RetirementSheet
import com.qualityspend.app.feature.retirement.RetirementSheetContent
import com.qualityspend.app.feature.retirement.RetirementUiState
import com.qualityspend.app.feature.retirement.retirementUiState
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/**
 * Hide balances on Retirement and the Overview Retirement card: everything masked with an Eye per group (chart, each
 * person, Together, dock), one person peeked (EyeOff), the table, person settings, the dock masked and peeked (incl. the
 * 1.5× dock with Returns open), and the Overview card masked and peeked.
 */
class RetirementHiddenSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val today = YearMonth(2026, 12)

    private fun state(local: RetirementLocal = RetirementLocal(), peeking: RetirementPeek? = null): RetirementUiState =
        retirementUiState(Loadable(data.retirement), today, TimeZone.UTC, local, hideBalances = true, peeking = peeking)

    private fun screen(name: String, s: RetirementUiState) = Look.entries.forEach { look ->
        paparazzi.snap(name, look) { RetirementScreen(s, onBack = {}, onAction = {}, sheetsInline = true) }
    }

    @Test fun twoPeopleHidden() = screen("retirement_two_people_hidden", state())

    /** Matt's card peeked: his real amounts and EyeOff; the chart, Kelly, Together and the dock stay masked. */
    @Test fun twoPeopleHiddenPeek() = screen("retirement_two_people_hidden_peek", state(peeking = RetirementPeek.Person(PERSON_MATT)))

    /** The whole scroll with "Show as table": Year stays, every amount cell is masked. */
    @Test fun tableHidden() {
        val s = state(RetirementLocal(showTable = true))
        Look.entries.forEach { look ->
            paparazzi.snap("retirement_table_hidden", look, TallPhone) { RetirementScreen(s, onBack = {}, onAction = {}, sheetsInline = true) }
        }
    }

    /** The chart card's Eye peeked: its readout and every table cell are real (the table is in the chart's group). */
    @Test fun tableHiddenPeek() {
        val s = state(RetirementLocal(showTable = true), peeking = RetirementPeek.Chart)
        Look.entries.forEach { look ->
            paparazzi.snap("retirement_table_hidden_peek", look, TallPhone) { RetirementScreen(s, onBack = {}, onAction = {}, sheetsInline = true) }
        }
    }

    /** Delete person while hidden: the income it would drop to is masked (no Eye; reaching Delete isn't a reveal). */
    @Test fun deleteDialogHidden() {
        val d = state(RetirementLocal(sheet = RetirementSheet.Settings(PERSON_MATT), confirmDeleteId = PERSON_MATT)).confirmDelete!!
        Look.entries.forEach { look ->
            paparazzi.snap("retirement_delete_dialog_hidden", look) {
                Box(Modifier.fillMaxSize().background(QsTheme.colors.scrim).padding(24.dp), contentAlignment = Alignment.Center) {
                    RetirementDeleteDialog(d, {}, inline = true)
                }
            }
        }
    }

    /** Person settings: Balance today and the salary in Pay are masked (no Eye: the card's peek reveals them). */
    @Test fun settingsSheetHidden() {
        val sheet = state(RetirementLocal(sheet = RetirementSheet.Settings(PERSON_KELLY))).sheet!!
        Look.entries.forEach { look ->
            paparazzi.snap("retirement_settings_sheet_hidden", look) { SheetFrame { RetirementSheetContent(sheet, {}, asSheet = false) } }
        }
    }

    /** The dock masked (Eye at the end of the tax line) over the same dock peeked (EyeOff, real amounts). */
    @Test fun dockHidden() {
        val masked = state().dock!!
        val peeked = state(peeking = RetirementPeek.Dock).dock!!
        Look.entries.forEach { look ->
            paparazzi.snap("retirement_dock_hidden", look) {
                Column(Modifier.fillMaxSize().background(QsTheme.colors.ground), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    RetirementDock(masked, expanded = false, onAction = {})
                    RetirementDock(peeked, expanded = false, onAction = {})
                }
            }
        }
    }

    /** 1.5×: the collapsed dock with Returns open and the Eye on the tax line; the dock doesn't grow. */
    @Test fun returnsExpandedHidden() = paparazzi.snap("retirement_returns_expanded_hidden", Look.LargeFont) {
        RetirementScreen(state(RetirementLocal(returnsExpanded = true)), onBack = {}, onAction = {}, sheetsInline = true)
    }

    /** Overview: the card masked (Eye on the balance line) over the same card peeked. */
    @Test fun overviewRetirementHidden() {
        val masked = retirementCard(data.retirement, data.today, hideBalances = true)!!
        val peeked = retirementCard(data.retirement, data.today, hideBalances = true, peeking = true)!!
        Look.entries.forEach { look ->
            paparazzi.snap("overview_retirement_hidden", look) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RetirementCard(masked, {}, {})
                    RetirementCard(peeked, {}, {})
                }
            }
        }
    }
}
