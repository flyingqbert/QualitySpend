package com.qualityspend.app.feature.retirement.wizard

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.display.RetirementWizardContent
import com.qualityspend.shared.display.RetirementWizardView
import com.qualityspend.shared.display.retirementWizardView
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import kotlinx.datetime.YearMonth

/** Add person: the step to draw (shared [RetirementWizardView]) and the save in flight. */
@Immutable
data class AddRetirementPersonUiState(
    val view: RetirementWizardView,
    val saving: Boolean = false,
    /** Saved: the Route returns to Retirement. */
    val done: Boolean = false,
    val message: UiMessage? = null,
) {
    val step: RetirementWizardStep get() = view.step
    val closes: Boolean get() = view.closes
    val content: RetirementWizardContent get() = view.content
}

/** Screen-local state: the answers (shared [RetirementWizardAnswers]) and the save. */
data class AddPersonLocal(
    val answers: RetirementWizardAnswers = RetirementWizardAnswers(),
    val saving: Boolean = false,
    val done: Boolean = false,
    val message: UiMessage? = null,
)

fun addRetirementPersonUiState(local: AddPersonLocal, settings: RetirementSettings, today: YearMonth) =
    AddRetirementPersonUiState(retirementWizardView(local.answers, settings, today), local.saving, local.done, local.message)
