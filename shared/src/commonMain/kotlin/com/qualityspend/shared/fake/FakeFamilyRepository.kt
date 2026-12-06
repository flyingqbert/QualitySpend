package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.model.CreatedInvite
import com.qualityspend.shared.model.Family
import com.qualityspend.shared.model.FamilyMember
import com.qualityspend.shared.model.FamilyPerson
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.repo.FamilyRepository
import com.qualityspend.shared.repo.withInvite
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Duration.Companion.days

/**
 * In-memory family with the server's rules: owner-only actions fail with `OwnerOnly` for a member, a join needs no
 * members and no linked banks (the sample data has banks, so `join` answers `HasBanks` unless they're removed).
 */
internal class FakeFamilyRepository(private val b: FakeBackend) : FamilyRepository {
    override val family: StateFlow<Loadable<Family>> = b.familyState.asStateFlow()
    private val current: Family get() = b.familyState.value.value ?: b.data.family
    private fun put(f: Family) { b.familyState.value = Loadable(f) }
    private fun ownerOnly(): AppError? = if (current.role != FamilyRole.Owner) AppError.OwnerOnly() else null

    override suspend fun refresh(): ApiResult<Family> = ok(current)

    override suspend fun invite(email: String): ApiResult<CreatedInvite> {
        ownerOnly()?.let { return ApiResult.Err(it) }
        val e = email.trim().lowercase()
        if (e.length < 3 || '@' !in e) return ApiResult.Err(AppError.Validation("Enter an email address", "email"))
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (current.members.any { it.email.equals(e, ignoreCase = true) }) {
            return ApiResult.Err(AppError.AlreadyMember("$e is already in your family"))
        }
        val code = FakeQualitySpendData.INVITE_CODE
        val created = CreatedInvite(b.newId("invite"), e, code, InviteCodes.JOIN_URL + code, b.data.now + 7.days)
        put(current.withInvite(created.invite))
        return ok(created)
    }

    override suspend fun cancelInvite(id: String): ApiResult<Unit> {
        ownerOnly()?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (current.invites.none { it.id == id }) return ApiResult.Err(AppError.NotFound())
        put(current.copy(invites = current.invites.filterNot { it.id == id }))
        return ok(Unit)
    }

    override suspend fun removeMember(personId: String): ApiResult<Unit> {
        ownerOnly()?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (current.members.none { it.id == personId }) return ApiResult.Err(AppError.NotFound())
        put(current.copy(members = current.members.filterNot { it.id == personId }))
        return ok(Unit)
    }

    override suspend fun join(code: String): ApiResult<Family> {
        InviteCodes.normalize(code) ?: return ApiResult.Err(AppError.InvalidCode())
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val f = current
        if (f.role == FamilyRole.Member) return ApiResult.Err(AppError.AlreadyMember("You're already in a family. Leave it first."))
        if (f.members.isNotEmpty()) return ApiResult.Err(AppError.Validation("People have joined your family. Remove them first."))
        if (b.connections.value.isNotEmpty()) return ApiResult.Err(AppError.HasBanks())
        val me = b.meState.value.value ?: b.data.me
        val joined = Family(
            role = FamilyRole.Member,
            owner = FamilyPerson("user-alex", "Alex", "alex@example.com", isYou = false),
            members = listOf(FamilyMember(me.userId, me.displayName, me.email, b.data.now, isYou = true)),
            invites = emptyList(),
        )
        b.setFamily(joined)
        return ok(joined)
    }

    override suspend fun leave(): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (current.role != FamilyRole.Member) return ApiResult.Err(AppError.Validation("You aren't in someone else's family."))
        val me = b.meState.value.value ?: b.data.me
        put(Family(FamilyRole.Owner, FamilyPerson(me.userId, me.displayName, me.email, isYou = true), emptyList(), emptyList()))
        b.meState.value = Loadable(me.copy(role = FamilyRole.Owner, familyOwnerName = null))
        return ok(Unit)
    }
}
