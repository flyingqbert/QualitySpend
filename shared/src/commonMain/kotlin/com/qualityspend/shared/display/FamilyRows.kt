package com.qualityspend.shared.display

import com.qualityspend.shared.model.CreatedInvite
import com.qualityspend.shared.model.Family
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Family screen mappers (Android `FamilyUiState` and iOS `FamilyModel`). */

/** One person in the family: the owner first, then members oldest first. */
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

data class FamilyInviteRow(val id: String, val email: String, /** "Expires in 6 days" */ val expiry: String)

/** The created invite, shown once: the code, its QR (the join link) and Share. */
data class CreatedInviteModel(
    val email: String,
    /** "K7MP-2QXR" */
    val code: String,
    /** The QR payload and what Share sends. */
    val joinUrl: String,
    /** "Expires in 7 days" */
    val expiry: String,
)

fun CreatedInvite.toModel(now: Instant) = CreatedInviteModel(
    email = email,
    code = InviteCodes.format(code) ?: code,
    joinUrl = joinUrl,
    expiry = FamilyDisplay.expiryText(expiresAt, now),
)

/** What the Family screen shows for a loaded [Family]. */
data class FamilyRows(
    val people: List<FamilyPersonRow>,
    /** Pending invites (owner only). */
    val invites: List<FamilyInviteRow>,
    /** The family's owner's name ("Matt"), for a member's note and Leave. */
    val ownerName: String,
    /** Invite someone, Remove, Withdraw. */
    val canManageFamily: Boolean,
    /** "Join a family": an owner with nobody else in their family (with members the server refuses). */
    val showJoin: Boolean,
    /** A member: Leave family. */
    val canLeave: Boolean,
)

fun familyRows(f: Family, now: Instant, timeZone: TimeZone): FamilyRows {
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
    return FamilyRows(
        people = listOf(owner) + members,
        invites = if (caps.canManageFamily) f.invites.map { FamilyInviteRow(it.id, it.email, FamilyDisplay.expiryText(it.expiresAt, now)) } else emptyList(),
        ownerName = f.owner.displayName,
        canManageFamily = caps.canManageFamily,
        showJoin = caps.canJoinFamily && f.members.isEmpty(),
        canLeave = caps.canLeaveFamily,
    )
}
