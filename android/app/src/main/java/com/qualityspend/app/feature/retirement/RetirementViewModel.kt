package com.qualityspend.app.feature.retirement

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.core.settings.HideBalancesStore
import com.qualityspend.app.feature.common.AmountPeekController
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.shared.model.RetirementUndo
import com.qualityspend.shared.display.RetirementBalanceDisplay
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementField
import com.qualityspend.shared.display.RetirementPeek
import com.qualityspend.shared.display.RetirementSheet
import com.qualityspend.shared.display.withBirth
import com.qualityspend.shared.display.withStop
import com.qualityspend.shared.display.withTapFieldsOf
import com.qualityspend.shared.display.withWithdrawalAge
import com.qualityspend.shared.display.withYears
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
    /** Who's signed in: only the family's owner links accounts and fixes banks. */
    private val session: SessionRepository,
    /** Fix from a paused Balance sheet: Plaid's update mode, the same flow as Accounts'. */
    private val plaid: PlaidLinkController,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
) : ViewModel() {
    private val local = MutableStateFlow(RetirementLocal())

    /** Hide balances peeks; cleared on stop and on a switch flip. */
    private val peek = AmountPeekController<RetirementPeek>(viewModelScope, prefs.hideBalances)

    /** Person saves still on their way (an editor visit's Undo waits for them). */
    private val pendingSaves = mutableListOf<Job>()

    val state: StateFlow<RetirementUiState> = combine(
        combine(repo.retirement, local, peek.hideBalances, peek.peeking, ::Sources),
        session.me,
        plaid.state,
    ) { src, me, p ->
        val l = src.local
        val base = retirementUiState(src.retirement, clock.currentMonth(), zone, l, src.hide, src.peeking, access(me.value), clock.now())
        // Plaid's flow is shared with Overview and Accounts: only a Fix this screen asked for shows here.
        base.copy(
            fixPreparing = l.fixing && p.preparing is LinkTarget.Fix,
            pendingPlaidLink = p.pending.takeIf { l.fixing },
            message = base.message ?: p.message.takeIf { l.fixing },
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // Masked until the pref has been read.
        retirementUiState(repo.retirement.value, clock.currentMonth(), zone, hideBalances = null, access = access(session.me.value.value), now = clock.now()),
    )

    private class Sources(
        val retirement: com.qualityspend.shared.core.Loadable<com.qualityspend.shared.model.Retirement>,
        val local: RetirementLocal,
        val hide: Boolean?,
        val peeking: RetirementPeek?,
    )

    private fun access(me: Me?) = RetirementAccess(
        canEdit = FamilyCapabilities.of(me).canManageBanks,
        ownerName = me?.familyOwnerName ?: OWNER_FALLBACK,
    )

    private val canEdit: Boolean get() = FamilyCapabilities.of(session.me.value.value).canManageBanks

    init {
        viewModelScope.launch { repo.refresh() }
        // Owner-only controls (ticks, Fix) stay off until `me` says who this is.
        if (session.me.value.value == null) viewModelScope.launch { session.refreshMe() }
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
            is RetirementAction.ToggleAccount -> {
                val personId = (local.value.sheet as? RetirementSheet.Balance)?.personId ?: return
                if (canEdit) toggleAccount(personId, action.accountId, action.checked)
            }
            is RetirementAction.FixConnection -> if (canEdit) {
                local.update { it.copy(fixing = true) }
                plaid.fix(action.itemId)
            }
            RetirementAction.PlaidLaunched -> plaid.launched()
            is RetirementAction.ShowNotice -> sayOutcome(action.notice)
            is RetirementAction.PlaidFinished -> {
                plaid.finished(action.outcome)
                // Nothing more comes back from a Link closed without an error.
                if (action.outcome is PlaidLinkOutcome.Exited && action.outcome.errorMessage == null) local.update { it.copy(fixing = false) }
            }
            is RetirementAction.NameText -> editSheet<RetirementSheet.Name> { it.copy(text = action.text, error = null) }
            RetirementAction.SaveName -> saveName()
            is RetirementAction.PayChange -> editSheet<RetirementSheet.Pay> { it.copy(form = action.form) }
            RetirementAction.SavePay -> savePay()

            is RetirementAction.PickBirth -> {
                val id = editingId() ?: return
                val p = repo.person(id) ?: return
                save(id) { it.withBirth(action.month) }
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
                save(id) { it.withStop(action.month) }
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
                save(id) { it.withWithdrawalAge(it.withdrawalAge + action.delta) }
            }
            is RetirementAction.SetYears -> {
                val id = editingId() ?: return
                save(id) { it.withYears(action.years) }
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
                    local.update { it.copy(sheet = sheet.copy(error = RetirementInput.percentProblem(RetirementMath.TAX_MAX_BP))) }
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
                (action.token as? RetirementUndo)?.let { return relink(it) }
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
            RetirementAction.MessageShown -> {
                val fixDone = local.value.message == null && local.value.fixing && plaid.state.value.message != null
                local.update { it.copy(message = null, fixing = if (fixDone) false else it.fixing) }
                if (fixDone) {
                    plaid.messageShown()
                    // Re-auth is done (or failed): the next read shows the person Linked again once the bank synced.
                    viewModelScope.launch {
                        val r = repo.refresh()
                        if (r is ApiResult.Err) say(UiMessage.readFailed(r.error))
                    }
                }
            }
        }
    }

    // ---------- linked accounts ----------

    /**
     * A tick or untick on the Balance sheet: optimistic in the repository (the total and the sheet's state change at
     * once). A move or a balance typed in again gets a snackbar with Undo; a failure rolls back and says why, then
     * refetches (someone else may have linked it: 409 `account_taken`).
     */
    private fun toggleAccount(personId: String, accountId: String, checked: Boolean) {
        viewModelScope.launch {
            val r = if (checked) repo.link(personId, accountId) else repo.unlink(personId, accountId)
            syncBalanceText(personId)
            when (r) {
                is ApiResult.Ok -> {
                    val after = repo.retirement.value.value ?: return@launch
                    RetirementBalanceDisplay.linkOutcome(after, personId, accountId, checked, r.value)?.let(::sayOutcome)
                }
                // The repository rolled back and refetched (409 `account_taken` shows who has it now).
                is ApiResult.Err -> say(UiMessage.writeFailed(r.error))
            }
        }
        // The repository's optimistic copy is in already: a field that comes back shows the synced total.
        syncBalanceText(personId)
    }

    private fun sayOutcome(o: RetirementLinkOutcome) = say(UiMessage(UiText.Plain(o.text), undo = o.undo))

    private fun relink(token: RetirementUndo) {
        // The person was deleted since: nothing to link back to (a write would only 404).
        if (repo.person(token.personId) == null) return
        viewModelScope.launch {
            val r = repo.link(token.personId, token.accountId)
            syncBalanceText(token.personId)
            if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
        }
        syncBalanceText(token.personId)
    }

    /** The open Balance sheet's field shows the balance as it is now (prefilled after a link change). */
    private fun syncBalanceText(personId: String) {
        val p = repo.person(personId) ?: return
        editSheet<RetirementSheet.Balance> { if (it.personId == personId) it.copy(text = RetirementInput.amountText(p.balance), error = null) else it }
    }

    // ---------- sheets ----------

    private fun openBalance(id: String, fromSettings: Boolean) {
        val p = repo.person(id) ?: return
        local.update { it.copy(sheet = RetirementSheet.Balance(id, RetirementInput.amountText(p.balance), fromSettings)) }
    }

    private fun openField(id: String, field: RetirementField) {
        val p = repo.person(id) ?: return
        val sheet = when (field) {
            RetirementField.Balance -> return openBalance(id, fromSettings = true)
            RetirementField.Name -> RetirementSheet.Name(id, p.name)
            RetirementField.Birth -> RetirementSheet.Birth(id)
            RetirementField.Pay -> RetirementSheet.Pay(id, RetirementPayForm.from(p.toDraft()))
            RetirementField.Stop -> RetirementSheet.Stop(id)
            RetirementField.WithdrawalAge -> RetirementSheet.WithdrawalAge(id)
            RetirementField.Years -> RetirementSheet.Years(id)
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
            local.update { it.copy(sheet = sheet.copy(error = RetirementInput.AMOUNT_PROBLEM)) }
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
            local.update { it.copy(sheet = sheet.copy(error = problem)) }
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

    private companion object {
        /** A member's sheet names the owner; `me` always carries it, this is only a fallback. */
        const val OWNER_FALLBACK = "the family's owner"
    }
}
