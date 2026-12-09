package com.qualityspend.app.feature.family

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.familyRows
import com.qualityspend.shared.model.Family
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

typealias FamilyPersonRow = com.qualityspend.shared.display.FamilyPersonRow
typealias FamilyInviteRow = com.qualityspend.shared.display.FamilyInviteRow
typealias CreatedInviteModel = com.qualityspend.shared.display.CreatedInviteModel

/** Invite someone sheet: the email step until [created], then the code step. */
@Immutable
data class InviteForm(
    val email: String = "",
    val error: UiText? = null,
    val creating: Boolean = false,
    val created: CreatedInviteModel? = null,
)

/** A confirm dialog on the Family screen. */
sealed interface FamilyConfirm {
    data class Remove(val id: String, val name: String) : FamilyConfirm
    data class Leave(val ownerName: String) : FamilyConfirm
}

@Immutable
data class FamilyUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val people: List<FamilyPersonRow> = emptyList(),
    /** Pending invites (owner only). */
    val invites: List<FamilyInviteRow> = emptyList(),
    /** The family's owner's name ("Matt"), for a member's note and Leave. */
    val ownerName: String = "",
    /** Invite someone, Remove, Withdraw. */
    val canManageFamily: Boolean = false,
    /** "Join a family": an owner with nobody else in their family (with members the server refuses). */
    val showJoin: Boolean = false,
    /** A member: Leave family. */
    val canLeave: Boolean = false,
    val invite: InviteForm? = null,
    val confirm: FamilyConfirm? = null,
    val leaving: Boolean = false,
    /** The person left: the Route goes back to Overview. */
    val left: Boolean = false,
    val message: UiMessage? = null,
)

sealed interface FamilyAction {
    data object Retry : FamilyAction
    data object OpenInvite : FamilyAction
    data object CloseInvite : FamilyAction
    data class EditInviteEmail(val email: String) : FamilyAction
    data object CreateInvite : FamilyAction
    data class WithdrawInvite(val id: String) : FamilyAction
    data class RequestRemove(val id: String) : FamilyAction
    data object RequestLeave : FamilyAction
    data object DismissConfirm : FamilyAction
    data object Confirm : FamilyAction
    data object MessageShown : FamilyAction
}

/** Pure mapping, shared by the ViewModel, previews and snapshot tests. */
fun familyUiState(
    family: Loadable<Family>,
    now: Instant,
    timeZone: TimeZone,
    local: FamilyUiState = FamilyUiState(),
): FamilyUiState {
    val f = family.value
    val base = local.copy(
        loading = f == null && family.error == null,
        error = if (f == null) family.error?.readMessage else null,
        staleError = if (f != null) family.error?.readMessage else null,
    )
    if (f == null) return base
    val r = familyRows(f, now, timeZone)
    return base.copy(
        people = r.people,
        invites = r.invites,
        ownerName = r.ownerName,
        canManageFamily = r.canManageFamily,
        showJoin = r.showJoin,
        canLeave = r.canLeave,
    )
}
