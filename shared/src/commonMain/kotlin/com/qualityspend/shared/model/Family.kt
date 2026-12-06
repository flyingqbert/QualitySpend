package com.qualityspend.shared.model

import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.FamilyDto
import com.qualityspend.shared.api.FamilyInviteDto
import com.qualityspend.shared.api.FamilyMemberDto
import com.qualityspend.shared.api.FamilyPersonDto
import kotlin.time.Instant

/** Whose data the signed-in person sees. An owner owns it (alone or with a family); a member sees and edits the owner's. */
enum class FamilyRole(val wire: String) {
    Owner("owner"),
    Member("member");

    /** What this role may do; screens check these, never the role. */
    val capabilities: FamilyCapabilities
        get() = when (this) {
            Owner -> FamilyCapabilities(
                canManageBanks = true, canEditAccountSettings = true, canManageFamily = true,
                canJoinFamily = true, canLeaveFamily = false,
            )
            Member -> FamilyCapabilities(
                canManageBanks = false, canEditAccountSettings = false, canManageFamily = false,
                canJoinFamily = false, canLeaveFamily = true,
            )
        }

    companion object {
        /** Lenient: an unknown role from a newer server gets the member's (fewer) capabilities; the server decides anyway. */
        fun from(wire: String?): FamilyRole = when (wire) {
            null, Owner.wire -> Owner
            else -> entries.firstOrNull { it.wire == wire } ?: Member
        }
    }
}

/**
 * The owner-only actions (a member gets 403 `owner_only` → [com.qualityspend.shared.core.AppError.OwnerOnly]).
 * Everything else (review, categorize, split, labels, budgets, rules, goals, bills, retirement, Sync now) both roles may do.
 */
data class FamilyCapabilities(
    /** Link a bank, Fix connection (re-auth), remove a bank. */
    val canManageBanks: Boolean,
    /** Show in QualitySpend, Count in Overview, savings flags, credit limit (`PATCH /v1/accounts/{id}`). */
    val canEditAccountSettings: Boolean,
    /** Invite people, withdraw invites, remove members. */
    val canManageFamily: Boolean,
    /** May enter a code; the server still refuses with linked banks (`HasBanks`) or members (`has_members`). */
    val canJoinFamily: Boolean,
    val canLeaveFamily: Boolean,
) {
    companion object {
        /** The least rights: nothing owner-only, no join or leave. What a screen gets while `me` is loading or failed. */
        val None = FamilyCapabilities(
            canManageBanks = false, canEditAccountSettings = false, canManageFamily = false,
            canJoinFamily = false, canLeaveFamily = false,
        )

        /** [me]'s capabilities, or [None] while `me` is null (loading, failed, or just cleared by a join/leave). */
        fun of(me: Me?): FamilyCapabilities = me?.role?.capabilities ?: None
    }
}

/** `GET /v1/family`. [role] is the caller's; [invites] are pending ones, always empty for a member. */
data class Family(
    val role: FamilyRole,
    val owner: FamilyPerson,
    /** Everyone who joined, oldest first. */
    val members: List<FamilyMember>,
    val invites: List<FamilyInvite>,
) {
    val capabilities: FamilyCapabilities get() = role.capabilities
    /** An owner with members: deleting the account deletes the family's data too (the confirm must say so). */
    val deleteAccountDeletesFamilyData: Boolean get() = role == FamilyRole.Owner && members.isNotEmpty()
}

data class FamilyPerson(val id: String, val name: String?, val email: String?, val isYou: Boolean) {
    /** Name, else email, else "Someone". */
    val displayName: String get() = personName(name, email)
}

data class FamilyMember(val id: String, val name: String?, val email: String?, val joinedAt: Instant, val isYou: Boolean) {
    val displayName: String get() = personName(name, email)
}

data class FamilyInvite(val id: String, val email: String, val expiresAt: Instant)

/** A new invite. [code] is the 8 characters without the dash (shown only now); [joinUrl] is the QR payload. */
data class CreatedInvite(val id: String, val email: String, val code: String, val joinUrl: String, val expiresAt: Instant) {
    val invite: FamilyInvite get() = FamilyInvite(id, email, expiresAt)
}

private fun personName(name: String?, email: String?) =
    name?.trim()?.takeIf { it.isNotEmpty() } ?: email?.trim()?.takeIf { it.isNotEmpty() } ?: "Someone"

internal fun FamilyDto.toDomain() = Family(
    role = FamilyRole.from(role),
    owner = owner.toDomain(),
    members = members.map { it.toDomain() },
    invites = invites.map { it.toDomain() },
)

internal fun FamilyPersonDto.toDomain() = FamilyPerson(id, name, email, isYou)
internal fun FamilyMemberDto.toDomain() = FamilyMember(id, name, email, Instant.parse(joinedAt), isYou)
internal fun FamilyInviteDto.toDomain() = FamilyInvite(id, email, Instant.parse(expiresAt))
internal fun CreatedInviteDto.toDomain() =
    CreatedInvite(id, email, code.filterNot { it == '-' }.uppercase(), joinUrl, Instant.parse(expiresAt))
