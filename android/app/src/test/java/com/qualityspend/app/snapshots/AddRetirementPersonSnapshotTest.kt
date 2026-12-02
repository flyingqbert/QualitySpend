package com.qualityspend.app.snapshots

import androidx.compose.runtime.Composable
import com.qualityspend.app.feature.retirement.wizard.AddPersonLocal
import com.qualityspend.app.feature.retirement.wizard.AddRetirementPersonScreen
import com.qualityspend.app.feature.retirement.wizard.addRetirementPersonUiState
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/**
 * Retirement's Add person wizard (wireframe v5, frames 3-8): every step with Kelly's answers, the review with its
 * projection, and step 4's one-tap fix. Today is the wireframe's (Dec 2026).
 */
class AddRetirementPersonSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val today = YearMonth(2026, 12)

    private val kelly = RetirementWizardAnswers(
        name = "Kelly",
        birth = YearMonth(1981, 7),
        pay = RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948", contributionText = "4", matchText = "75", matchUpToText = "4"),
        balanceText = "416,672.81",
        stop = YearMonth(2037, 7),
        years = 40,
    )

    private fun allLooks(name: String, content: @Composable () -> Unit) {
        Look.entries.forEach { paparazzi.snap(name, it, content) }
    }

    private fun step(name: String, answers: RetirementWizardAnswers) = allLooks(name) {
        AddRetirementPersonScreen(addRetirementPersonUiState(AddPersonLocal(answers), RetirementSettings(), today), {}, showFocused = true)
    }

    @Test fun who() = step("retirement_wizard_who", kelly)

    @Test fun whoEmpty() = step("retirement_wizard_who_empty", RetirementWizardAnswers())

    @Test fun pay() = step("retirement_wizard_pay", kelly.copy(step = RetirementWizardStep.Pay))

    @Test fun balance() = step("retirement_wizard_balance", kelly.copy(step = RetirementWizardStep.Balance))

    @Test fun dates() = step("retirement_wizard_dates", kelly.copy(step = RetirementWizardStep.Dates))

    /** Stops Jul 2043 but withdrawals at 60 start Jul 2041: Next is off, "Start at 62" fixes it. */
    @Test fun datesFix() = step("retirement_wizard_dates_fix", kelly.copy(step = RetirementWizardStep.Dates, stop = YearMonth(2043, 7)))

    @Test fun years() = step("retirement_wizard_years", kelly.copy(step = RetirementWizardStep.Years))

    @Test fun review() = step("retirement_wizard_review", kelly.copy(step = RetirementWizardStep.Review))
}
