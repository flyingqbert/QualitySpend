package com.qualityspend.app.core.plaid

import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import androidx.compose.runtime.Immutable
import com.qualityspend.app.BuildConfig
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.ConnectionsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which Plaid Link flow is being prepared: a new account, or update mode for [itemId]. */
sealed interface LinkTarget {
    data object NewAccount : LinkTarget
    data class Fix(val itemId: String) : LinkTarget
}

/** A link token is ready: the screen opens Plaid Link with it once, then reports back. */
@Immutable
data class PendingPlaidLink(val linkToken: String, val fixItemId: String?)

@Immutable
data class PlaidLinkState(
    /** Creating a link token for this target (show "Opening Plaid…" on its button). */
    val preparing: LinkTarget? = null,
    val pending: PendingPlaidLink? = null,
    /** One-off result text for a snackbar; cleared with [PlaidLinkController.messageShown]. */
    val message: UiMessage? = null,
)

/**
 * The Plaid Link flow (link token → Link → exchange / re-auth complete), shared by every screen that
 * can start it (Accounts, Overview). It runs in the app scope so linking finishes even if the screen
 * that started it is left. A screen calls [link] / [fix], opens Link from [PlaidLinkState.pending]
 * via `rememberPlaidLinkLauncher` (then [launched]), and reports back with [finished].
 */
class PlaidLinkController(
    private val connections: ConnectionsRepository,
    private val scope: CoroutineScope,
    /** False behind App lock: Link must not open over it. */
    appOpen: Flow<Boolean> = flowOf(true),
) {
    private val _state = MutableStateFlow(PlaidLinkState())

    /** A link token that arrives while the app is locked waits here; until then the flow still reads as preparing. */
    val state: StateFlow<PlaidLinkState> = combine(_state, appOpen) { s, open -> if (open) s else s.held() }
        .stateIn(scope, SharingStarted.Eagerly, PlaidLinkState())

    private fun PlaidLinkState.held() = pending?.let { p ->
        copy(preparing = p.fixItemId?.let(LinkTarget::Fix) ?: LinkTarget.NewAccount, pending = null)
    } ?: this

    /** Which flow the Plaid Link that's open right now belongs to. */
    private var inFlight: LinkTarget? = null

    fun link() = prepare(LinkTarget.NewAccount)
    fun fix(itemId: String) = prepare(LinkTarget.Fix(itemId))

    fun launched() = _state.update { it.copy(pending = null) }
    fun messageShown() = _state.update { it.copy(message = null) }

    private fun prepare(target: LinkTarget) {
        if (_state.value.preparing != null || inFlight != null) return
        _state.update { it.copy(preparing = target) }
        scope.launch {
            val fixId = (target as? LinkTarget.Fix)?.itemId
            when (val r = connections.createLinkToken(fixItemId = fixId, androidPackageName = BuildConfig.APPLICATION_ID)) {
                is ApiResult.Ok -> {
                    inFlight = target
                    _state.update { it.copy(preparing = null, pending = PendingPlaidLink(r.value, fixId)) }
                }
                is ApiResult.Err -> _state.update { it.copy(preparing = null, message = UiMessage.error(r.error.message)) }
            }
        }
    }

    fun finished(outcome: PlaidLinkOutcome) {
        val target = inFlight
        inFlight = null
        when (outcome) {
            is PlaidLinkOutcome.Exited -> outcome.errorMessage?.let { msg -> _state.update { it.copy(message = UiMessage.error(msg)) } }
            is PlaidLinkOutcome.Success -> scope.launch {
                val message = when (target) {
                    is LinkTarget.Fix -> when (val r = connections.reauthComplete(target.itemId)) {
                        is ApiResult.Ok -> UiMessage(UiText.res(R.string.accounts_fixed))
                        is ApiResult.Err -> UiMessage.error(r.error.message)
                    }
                    else -> when (val r = connections.exchange(outcome.publicToken, outcome.institutionId, outcome.institutionName, outcome.accounts)) {
                        is ApiResult.Ok -> UiMessage(UiText.res(R.string.accounts_linked, outcome.institutionName ?: UiText.res(R.string.accounts_linked_bank_fallback)))
                        is ApiResult.Err -> UiMessage.error(r.error.message)
                    }
                }
                _state.update { it.copy(message = message) }
            }
        }
    }
}
