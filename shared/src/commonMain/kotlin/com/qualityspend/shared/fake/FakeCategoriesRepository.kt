package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.CategoriesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeCategoriesRepository(private val b: FakeBackend) : CategoriesRepository {
    private val all = MutableStateFlow(Loadable(b.cats.value))
    private val active = MutableStateFlow(Loadable(b.cats.value.filterNot { it.archived }))
    override val categories: StateFlow<Loadable<List<Category>>> = active.asStateFlow()
    override val allCategories: StateFlow<Loadable<List<Category>>> = all.asStateFlow()

    private fun publish() {
        all.update { Loadable(b.cats.value.sortedBy { it.position }) }
        active.update { Loadable(b.cats.value.sortedBy { it.position }.filterNot { it.archived }) }
        b.txnsChanged() // budgets and overview follow category edits
    }

    private fun edit(id: String, f: (Category) -> Category): ApiResult<Category> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val c = b.cats.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        val updated = f(c)
        b.cats.update { l -> l.map { if (it.id == id) updated else it } }
        publish()
        return ok(updated)
    }

    private fun clash(name: String, exceptId: String?): AppError? = when {
        name.isBlank() -> AppError.Validation("Give the category a name.")
        name.trim().equals(Category.UNCATEGORIZED_NAME, true) -> AppError.Validation("\"Uncategorized\" is reserved.")
        b.cats.value.any { it.id != exceptId && it.name.equals(name.trim(), true) } -> AppError.DuplicateName("You already have a category called ${name.trim()}.")
        else -> null
    }

    override suspend fun refresh() = ok(b.cats.value).also { publish() }
    override suspend fun create(name: String, monthlyBudget: Money?, rollover: Boolean): ApiResult<Category> {
        b.arrive(FakeCall.Create)
        b.takeFailure()?.let { return ApiResult.Err(it) }
        clash(name, null)?.let { return ApiResult.Err(it) }
        val c = Category(b.newId("cat"), name.trim(), b.cats.value.size, monthlyBudget, rollover, false)
        b.cats.update { it + c }
        publish()
        return ok(c)
    }
    override suspend fun rename(id: String, name: String): ApiResult<Category> {
        clash(name, id)?.let { return ApiResult.Err(it) }
        return edit(id) { it.copy(name = name.trim()) }
    }
    override suspend fun setBudget(id: String, monthlyBudget: Money?) = edit(id) { it.copy(monthlyBudget = monthlyBudget) }
    override suspend fun setRollover(id: String, rollover: Boolean) = edit(id) { it.copy(rollover = rollover) }
    override suspend fun setArchived(id: String, archived: Boolean) = edit(id) { it.copy(archived = archived) }
    override suspend fun reorder(ids: List<String>): ApiResult<Unit> {
        // Like the real one: the categories not listed (archived) follow in their current order.
        b.cats.update { l ->
            val full = ids + l.filter { it.id !in ids }.sortedBy { it.position }.map { it.id }
            l.map { c -> c.copy(position = full.indexOf(c.id)) }
        }
        publish()
        return ok(Unit)
    }
    override suspend fun merge(id: String, intoId: String): ApiResult<Unit> {
        if (id == intoId) return ApiResult.Err(AppError.Validation("Can't merge a category into itself"))
        b.bulk.allEdited()
        b.txns.update { l ->
            l.map { t ->
                t.copy(
                    categoryId = if (t.categoryId == id) intoId else t.categoryId,
                    splits = t.splits.map { s -> if (s.categoryId == id) s.copy(categoryId = intoId) else s },
                )
            }
        }
        b.spentInMonth[intoId] = (b.spentInMonth[intoId] ?: 0L) + (b.spentInMonth.remove(id) ?: 0L)
        b.cats.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override fun nameOf(id: String?): String = id?.let { b.cats.value.firstOrNull { c -> c.id == it }?.name } ?: Category.UNCATEGORIZED_NAME
}
