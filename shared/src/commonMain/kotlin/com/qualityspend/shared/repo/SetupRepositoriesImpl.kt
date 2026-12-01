package com.qualityspend.shared.repo

import com.qualityspend.shared.model.sameCondition
import com.qualityspend.shared.api.CreateCategoryRequest
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.UpdateCategoryRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.ApplyResult
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.RuleSaved
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

internal class CategoriesRepositoryImpl(
    private val api: QualitySpendApi,
    private val store: TransactionStore,
    private val coordinator: CacheCoordinator,
    scope: CoroutineScope,
) : CategoriesRepository {
    /** Every category, archived too, in display order. */
    private val all = MutableStateFlow(Loadable<List<Category>>())
    override val allCategories: StateFlow<Loadable<List<Category>>> = all.asStateFlow()
    override val categories: StateFlow<Loadable<List<Category>>> = all
        .map { l -> l.copy(value = l.value?.filterNot { it.archived }) }
        .stateIn(scope, SharingStarted.Eagerly, Loadable())

    init {
        coordinator.onClear { all.value = Loadable() }
    }

    override suspend fun refresh(): ApiResult<List<Category>> {
        all.startLoading()
        return api.categories(includeArchived = true).map { l -> l.map { it.toDomain() }.sorted() }.also { r ->
            when (r) {
                is ApiResult.Ok -> all.loaded(r.value)
                is ApiResult.Err -> all.failed(r.error)
            }
        }
    }

    override suspend fun create(name: String, monthlyBudget: Money?, rollover: Boolean): ApiResult<Category> {
        val clash = localNameClash(name, exceptId = null)
        if (clash != null) return ApiResult.Err(clash)
        return api.createCategory(CreateCategoryRequest(name.trim(), monthlyBudget?.cents, rollover)).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) {
                all.update { it.copy(value = (it.value.orEmpty() + r.value).sorted()) }
                coordinator.dataChanged()
            }
        }
    }

    override suspend fun rename(id: String, name: String): ApiResult<Category> {
        localNameClash(name, exceptId = id)?.let { return ApiResult.Err(it) }
        return edit(id, { it.copy(name = name.trim()) }, UpdateCategoryRequest(name = name.trim()))
    }

    override suspend fun setBudget(id: String, monthlyBudget: Money?) = edit(
        id,
        { it.copy(monthlyBudget = monthlyBudget) },
        if (monthlyBudget == null) UpdateCategoryRequest(clearBudget = true) else UpdateCategoryRequest(monthlyBudgetCents = monthlyBudget.cents),
    )

    override suspend fun setRollover(id: String, rollover: Boolean) =
        edit(id, { it.copy(rollover = rollover) }, UpdateCategoryRequest(rollover = rollover))

    override suspend fun setArchived(id: String, archived: Boolean) =
        edit(id, { it.copy(archived = archived) }, UpdateCategoryRequest(archived = archived))

    override suspend fun reorder(ids: List<String>): ApiResult<Unit> {
        val before = all.value.value ?: return api.reorderCategories(ids)
        val pos = ids.withIndex().associate { (i, id) -> id to i }
        all.update { l -> l.copy(value = before.map { c -> c.copy(position = pos[c.id] ?: c.position) }.sorted()) }
        return api.reorderCategories(ids).also { r ->
            when (r) {
                is ApiResult.Ok -> coordinator.dataChanged()
                is ApiResult.Err -> all.update { it.copy(value = before) }
            }
        }
    }

    override suspend fun merge(id: String, intoId: String): ApiResult<Unit> =
        api.mergeCategory(id, intoId).also { r ->
            if (r is ApiResult.Ok) {
                all.update { l -> l.copy(value = l.value?.filterNot { it.id == id }) }
                store.markStale()
                coordinator.dataChanged()
            }
        }

    override fun nameOf(id: String?): String =
        id?.let { all.value.value?.firstOrNull { c -> c.id == it }?.name } ?: Category.UNCATEGORIZED_NAME

    private suspend fun edit(id: String, optimistic: (Category) -> Category, req: UpdateCategoryRequest): ApiResult<Category> {
        val before = all.value.value?.firstOrNull { it.id == id }
        if (before != null) replace(optimistic(before))
        return when (val r = api.updateCategory(id, req).map { it.toDomain() }) {
            is ApiResult.Ok -> {
                replace(r.value)
                coordinator.dataChanged()
                r
            }
            is ApiResult.Err -> {
                if (before != null) replace(before)
                r
            }
        }
    }

    private fun replace(c: Category) = all.update { l -> l.copy(value = l.value?.map { if (it.id == c.id) c else it }?.sorted()) }

    private fun localNameClash(name: String, exceptId: String?): AppError? {
        val n = name.trim()
        if (n.isEmpty()) return AppError.Validation("Give the category a name.")
        if (n.equals(Category.UNCATEGORIZED_NAME, ignoreCase = true)) return AppError.Validation("\"Uncategorized\" is reserved.")
        val taken = all.value.value?.any { it.id != exceptId && it.name.equals(n, ignoreCase = true) } == true
        return if (taken) AppError.DuplicateName("You already have a category called $n.") else null
    }

    private fun List<Category>.sorted() = sortedWith(compareBy<Category> { it.position }.thenBy { it.name })
}

