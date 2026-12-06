package com.qualityspend.app.feature.family

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.FamilyDisplay
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.model.CreatedInvite
import com.qualityspend.shared.model.Family
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One person in the family: the owner first, then members oldest first. */
@Immutable
data class FamilyPersonRow(
    val id: String,
    val name: String,
    /** Shown under the name when it isn't already the name. */
    val email: String?,
    /** A member's join date ("Nov 20"), shown as "Joined Nov 20"; null for the owner. */
    val joined: String?,
    val isYou: Boolean,
    val isOwner: Boolean,
    /** The owner's view of a member: a Remove button. */
    val canRemove: Boolean,
)

@Immutable
data class FamilyInviteRow(val id: String, val email: String, /** "Expires in 6 days" */ val expiry: String)

/** The created invite, shown once: the code, its QR (the join link) and Share. */
@Immutable
data class CreatedInviteModel(
    val email: String,
    /** "K7MP-2QXR" */
    val code: String,
    /** The QR payload and what Share sends. */
    val joinUrl: String,
    /** "Expires in 7 days" */
    val expiry: String,
)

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

fun CreatedInvite.toModel(now: Instant) = CreatedInviteModel(
    email = email,
    code = InviteCodes.format(code) ?: code,
    joinUrl = joinUrl,
    expiry = FamilyDisplay.expiryText(expiresAt, now),
)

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
    val caps = f.capabilities
    val owner = FamilyPersonRow(
        id = f.owner.id,
        name = f.owner.displayName,
        email = f.owner.email?.takeIf { f.owner.name != null },
        joined = null,
        isYou = f.owner.isYou,
        isOwner = true,
        canRemove = false,
    )
    val members = f.members.map { m ->
        FamilyPersonRow(
            id = m.id,
            name = m.displayName,
            email = m.email?.takeIf { m.name != null },
            joined = Formatters.shortDate(m.joinedAt.toLocalDateTime(timeZone).date),
            isYou = m.isYou,
            isOwner = false,
            canRemove = caps.canManageFamily && !m.isYou,
        )
    }
    return base.copy(
        people = listOf(owner) + members,
        invites = if (caps.canManageFamily) f.invites.map { FamilyInviteRow(it.id, it.email, FamilyDisplay.expiryText(it.expiresAt, now)) } else emptyList(),
        ownerName = f.owner.displayName,
        canManageFamily = caps.canManageFamily,
        showJoin = caps.canJoinFamily && f.members.isEmpty(),
        canLeave = caps.canLeaveFamily,
    )
}
