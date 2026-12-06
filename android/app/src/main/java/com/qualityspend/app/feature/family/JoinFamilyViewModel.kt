package com.qualityspend.app.feature.family

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.core.family.QrScanOutcome
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.repo.FamilyRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class JoinStep {
    /** Type the code or scan the QR. */
    Enter,
    /** "Join this family?": what's replaced, then Join family. */
    Confirm,
}

@Immutable
data class JoinFamilyUiState(
    val open: Boolean = false,
    val step: JoinStep = JoinStep.Enter,
    /** As typed, formatted by [InviteCodes.typed] ("K7MP-2Q"). */
    val code: String = "",
    /** Under the code field (Enter) or above the button (Confirm). */
    val error: UiText? = null,
    val joining: Boolean = false,
    /** Joined: the shell returns to Overview and reloads, then sends [JoinFamilyAction.JoinHandled]. */
    val joined: Boolean = false,
    val message: UiMessage? = null,
) {
    /** Continue is on once the code is whole. */
    val codeComplete: Boolean get() = InviteCodes.normalize(code) != null
}

sealed interface JoinFamilyAction {
    data class Open(val code: String?) : JoinFamilyAction
    data object Close : JoinFamilyAction
    data class EditCode(val text: String) : JoinFamilyAction
    data object Continue : JoinFamilyAction
    data class Scanned(val outcome: QrScanOutcome) : JoinFamilyAction
    data object Back : JoinFamilyAction
    data object Join : JoinFamilyAction
    data object JoinHandled : JoinFamilyAction
    data object MessageShown : JoinFamilyAction
}

/**
 * The one Join a family sheet, hosted by the signed-in shell (opened from Family, Overview's no-bank card or an invite
 * link). Type or scan the code, confirm that this account's data is replaced, join; then the shell goes to Overview.
 */
class JoinFamilyViewModel(private val family: FamilyRepository) : ViewModel() {
    private val _state = MutableStateFlow(JoinFamilyUiState())
    val state: StateFlow<JoinFamilyUiState> = _state.asStateFlow()

    fun onAction(action: JoinFamilyAction) {
        when (action) {
            is JoinFamilyAction.Open -> _state.update {
                if (it.joining) it else JoinFamilyUiState(open = true, code = InviteCodes.typed(action.code.orEmpty()), message = it.message)
            }
            JoinFamilyAction.Close -> _state.update { if (it.joining) it else JoinFamilyUiState(message = it.message) }
            is JoinFamilyAction.EditCode -> _state.update { if (it.joining) it else it.copy(code = InviteCodes.typed(action.text), error = null) }
            JoinFamilyAction.Continue -> _state.update {
                if (it.codeComplete) it.copy(step = JoinStep.Confirm, error = null) else it.copy(error = UiText.res(R.string.family_join_invalid))
            }
            is JoinFamilyAction.Scanned -> scanned(action.outcome)
            JoinFamilyAction.Back -> _state.update { if (it.joining) it else it.copy(step = JoinStep.Enter, error = null) }
            JoinFamilyAction.Join -> join()
            JoinFamilyAction.JoinHandled -> _state.update { it.copy(joined = false) }
            JoinFamilyAction.MessageShown -> _state.update { it.copy(message = null) }
        }
    }

    /** A readable invite goes straight to the confirm step (fewest taps); anything else says why on the Enter step. */
    private fun scanned(outcome: QrScanOutcome) {
        when (outcome) {
            QrScanOutcome.Cancelled -> Unit
            QrScanOutcome.Unavailable -> _state.update { it.copy(step = JoinStep.Enter, error = UiText.res(R.string.family_join_scan_unavailable)) }
            is QrScanOutcome.Scanned -> {
                val code = InviteCodes.fromPayload(outcome.text)
                _state.update {
                    if (code == null) it.copy(step = JoinStep.Enter, error = UiText.res(R.string.family_join_scan_not_invite))
                    else it.copy(code = InviteCodes.typed(code), step = JoinStep.Confirm, error = null)
                }
            }
        }
    }

    private fun join() {
        val s = _state.value
        if (s.joining || !s.codeComplete) return
        _state.update { it.copy(joining = true, error = null) }
        viewModelScope.launch {
            val r = family.join(s.code)
            _state.update {
                when (r) {
                    is ApiResult.Ok -> {
                        val owner = r.value.owner.displayName
                        JoinFamilyUiState(joined = true, message = UiMessage(UiText.res(R.string.family_joined_message, owner)))
                    }
                    is ApiResult.Err -> when (val e = r.error) {
                        // Back to the code: it's the thing to fix.
                        is AppError.InvalidCode -> it.copy(joining = false, step = JoinStep.Enter, error = UiText.res(R.string.family_join_invalid))
                        is AppError.HasBanks -> it.copy(joining = false, error = UiText.res(R.string.family_join_has_banks))
                        is AppError.AlreadyMember -> it.copy(joining = false, error = UiText.res(R.string.family_join_already_member))
                        // has_members, rate_limited, offline …: a failed save says why in the server's words.
                        else -> it.copy(joining = false, error = UiText.Plain(e.message))
                    }
                }
            }
        }
    }
}
