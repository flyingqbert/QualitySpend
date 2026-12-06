package com.qualityspend.shared.repo

import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.model.CreatedInvite
import com.qualityspend.shared.model.Family
import com.qualityspend.shared.model.FamilyInvite
import com.qualityspend.shared.model.FamilyMember
import com.qualityspend.shared.model.toDomain
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Puts [invite] in the list, replacing a pending one for the same email (the server replaces it too). */
internal fun Family.withInvite(invite: FamilyInvite): Family =
    copy(invites = invites.filterNot { it.id == invite.id || it.email.equals(invite.email, ignoreCase = true) } + invite)

/** Puts a removed invite back after a failed withdraw, unless something newer already holds its place. */
internal fun Family.restoringInvite(invite: FamilyInvite, index: Int): Family =
    if (invites.any { it.id == invite.id || it.email.equals(invite.email, ignoreCase = true) }) this
    else copy(invites = invites.toMutableList().apply { add(index.coerceIn(0, size), invite) })

internal fun Family.restoringMember(member: FamilyMember, index: Int): Family =
    if (members.any { it.id == member.id }) this
    else copy(members = members.toMutableList().apply { add(index.coerceIn(0, size), member) })

internal class FamilyRepositoryImpl(
    private val api: QualitySpendApi,
    private val session: SessionRepository,
    private val coordinator: CacheCoordinator,
) : FamilyRepository {
    private val state = MutableStateFlow(Loadable<Family>())
    override val family: StateFlow<Loadable<Family>> = state.asStateFlow()

    init {
        coordinator.onClear { state.value = Loadable() }
    }

    private fun edit(f: (Family) -> Family) = state.update { s -> s.copy(value = s.value?.let(f)) }

    override suspend fun refresh(): ApiResult<Family> = state.loadFrom(coordinator) { api.family().map { it.toDomain() } }

    override suspend fun invite(email: String): ApiResult<CreatedInvite> =
        api.createInvite(email.trim()).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) edit { it.withInvite(r.value.invite) }
        }

    override suspend fun cancelInvite(id: String): ApiResult<Unit> {
        val list = state.value.value?.invites.orEmpty()
        val index = list.indexOfFirst { it.id == id }
        val removed = list.getOrNull(index)
        edit { f -> f.copy(invites = f.invites.filterNot { it.id == id }) }
        return api.cancelInvite(id).also { r ->
            if (r is ApiResult.Err && removed != null && r.error !is AppError.NotFound) edit { it.restoringInvite(removed, index) }
        }
    }

    override suspend fun removeMember(personId: String): ApiResult<Unit> {
        val list = state.value.value?.members.orEmpty()
        val index = list.indexOfFirst { it.id == personId }
        val removed = list.getOrNull(index)
        edit { f -> f.copy(members = f.members.filterNot { it.id == personId }) }
        return api.removeMember(personId).also { r ->
            if (r is ApiResult.Err && removed != null && r.error !is AppError.NotFound) edit { it.restoringMember(removed, index) }
        }
    }

    override suspend fun join(code: String): ApiResult<Family> {
        val normalized = InviteCodes.normalize(code) ?: return ApiResult.Err(AppError.InvalidCode())
        return api.joinFamily(normalized).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) dataSwapped(r.value)
        }
    }

    override suspend fun leave(): ApiResult<Unit> =
        api.leaveFamily().also { r -> if (r is ApiResult.Ok) dataSwapped(null) }

    /**
     * Everything cached belonged to the old data owner: drop it all, keep the new family if known, reload who's signed in
     * (one retry). If `/me` still fails, join/leave stay Ok (the server already swapped) and `me` keeps its error with no
     * value, so screens gate owner-only controls off ([FamilyCapabilities.of] a null `me`) and offer retry.
     */
    private suspend fun dataSwapped(family: Family?) {
        coordinator.clearAll()
        if (family != null) state.value = Loadable(family)
        if (session.refreshMe() is ApiResult.Err) session.refreshMe()
    }
}
