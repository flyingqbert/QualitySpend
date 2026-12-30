package com.qualityspend.shared.fake

import com.qualityspend.shared.model.sameCondition
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.ApplyResult
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.RuleSaved
import com.qualityspend.shared.repo.RulesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeRulesRepository(private val b: FakeBackend) : RulesRepository {
    private val flow = MutableStateFlow(Loadable(b.rules.value))
    override val rules: StateFlow<Loadable<List<Rule>>> = flow.asStateFlow()
    /** Files nothing here, but like the real one it closes an open bulk Undo. */
    private fun ranOverPast(): ApplyResult = ApplyResult(0, 0).also { b.bulk.allEdited() }
    private fun publish() { flow.update { Loadable(b.rules.value.sortedBy { it.position }) } }

    override suspend fun refresh() = ok(b.rules.value).also { publish() }
    override suspend fun create(draft: RuleDraft, applyToPast: Boolean): ApiResult<RuleSaved> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (b.rules.value.sameCondition(draft.field, draft.op, draft.value) != null) return ApiResult.Err(AppError.DuplicateRule())
        val r = Rule(b.newId("rule"), draft.field, draft.op, draft.value, draft.categoryId, draft.labelIds, b.rules.value.size, draft.enabled)
        b.rules.update { it + r }
        publish()
        return ok(RuleSaved(r, if (applyToPast) ranOverPast() else null))
    }
    override suspend fun update(id: String, draft: RuleDraft, applyToPast: Boolean): ApiResult<RuleSaved> {
        val old = b.rules.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        if (b.rules.value.sameCondition(draft.field, draft.op, draft.value, exceptId = id) != null) return ApiResult.Err(AppError.DuplicateRule())
        val r = old.copy(field = draft.field, op = draft.op, value = draft.value, categoryId = draft.categoryId, labelIds = draft.labelIds, enabled = draft.enabled)
        b.rules.update { l -> l.map { if (it.id == id) r else it } }
        publish()
        return ok(RuleSaved(r, if (applyToPast) ranOverPast() else null))
    }
    override suspend fun setEnabled(id: String, enabled: Boolean): ApiResult<RuleSaved> {
        val old = b.rules.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        return update(id, old.toDraft().copy(enabled = enabled))
    }
    override suspend fun delete(id: String): ApiResult<Unit> {
        b.rules.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override suspend fun reorder(ids: List<String>): ApiResult<Unit> {
        b.rules.update { l -> l.map { r -> r.copy(position = ids.indexOf(r.id).takeIf { it >= 0 } ?: r.position) } }
        publish()
        return ok(Unit)
    }
    override suspend fun applyToPast(id: String) = ok(ranOverPast())
    override suspend fun applyAll(): ApiResult<ApplyResult> = b.takeFailure()?.let { ApiResult.Err(it) } ?: ok(ranOverPast())
    override suspend fun alwaysCategorize(merchant: String, categoryId: String): ApiResult<RuleSaved> {
        val existing = b.rules.value.sameCondition(RuleField.Merchant, RuleOp.Is, merchant)
        return if (existing != null) update(existing.id, existing.toDraft().copy(categoryId = categoryId, enabled = true), applyToPast = true)
        else create(RuleDraft(RuleField.Merchant, RuleOp.Is, merchant.trim(), categoryId), applyToPast = true)
    }
}
