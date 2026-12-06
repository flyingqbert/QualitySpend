package com.qualityspend.app.feature.retirement

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.core.settings.HideBalancesStore
import com.qualityspend.app.feature.common.AmountPeekController
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.toDraft
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.RetirementRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/**
 * Retirement: the chart, person cards and the dock. Slider drags recompute on device ([RetirementLocal.roiBeforeBp])
 * and save on release (no Undo). Person edits are optimistic in [RetirementRepository]; tap-save editors snapshot the
 * person when they open and offer one Undo for the whole visit when they close. Hide balances: every amount is masked
 * per group (chart, each person, Together, dock) and one group at a time peeks ([AmountPeekController]).
 */
class RetirementViewModel(
    private val repo: RetirementRepository,
    private val clock: AppClock,
    /** Hide balances (this device). */
    prefs: HideBalancesStore,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
) : ViewModel() {
    private val local = MutableStateFlow(RetirementLocal())

    /** Hide balances peeks; cleared on stop and on a switch flip. */
    private val peek = AmountPeekController<RetirementPeek>(viewModelScope, prefs.hideBalances)

    /** Person saves still on their way (an editor visit's Undo waits for them). */
    private val pendingSaves = mutableListOf<Job>()

    val state: StateFlow<RetirementUiState> = combine(repo.retirement, local, peek.hideBalances, peek.peeking) { r, l, hide, peeking ->
        retirementUiState(r, clock.currentMonth(), zone, l, hide, peeking)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // Masked until the pref has been read.
        retirementUiState(repo.retirement.value, clock.currentMonth(), zone, hideBalances = null),
    )

    init {
        viewModelScope.launch { repo.refresh() }
    }

    fun onAction(action: RetirementAction) {
        when (action) {
            RetirementAction.Retry -> viewModelScope.launch { repo.refresh() }
            RetirementAction.AddPerson -> Unit // the Route navigates
            is RetirementAction.TogglePeek -> peek.toggle(action.group, action.millis)
            RetirementAction.MaskAll -> peek.maskAll()

            is RetirementAction.DragReturnBefore -> local.update { it.copy(roiBeforeBp = action.bp) }
            is RetirementAction.DragReturnAfter -> local.update { it.copy(roiAfterBp = action.bp) }
            RetirementAction.ReleaseReturns -> saveReturns()
            RetirementAction.ResetReturns -> {
                val d = RetirementSettings()
                saveSettings { it.copy(roiBeforeBp = d.roiBeforeBp, roiAfterBp = d.roiAfterBp) }
            }
            RetirementAction.ToggleReturns -> local.update { it.copy(returnsExpanded = !it.returnsExpanded) }
            RetirementAction.ToggleTable -> local.update { it.copy(showTable = !it.showTable) }

            is RetirementAction.OpenBalance -> openBalance(action.personId, fromSettings = false)
            is RetirementAction.OpenSettings -> local.update { it.copy(sheet = RetirementSheet.Settings(action.personId)) }
            is RetirementAction.OpenField -> openField(action.personId, action.field)
            RetirementAction.CloseSheet -> closeSheet()

            is RetirementAction.BalanceText -> editSheet<RetirementSheet.Balance> { it.copy(text = action.text, error = null) }
            RetirementAction.SaveBalance -> saveBalance()
            is RetirementAction.NameText -> editSheet<RetirementSheet.Name> { it.copy(text = action.text, error = null) }
            RetirementAction.SaveName -> saveName()
            is RetirementAction.PayChange -> editSheet<RetirementSheet.Pay> { it.copy(form = action.form) }
            RetirementAction.SavePay -> savePay()

            is RetirementAction.PickBirth -> {
                val id = editingId() ?: return
                val p = repo.person(id) ?: return
                save(id) { it.copy(birthMonth = action.month) }
                // Withdrawals now land before the stop month: stay for the one-tap fix; otherwise back to settings.
                if (RetirementInput.withdrawalFixAge(p.copy(birthMonth = action.month), clock.currentMonth()) == null) backToSettings()
            }
            RetirementAction.FixWithdrawalAge -> {
                val id = editingId() ?: return
                val p = repo.person(id) ?: return
                val fix = RetirementInput.withdrawalFixAge(p, clock.currentMonth()) ?: return backToSettings()
                save(id) { it.copy(withdrawalAge = fix) }
                backToSettings()
            }
            is RetirementAction.PickStop -> {
                val id = editingId() ?: return
                save(id) { it.copy(stopWorkMonth = action.month) }
                backToSettings()
            }
            RetirementAction.WorkLonger -> {
                val id = editingId() ?: return
                val p = repo.person(id) ?: return
                if (p.withdrawalAge >= RetirementMath.WITHDRAWAL_AGE_MAX) return
                save(id) { it.copy(withdrawalAge = it.withdrawalAge + 1) }
                // Show the year the new latest month is in.
                local.update { it.copy(sheet = RetirementSheet.Stop(id, RetirementMath.turns(p.birthMonth, p.withdrawalAge + 1).year)) }
            }
            is RetirementAction.StepWithdrawalAge -> {
                val id = editingId() ?: return
                save(id) { it.copy(withdrawalAge = (it.withdrawalAge + action.delta).coerceIn(RetirementMath.WITHDRAWAL_AGE_MIN, RetirementMath.WITHDRAWAL_AGE_MAX)) }
            }
            is RetirementAction.SetYears -> {
                val id = editingId() ?: return
                save(id) { it.copy(retirementYears = action.years.coerceIn(1, RetirementMath.RETIREMENT_YEARS_MAX)) }
            }

            RetirementAction.OpenTax -> local.update { it.copy(sheet = RetirementSheet.Tax) }
            is RetirementAction.PickTax -> {
                saveSettings { it.copy(taxRateBp = action.bp) }
                local.update { it.copy(sheet = null) }
            }
            RetirementAction.TaxOther -> {
                val bp = repo.retirement.value.value?.settings?.taxRateBp ?: RetirementSettings().taxRateBp
                local.update { it.copy(sheet = RetirementSheet.TaxOther(RetirementInput.percentText(bp))) }
            }
            is RetirementAction.TaxText -> editSheet<RetirementSheet.TaxOther> { it.copy(text = action.text, error = null) }
            RetirementAction.SaveTax -> {
                val sheet = local.value.sheet as? RetirementSheet.TaxOther ?: return
                val bp = RetirementInput.parsePercent(sheet.text, RetirementMath.TAX_MAX_BP, blankIsZero = false)
                if (bp == null) {
                    local.update { it.copy(sheet = sheet.copy(error = UiText.Plain(RetirementInput.percentProblem(RetirementMath.TAX_MAX_BP)))) }
                    return
                }
                saveSettings { it.copy(taxRateBp = bp) }
                local.update { it.copy(sheet = null) }
            }

            RetirementAction.AskDelete -> {
                val id = (local.value.sheet as? RetirementSheet.Settings)?.personId ?: return
                local.update { it.copy(confirmDeleteId = id) }
            }
            RetirementAction.DismissDelete -> local.update { it.copy(confirmDeleteId = null) }
            RetirementAction.ConfirmDelete -> {
                val id = local.value.confirmDeleteId ?: return
                local.update { it.copy(confirmDeleteId = null, sheet = null, visit = null) }
                viewModelScope.launch {
                    val r = repo.deletePerson(id)
                    if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
                }
            }

            is RetirementAction.Undo -> {
                val token = action.token as? UndoVisit ?: return
                // The person was deleted since: nothing to restore (and a write would only 404).
                val now = repo.person(token.personId)?.toDraft() ?: return
                // Only the tap-save fields: a name, pay or balance saved in the same settings visit stays.
                val restored = now.withTapFieldsOf(token.before)
                viewModelScope.launch {
                    val r = repo.updatePerson(token.personId, restored)
                    if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
                }
            }
            RetirementAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    // ---------- sheets ----------

    private fun openBalance(id: String, fromSettings: Boolean) {
        val p = repo.person(id) ?: return
        local.update { it.copy(sheet = RetirementSheet.Balance(id, RetirementInput.amountText(p.balance), fromSettings)) }
    }

    private fun openField(id: String, field: PersonField) {
        val p = repo.person(id) ?: return
        val sheet = when (field) {
            PersonField.Balance -> return openBalance(id, fromSettings = true)
            PersonField.Name -> RetirementSheet.Name(id, p.name)
            PersonField.Birth -> RetirementSheet.Birth(id)
            PersonField.Pay -> RetirementSheet.Pay(id, RetirementPayForm.from(p.toDraft()))
            PersonField.Stop -> RetirementSheet.Stop(id)
            PersonField.WithdrawalAge -> RetirementSheet.WithdrawalAge(id)
            PersonField.Years -> RetirementSheet.Years(id)
        }
        // One visit per settings sheet: a second tap-save editor joins the first, so closing settings offers one Undo.
        local.update { l ->
            val visit = l.visit?.takeIf { it.personId == id } ?: if (sheet.tapSaves) EditorVisit(id, p.toDraft()) else null
            l.copy(sheet = sheet, visit = visit)
        }
    }

    /**
     * Closing an editor goes back to the person's settings; closing settings (or anything else) closes and ends the
     * tap-save visit. The Undo waits for settings to close because the sheet would cover the snackbar.
     */
    private fun closeSheet() {
        if (local.value.sheet?.editorOf != null) return backToSettings()
        val visit = local.value.visit
        local.update { it.copy(sheet = null, visit = null) }
        endVisit(visit)
    }

    private fun backToSettings() {
        val id = local.value.sheet?.editorOf ?: return closeSheet()
        local.update { it.copy(sheet = RetirementSheet.Settings(id)) }
    }

    /**
     * One Undo for everything a tap-save visit changed. Waits for the visit's saves to finish, so a save that failed (and
     * rolled back) isn't offered as something to undo.
     */
    private fun endVisit(visit: EditorVisit?) {
        visit ?: return
        val saves = pendingSaves.toList()
        viewModelScope.launch {
            saves.joinAll()
            val p = repo.person(visit.personId) ?: return@launch
            val now = p.toDraft()
            if (now.withTapFieldsOf(visit.before) == now) return@launch
            say(UiMessage(UiText.Plain(RetirementDisplay.visitMessage(p.name, visit.before, now)), undo = UndoVisit(visit.personId, visit.before)))
        }
    }

    private inline fun <reified T : RetirementSheet> editSheet(crossinline f: (T) -> RetirementSheet) {
        local.update { l -> (l.sheet as? T)?.let { l.copy(sheet = f(it)) } ?: l }
    }

    private fun editingId(): String? = local.value.sheet?.editorOf

    // ---------- saves ----------

    /** A one-tap change: optimistic in the repository; a failure rolls back and says so. */
    private fun save(id: String, change: (RetirementPersonDraft) -> RetirementPersonDraft) {
        val p: RetirementPerson = repo.person(id) ?: return
        val draft = change(p.toDraft())
        if (draft == p.toDraft()) return
        val job = viewModelScope.launch {
            val r = repo.updatePerson(id, draft)
            if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
        }
        if (!job.isCompleted) {
            pendingSaves += job
            job.invokeOnCompletion { pendingSaves -= job }
        }
    }

    private fun saveBalance() {
        val sheet = local.value.sheet as? RetirementSheet.Balance ?: return
        val amount = RetirementInput.parseAmount(sheet.text)
        if (amount == null) {
            local.update { it.copy(sheet = sheet.copy(error = UiText.Plain(RetirementInput.AMOUNT_PROBLEM))) }
            return
        }
        if (sheet.fromSettings) backToSettings() else local.update { it.copy(sheet = null) }
        viewModelScope.launch {
            val r = repo.setBalance(sheet.personId, amount)
            if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
        }
    }

    private fun saveName() {
        val sheet = local.value.sheet as? RetirementSheet.Name ?: return
        val p = repo.person(sheet.personId) ?: return
        val draft = p.toDraft().copy(name = sheet.text.trim())
        RetirementMath.problem(draft, clock.currentMonth())?.let { problem ->
            local.update { it.copy(sheet = sheet.copy(error = UiText.Plain(problem))) }
            return
        }
        backToSettings()
        save(sheet.personId) { draft }
    }

    private fun savePay() {
        val sheet = local.value.sheet as? RetirementSheet.Pay ?: return
        val (checked, v) = sheet.form.validate()
        if (v == null) {
            local.update { it.copy(sheet = sheet.copy(form = checked)) }
            return
        }
        backToSettings()
        save(sheet.personId) { v.applyTo(it) }
    }

    private fun saveReturns() {
        val l = local.value
        if (l.roiBeforeBp == null && l.roiAfterBp == null) return
        // Not loaded (nothing to save into): drop the drag values rather than show a number that was never saved.
        val current = repo.retirement.value.value?.settings ?: return local.update { it.copy(roiBeforeBp = null, roiAfterBp = null) }
        val wanted = current.withLocal(l)
        viewModelScope.launch {
            val r = repo.updateSettings(wanted)
            // Drop the drag values once the repository holds them (or rolled back), unless a newer drag replaced them.
            local.update { now -> if (now.roiBeforeBp == l.roiBeforeBp && now.roiAfterBp == l.roiAfterBp) now.copy(roiBeforeBp = null, roiAfterBp = null) else now }
            if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
        }
    }

    private fun saveSettings(change: (RetirementSettings) -> RetirementSettings) {
        val current = repo.retirement.value.value?.settings ?: return
        viewModelScope.launch {
            val r = repo.updateSettings(change(current))
            if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
        }
    }

    private fun say(m: UiMessage) = local.update { it.copy(message = m) }
}

/** This draft with the fields the tap-save editors change (birth, stop, withdrawal age, years) taken from [other]. */
private fun RetirementPersonDraft.withTapFieldsOf(other: RetirementPersonDraft) = copy(
    birthMonth = other.birthMonth,
    stopWorkMonth = other.stopWorkMonth,
    withdrawalAge = other.withdrawalAge,
    retirementYears = other.retirementYears,
)
