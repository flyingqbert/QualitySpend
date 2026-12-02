package com.qualityspend.app.feature.retirement.wizard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizard
import com.qualityspend.shared.model.RetirementWizardAction
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.RetirementRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Add person wizard. The answers and step logic are shared ([RetirementWizard.reduce]); this VM adds the save:
 * Next on the review creates the person through [RetirementRepository.addPerson] (not optimistic: the server assigns
 * the id), once, and the Route returns to Retirement. The review's projection uses the household's saved returns and tax.
 */
class AddRetirementPersonViewModel(
    private val repo: RetirementRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val local = MutableStateFlow(AddPersonLocal())

    val state: StateFlow<AddRetirementPersonUiState> = combine(repo.retirement, local) { r, l ->
        addRetirementPersonUiState(l, r.value?.settings ?: RetirementSettings(), clock.currentMonth())
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        addRetirementPersonUiState(local.value, repo.retirement.value.value?.settings ?: RetirementSettings(), clock.currentMonth()),
    )

    fun onAction(action: RetirementWizardAction) {
        val l = local.value
        // Nothing changes while the save is in flight or after it (a second tap on Save doesn't add twice).
        if (l.saving || l.done) return
        val today = clock.currentMonth()
        val answers = RetirementWizard.reduce(l.answers, action, today)
        local.update { it.copy(answers = answers) }
        if (action == RetirementWizardAction.Next && l.answers.step == RetirementWizardStep.Review && answers.step == RetirementWizardStep.Review) save()
    }

    fun onMessageShown() = local.update { it.copy(message = null) }

    private fun save() {
        val draft = RetirementWizard.readyToSave(local.value.answers, clock.currentMonth()) ?: return
        local.update { it.copy(saving = true) }
        viewModelScope.launch {
            when (val r = repo.addPerson(draft)) {
                is ApiResult.Ok -> local.update { it.copy(saving = false, done = true) }
                is ApiResult.Err -> local.update { it.copy(saving = false, message = UiMessage.writeFailed(r.error)) }
            }
        }
    }
}