internal class LabelsRepositoryImpl(
    private val api: QualitySpendApi,
    coordinator: CacheCoordinator,
) : LabelsRepository {
    private val _labels = MutableStateFlow(Loadable<List<Label>>())
    override val labels: StateFlow<Loadable<List<Label>>> = _labels.asStateFlow()

    init {
        coordinator.onClear { _labels.value = Loadable() }
    }

    override suspend fun refresh(): ApiResult<List<Label>> {
        _labels.startLoading()
        return api.labels().map { l -> l.map { it.toDomain() } }.also { r ->
            when (r) {
                is ApiResult.Ok -> _labels.loaded(r.value)
                is ApiResult.Err -> _labels.failed(r.error)
            }
        }
    }

    override suspend fun create(name: String): ApiResult<Label> {
        val n = name.trim()
        _labels.value.value?.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { return ApiResult.Ok(it) }
        return api.createLabel(n).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) _labels.update { l -> l.copy(value = (l.value.orEmpty() + r.value).sortedBy { it.name.lowercase() }) }
        }
    }

    override suspend fun delete(id: String): ApiResult<Unit> {
        val before = _labels.value.value
        _labels.update { l -> l.copy(value = before?.filterNot { it.id == id }) }
        return api.deleteLabel(id).also { r -> if (r is ApiResult.Err) _labels.update { it.copy(value = before) } }
    }

    override fun nameOf(id: String): String? = _labels.value.value?.firstOrNull { it.id == id }?.name
}

internal class RulesRepositoryImpl(
    private val api: QualitySpendApi,
    private val store: TransactionStore,
    private val coordinator: CacheCoordinator,
) : RulesRepository {
    private val _rules = MutableStateFlow(Loadable<List<Rule>>())
    override val rules: StateFlow<Loadable<List<Rule>>> = _rules.asStateFlow()

    init {
        coordinator.onClear { _rules.value = Loadable() }
    }

    override suspend fun refresh(): ApiResult<List<Rule>> {
        _rules.startLoading()
        return api.rules().map { l -> l.map { it.toDomain() }.sortedBy { it.position } }.also { r ->
            when (r) {
                is ApiResult.Ok -> _rules.loaded(r.value)
                is ApiResult.Err -> _rules.failed(r.error)
            }
        }
    }

    override suspend fun create(draft: RuleDraft, applyToPast: Boolean): ApiResult<RuleSaved> =
        api.createRule(draft.toRequest(applyToPast)).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) {
                _rules.update { l -> l.copy(value = (l.value.orEmpty() + r.value.rule).sortedBy { it.position }) }
                if (applyToPast) pastChanged()
            }
        }

    override suspend fun update(id: String, draft: RuleDraft, applyToPast: Boolean): ApiResult<RuleSaved> {
        val before = _rules.value.value?.firstOrNull { it.id == id }
        if (before != null) replace(before.copy(field = draft.field, op = draft.op, value = draft.value, categoryId = draft.categoryId, labelIds = draft.labelIds, enabled = draft.enabled))
        return api.updateRule(id, draft.toRequest(applyToPast)).map { it.toDomain() }.also { r ->
            when (r) {
                is ApiResult.Ok -> {
                    replace(r.value.rule)
                    if (applyToPast) pastChanged()
                }
                is ApiResult.Err -> if (before != null) replace(before)
            }
        }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean): ApiResult<RuleSaved> {
        val rule = _rules.value.value?.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        return update(id, rule.toDraft().copy(enabled = enabled))
    }

    override suspend fun delete(id: String): ApiResult<Unit> {
        val before = _rules.value.value
        _rules.update { l -> l.copy(value = before?.filterNot { it.id == id }) }
        return api.deleteRule(id).also { r -> if (r is ApiResult.Err) _rules.update { it.copy(value = before) } }
    }

    override suspend fun reorder(ids: List<String>): ApiResult<Unit> {
        val before = _rules.value.value
        val pos = ids.withIndex().associate { (i, id) -> id to i }
        _rules.update { l -> l.copy(value = before?.map { it.copy(position = pos[it.id] ?: it.position) }?.sortedBy { it.position }) }
        return api.reorderRules(ids).also { r -> if (r is ApiResult.Err) _rules.update { it.copy(value = before) } }
    }

    override suspend fun applyToPast(id: String): ApiResult<ApplyResult> =
        api.applyRule(id).map { it.toDomain() }.also { r -> if (r is ApiResult.Ok) pastChanged() }

    override suspend fun applyAll(): ApiResult<ApplyResult> =
        api.applyAllRules().map { it.toDomain() }.also { r -> if (r is ApiResult.Ok) pastChanged() }

    /** Updates an existing "Merchant is X" rule (keeping its labels) instead of adding a duplicate. */
    override suspend fun alwaysCategorize(merchant: String, categoryId: String): ApiResult<RuleSaved> {
        if (_rules.value.value == null) refresh()
        val existing = _rules.value.value?.sameCondition(RuleField.Merchant, RuleOp.Is, merchant)
        return if (existing != null) {
            update(existing.id, existing.toDraft().copy(categoryId = categoryId, enabled = true), applyToPast = true)
        } else {
            create(RuleDraft(RuleField.Merchant, RuleOp.Is, merchant.trim(), categoryId), applyToPast = true)
        }
    }

    private fun pastChanged() {
        store.markStale()
        coordinator.dataChanged()
    }

    private fun replace(rule: Rule) = _rules.update { l -> l.copy(value = l.value?.map { if (it.id == rule.id) rule else it }) }
}
