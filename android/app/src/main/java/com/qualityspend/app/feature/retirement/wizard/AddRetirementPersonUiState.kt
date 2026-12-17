package com.qualityspend.app.feature.retirement.wizard

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.display.RetirementWizardContent
import com.qualityspend.shared.display.RetirementWizardView
import com.qualityspend.shared.display.retirementWizardView
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementLinkOutcome
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.time.Clock
import kotlin.time.Instant

/** Add person: the step to draw (shared [RetirementWizardView]) and the save in flight. */
@Immutable
data class AddRetirementPersonUiState(
    val view: RetirementWizardView,
    val saving: Boolean = false,
    /** Saved: the Route returns to Retirement. */
    val done: Boolean = false,
    /** With [done]: what Retirement says once it shows (a failed link, or a move with Undo); the wizard is gone by then. */
    val notice: RetirementLinkOutcome? = null,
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
    val notice: RetirementLinkOutcome? = null,
    val message: UiMessage? = null,
)

/**
 * [r] and [canLink] (the family's owner): the balance step offers the plan's accounts (design/retirement-balances §3.3);
 * without them it's the typed step.
 */
fun addRetirementPersonUiState(
    local: AddPersonLocal,
    settings: RetirementSettings,
    today: YearMonth,
    r: Retirement? = null,
    canLink: Boolean = false,
    now: Instant = Clock.System.now(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) = AddRetirementPersonUiState(retirementWizardView(local.answers, settings, today, r, canLink, now, zone), local.saving, local.done, local.notice, local.message)
