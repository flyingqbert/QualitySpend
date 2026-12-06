package com.qualityspend.shared.repo

import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.UpdateRetirementPersonRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.changesFrom
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.toCreateRequest
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toUpdateRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.yearMonth

/** Validation shared by the real and fake repositories (the server checks the same). */
internal fun RetirementPersonDraft.problem(clock: AppClock): AppError? =
    RetirementMath.problem(this, clock.today().yearMonth)?.let { AppError.Validation(it) }

internal fun RetirementSettings.problem(): AppError? = RetirementMath.problem(this)?.let { AppError.Validation(it) }

internal val TWO_PEOPLE_MAX = AppError.Validation("Two people max.")

internal class RetirementRepositoryImpl(
    private val api: QualitySpendApi,
    private val clock: AppClock,
    private val coordinator: CacheCoordinator,
) : RetirementRepository {
    private val state = MutableStateFlow(Loadable<Retirement>())
    override val retirement: StateFlow<Loadable<Retirement>> = state.asStateFlow()

    init {
        coordinator.onClear { state.value = Loadable() }
    }

    override suspend fun refresh(): ApiResult<Retirement> = state.loadFrom(coordinator) { api.retirement().map { it.toDomain() } }

    override suspend fun updateSettings(settings: RetirementSettings): ApiResult<RetirementSettings> {
        settings.problem()?.let { return ApiResult.Err(it) }
        val before = state.value.value?.settings
        if (before == settings) return ApiResult.Ok(settings)
        val req = UpdateRetirementSettingsRequest(
            roiBeforeBp = settings.roiBeforeBp.takeIf { before == null || it != before.roiBeforeBp },
            roiAfterBp = settings.roiAfterBp.takeIf { before == null || it != before.roiAfterBp },
            taxRateBp = settings.taxRateBp.takeIf { before == null || it != before.taxRateBp },
        )
        setSettings(settings)
        return when (val r = api.updateRetirementSettings(req).map { it.toDomain() }) {
            is ApiResult.Ok -> { setSettings(r.value); r }
            is ApiResult.Err -> {
                // Only if nothing newer replaced it (a later slider release wins).
                if (before != null) state.update { s -> s.copy(value = s.value?.let { if (it.settings == settings) it.copy(settings = before) else it }) }
                r
            }
        }
    }

    override suspend fun addPerson(draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
        draft.problem(clock)?.let { return ApiResult.Err(it) }
        if (state.value.value?.canAddPerson == false) return ApiResult.Err(TWO_PEOPLE_MAX)
        return api.createRetirementPerson(draft.toCreateRequest()).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) state.update { s -> s.copy(value = s.value?.let { it.copy(people = (it.people.filterNot { p -> p.id == r.value.id } + r.value).sortedBy { p -> p.position }) }) }
        }
    }

    override suspend fun updatePerson(id: String, draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
        draft.problem(clock)?.let { return ApiResult.Err(it) }
        val before = person(id)
        val req = before?.let { draft.changesFrom(it) } ?: draft.toUpdateRequest()
        if (before != null && req == UpdateRetirementPersonRequest()) return ApiResult.Ok(before)
        return edit(id, req) { it.edited(draft, clock.now()) }
    }

    override suspend fun setBalance(id: String, balance: Money): ApiResult<RetirementPerson> {
        if (balance.cents !in 0..RetirementMath.MAX_CENTS) return ApiResult.Err(AppError.Validation("Check the balance."))
        return edit(id, UpdateRetirementPersonRequest(balanceCents = balance.cents)) { it.copy(balance = balance, balanceUpdatedAt = clock.now()) }
    }

    override suspend fun deletePerson(id: String): ApiResult<Unit> {
        val before = person(id)
        state.update { s -> s.copy(value = s.value?.let { it.copy(people = it.people.filterNot { p -> p.id == id }) }) }
        return api.deleteRetirementPerson(id).also { r ->
            if (r is ApiResult.Err && before != null) {
                state.update { s -> s.copy(value = s.value?.let { it.copy(people = (it.people.filterNot { p -> p.id == id } + before).sortedBy { p -> p.position }) }) }
            }
        }
    }

    private suspend fun edit(id: String, req: UpdateRetirementPersonRequest, optimistic: (RetirementPerson) -> RetirementPerson): ApiResult<RetirementPerson> {
        val before = person(id)
        val mine = before?.let(optimistic)
        if (mine != null) replace(mine)
        return when (val r = api.updateRetirementPerson(id, req).map { it.toDomain() }) {
            is ApiResult.Ok -> { replace(r.value); r }
            is ApiResult.Err -> {
                // Only if nothing newer replaced it.
                if (before != null && person(id) == mine) replace(before)
                r
            }
        }
    }

    private fun setSettings(settings: RetirementSettings) =
        state.update { s -> s.copy(value = s.value?.copy(settings = settings)) }

    private fun replace(p: RetirementPerson) =
        state.update { s -> s.copy(value = s.value?.let { it.copy(people = it.people.map { q -> if (q.id == p.id) p else q }) }) }
}
