package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.problem
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.repo.TWO_PEOPLE_MAX
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeRetirementRepository(private val b: FakeBackend) : RetirementRepository {
    override val retirement: StateFlow<Loadable<Retirement>> = b.retirementState.asStateFlow()
    private val current: Retirement get() = b.retirementState.value.value ?: Retirement()

    private fun put(f: (Retirement) -> Retirement) = b.retirementState.update { Loadable(f(it.value ?: Retirement())) }
    private fun find(id: String) = current.person(id)
    private fun replace(p: RetirementPerson) = put { r -> r.copy(people = r.people.map { if (it.id == p.id) p else it }) }

    override suspend fun refresh() = ok(current)

    override suspend fun updateSettings(settings: RetirementSettings): ApiResult<RetirementSettings> {
        RetirementMath.problem(settings)?.let { return ApiResult.Err(AppError.Validation(it)) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        put { it.copy(settings = settings) }
        return ok(settings)
    }

    override suspend fun addPerson(draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
        draft.problem(b.clock)?.let { return ApiResult.Err(it) }
        if (!current.canAddPerson) return ApiResult.Err(TWO_PEOPLE_MAX)
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val position = (0 until RetirementMath.MAX_PEOPLE).first { pos -> current.people.none { it.position == pos } }
        val p = RetirementPerson(
            b.newId("person"), position, draft.name.trim(), draft.birthMonth, draft.salary, draft.contributionBp, draft.matchBp,
            draft.matchUpToBp, draft.pensionBp, draft.balance, b.data.now, draft.stopWorkMonth, draft.withdrawalAge, draft.retirementYears,
            draft.contributionKind, draft.contributionMonthly, draft.matchKind, draft.matchMonthly,
        )
        put { r -> r.copy(people = (r.people + p).sortedBy { it.position }) }
        return ok(p)
    }

    override suspend fun updatePerson(id: String, draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
        draft.problem(b.clock)?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val p = find(id)?.edited(draft, b.data.now) ?: return ApiResult.Err(AppError.NotFound())
        replace(p)
        return ok(p)
    }

    override suspend fun setBalance(id: String, balance: Money): ApiResult<RetirementPerson> {
        if (balance.cents !in 0..RetirementMath.MAX_CENTS) return ApiResult.Err(AppError.Validation("Check the balance."))
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val p = find(id)?.copy(balance = balance, balanceUpdatedAt = b.data.now) ?: return ApiResult.Err(AppError.NotFound())
        replace(p)
        return ok(p)
    }

    override suspend fun deletePerson(id: String): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (find(id) == null) return ApiResult.Err(AppError.NotFound())
        put { r -> r.copy(people = r.people.filterNot { it.id == id }) }
        return ok(Unit)
    }
}
