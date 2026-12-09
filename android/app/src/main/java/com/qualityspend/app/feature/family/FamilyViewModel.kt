package com.qualityspend.app.feature.family
import com.qualityspend.shared.display.toModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.FamilyRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/**
 * Family (Accounts › Family): who shares this data. The owner invites (email → code + QR + Share), withdraws invites
 * and removes members; a member leaves. Join a family is the shell's sheet ([JoinFamilyViewModel]).
 */
class FamilyViewModel(
    private val family: FamilyRepository,
    private val clock: AppClock,
    private val timeZone: TimeZone = TimeZone.currentSystemDefault(),
) : ViewModel() {

    private val local = MutableStateFlow(FamilyUiState())

    val state: StateFlow<FamilyUiState> = combine(family.family, local) { f, l -> familyUiState(f, clock.now(), timeZone, l) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), familyUiState(family.family.value, clock.now(), timeZone))

    init {
        refresh()
    }

    private fun refresh() {
        viewModelScope.launch { family.refresh() }
    }

    fun onAction(action: FamilyAction) {
        when (action) {
            FamilyAction.Retry -> refresh()
            FamilyAction.OpenInvite -> local.update { it.copy(invite = InviteForm()) }
            FamilyAction.CloseInvite -> local.update { if (it.invite?.creating == true) it else it.copy(invite = null) }
            is FamilyAction.EditInviteEmail -> local.update { l -> l.copy(invite = l.invite?.takeIf { !it.creating }?.copy(email = action.email, error = null) ?: l.invite) }
            FamilyAction.CreateInvite -> createInvite()
            is FamilyAction.WithdrawInvite -> withdraw(action.id)
            is FamilyAction.RequestRemove -> {
                val person = state.value.people.firstOrNull { it.id == action.id && it.canRemove } ?: return
                local.update { it.copy(confirm = FamilyConfirm.Remove(person.id, person.name)) }
            }
            FamilyAction.RequestLeave -> if (state.value.canLeave) local.update { it.copy(confirm = FamilyConfirm.Leave(state.value.ownerName)) }
            FamilyAction.DismissConfirm -> local.update { it.copy(confirm = null) }
            FamilyAction.Confirm -> when (val c = local.value.confirm) {
                is FamilyConfirm.Remove -> remove(c)
                is FamilyConfirm.Leave -> leave()
                null -> Unit
            }
            FamilyAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun createInvite() {
        val form = local.value.invite ?: return
        if (form.creating || form.created != null) return
        if (form.email.isBlank()) {
            local.update { it.copy(invite = form.copy(error = UiText.res(R.string.family_invite_email_required))) }
            return
        }
        local.update { it.copy(invite = form.copy(creating = true, error = null)) }
        viewModelScope.launch {
            val r = family.invite(form.email)
            local.update { l ->
                val f = l.invite ?: return@update l
                when (r) {
                    is ApiResult.Ok -> l.copy(invite = f.copy(creating = false, created = r.value.toModel(clock.now())))
                    // A save: the server's sentence ("Enter an email address", "… is already in your family").
                    is ApiResult.Err -> l.copy(invite = f.copy(creating = false, error = UiText.Plain(r.error.message)))
                }
            }
        }
    }

    /** Optimistic in the repository; no confirm (inviting again makes a new code). */
    private fun withdraw(id: String) {
        val invite = state.value.invites.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            val r = family.cancelInvite(id)
            local.update {
                it.copy(
                    message = when {
                        r is ApiResult.Ok -> UiMessage(UiText.res(R.string.family_withdrawn, invite.email))
                        // Already gone: the list is right as it is.
                        r is ApiResult.Err && r.error is AppError.NotFound -> null
                        r is ApiResult.Err -> UiMessage.error(r.error.message)
                        else -> null
                    },
                )
            }
        }
    }

    private fun remove(c: FamilyConfirm.Remove) {
        local.update { it.copy(confirm = null) }
        viewModelScope.launch {
            val r = family.removeMember(c.id)
            local.update {
                it.copy(
                    message = when {
                        r is ApiResult.Ok -> UiMessage(UiText.res(R.string.family_removed, c.name))
                        r is ApiResult.Err && r.error is AppError.NotFound -> null
                        r is ApiResult.Err -> UiMessage.error(r.error.message)
                        else -> null
                    },
                )
            }
        }
    }

    /** Not optimistic: on Ok every cache was dropped, and the Route returns to Overview. */
    private fun leave() {
        if (local.value.leaving) return
        local.update { it.copy(confirm = null, leaving = true) }
        viewModelScope.launch {
            val r = family.leave()
            local.update {
                when (r) {
                    is ApiResult.Ok -> it.copy(leaving = false, left = true, message = UiMessage(UiText.res(R.string.family_left)))
                    is ApiResult.Err -> it.copy(leaving = false, message = UiMessage.error(r.error.message))
                }
            }
        }
    }
}
