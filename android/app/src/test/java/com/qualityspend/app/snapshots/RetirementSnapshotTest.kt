package com.qualityspend.app.snapshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.retirement.RetirementDeleteDialog
import com.qualityspend.app.feature.retirement.RetirementLocal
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
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/**
 * Retirement (wireframe v5): the main screen with 0, 1 and 2 people, the balance sheet, person settings, every field
 * editor, the delete dialog, the tax sheet and the stopped-in-the-past / 0% edge case. Today is the wireframe's
 * (Dec 2026), so the numbers match it ($12,751 / $10,940 a month after tax at 7% / 5%).
 */
class RetirementSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val today = YearMonth(2026, 12)
    private val zone = TimeZone.UTC

    private fun state(r: Retirement = data.retirement, local: RetirementLocal = RetirementLocal()): RetirementUiState =
        retirementUiState(Loadable(r), today, zone, local, hideBalances = false)

    private fun allLooks(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        Look.entries.forEach { paparazzi.snap(name, it, content) }
    }

    private fun screen(name: String, s: RetirementUiState) = allLooks(name) { RetirementScreen(s, onBack = {}, onAction = {}, sheetsInline = true) }

    private fun sheet(name: String, local: RetirementLocal, r: Retirement = data.retirement) = allLooks(name) {
        SheetFrame { RetirementSheetContent(state(r, local).sheet!!, {}, asSheet = false) }
    }

    // ---------- Main ----------

    @Test fun twoPeople() = screen("retirement_two_people", state())

    @Test fun onePerson() = screen("retirement_one_person", state(Retirement(RetirementSettings(), listOf(data.retirementMatt))))

    @Test fun empty() = screen("retirement_empty", state(Retirement()))

    /** The whole scroll: Together, the assumptions with "Reset returns" (at 9% / 6%) and "Two people max". */
    @Test fun twoPeopleFull() {
        val s = state(data.retirement.copy(settings = RetirementSettings(900, 600, 2800)))
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("retirement_two_people_full", look, TallPhone) { RetirementScreen(s, onBack = {}, onAction = {}, sheetsInline = true) }
        }
    }

    @Test fun table() = paparazzi.snap("retirement_table", Look.Light, TallPhone) {
        RetirementScreen(state(local = RetirementLocal(showTable = true)), onBack = {}, onAction = {}, sheetsInline = true)
    }

    /** 1.5× font with the Returns row open (the sliders). */
    @Test fun returnsExpanded() = paparazzi.snap("retirement_returns_expanded", Look.LargeFont) {
        RetirementScreen(state(local = RetirementLocal(returnsExpanded = true)), onBack = {}, onAction = {}, sheetsInline = true)
    }

    /** Matt stopped in Mar 2026; returns 0% / 0%: "Stopped Mar 2026", no Growth, keep the principal $0. */
    @Test fun edgePastStopZeroReturns() {
        val r = Retirement(
            RetirementSettings(0, 0, 2800),
            listOf(data.retirementMatt.copy(stopWorkMonth = YearMonth(2026, 3)), data.retirementKelly),
        )
        screen("retirement_edge_past_stop_zero", state(r))
    }

    // ---------- Sheets ----------

    @Test fun balance() = sheet("retirement_balance_sheet", RetirementLocal(sheet = RetirementSheet.Balance(PERSON_MATT, "1,007,700.58", fromSettings = false)))

    @Test fun settings() = sheet("retirement_settings_sheet", RetirementLocal(sheet = RetirementSheet.Settings(PERSON_KELLY)))

    @Test fun nameEditor() = sheet("retirement_name_editor", RetirementLocal(sheet = RetirementSheet.Name(PERSON_KELLY, "Kelly")))

    @Test fun birthEditor() = sheet("retirement_birth_editor", RetirementLocal(sheet = RetirementSheet.Birth(PERSON_KELLY)))

    /** Kelly stops Jul 2043 but turns 60 in Jul 2041: the inline "Start at 62" fix. */
    @Test fun birthEditorFix() {
        val r = data.retirement.copy(people = listOf(data.retirementMatt, data.retirementKelly.copy(stopWorkMonth = YearMonth(2043, 7))))
        sheet("retirement_birth_editor_fix", RetirementLocal(sheet = RetirementSheet.Birth(PERSON_KELLY)), r)
    }

    @Test fun payEditor() = sheet("retirement_pay_editor", RetirementLocal(sheet = RetirementSheet.Pay(PERSON_KELLY, RetirementPayForm.from(data.retirementKelly.toDraft()))))

    /** Kelly puts in $500 a month instead of 4%: the $ chip is on and the field takes dollars. */
    @Test fun payEditorAmount() {
        val kelly = data.retirementKelly.copy(contributionKind = ContributionKind.Amount, contributionMonthly = Money.dollars(500))
        val r = data.retirement.copy(people = listOf(data.retirementMatt, kelly))
        sheet("retirement_pay_editor_amount", RetirementLocal(sheet = RetirementSheet.Pay(PERSON_KELLY, RetirementPayForm.from(kelly.toDraft()))), r)
    }

    /** The employer adds $200 a month: its $ chip is on and "Match stops at" is gone. */
    @Test fun payEditorMatchAmount() {
        val kelly = data.retirementKelly.copy(matchKind = ContributionKind.Amount, matchMonthly = Money.dollars(200))
        val r = data.retirement.copy(people = listOf(data.retirementMatt, kelly))
        sheet("retirement_pay_editor_match_amount", RetirementLocal(sheet = RetirementSheet.Pay(PERSON_KELLY, RetirementPayForm.from(kelly.toDraft()))), r)
    }

    /** Person settings reads "$500 a month" for someone who puts in a set amount. */
    @Test fun settingsAmount() {
        val kelly = data.retirementKelly.copy(contributionKind = ContributionKind.Amount, contributionMonthly = Money.dollars(500))
        sheet("retirement_settings_sheet_amount", RetirementLocal(sheet = RetirementSheet.Settings(PERSON_KELLY)), data.retirement.copy(people = listOf(data.retirementMatt, kelly)))
    }

    @Test fun stopEditor() = sheet("retirement_stop_editor", RetirementLocal(sheet = RetirementSheet.Stop(PERSON_KELLY)))

    @Test fun withdrawalAgeEditor() = sheet("retirement_withdrawal_age_editor", RetirementLocal(sheet = RetirementSheet.WithdrawalAge(PERSON_KELLY)))

    @Test fun yearsEditor() = sheet("retirement_years_editor", RetirementLocal(sheet = RetirementSheet.Years(PERSON_KELLY)))

    @Test fun tax() = sheet("retirement_tax_sheet", RetirementLocal(sheet = RetirementSheet.Tax))

    @Test fun taxOther() = paparazzi.snap("retirement_tax_other") {
        SheetFrame { RetirementSheetContent(state(local = RetirementLocal(sheet = RetirementSheet.TaxOther("27.5"))).sheet!!, {}, asSheet = false) }
    }

    @Test fun delete() {
        val s = state(local = RetirementLocal(sheet = RetirementSheet.Settings(PERSON_MATT), confirmDeleteId = PERSON_MATT))
        allLooks("retirement_delete_dialog") {
            Box(Modifier.fillMaxSize().background(QsTheme.colors.scrim).padding(24.dp), contentAlignment = Alignment.Center) {
                RetirementDeleteDialog(s.confirmDelete!!, {}, inline = true)
            }
        }
    }

    /** Pay editor with errors (a typed salary that isn't an amount, a match over 200%). */
    @Test fun payEditorErrors() = paparazzi.snap("retirement_pay_editor_errors") {
        val form = RetirementPayForm.from(data.retirementKelly.toDraft()).copy(salaryText = "abc", matchText = "250").validate().first
        SheetFrame { RetirementSheetContent(state(local = RetirementLocal(sheet = RetirementSheet.Pay(PERSON_KELLY, form))).sheet!!, {}, asSheet = false) }
    }
}
