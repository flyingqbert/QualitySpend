package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.CreateCategoryRequest
import com.qualityspend.shared.api.UpdateCategoryRequest
import org.postgresql.util.PSQLException
import java.time.LocalDate
import java.util.UUID

class CategoryService(private val db: Db) {

    suspend fun list(userId: UUID, includeArchived: Boolean): List<CategoryDto> = db.tx {
        query(
            """SELECT id, name, position, monthly_budget_cents, rollover, archived FROM categories
               WHERE user_id = ? AND (? OR NOT archived) ORDER BY archived, position, name""",
            userId, includeArchived,
        ) {
            CategoryDto(
                id = it.uuid("id").toString(),
                name = it.getString("name"),
                position = it.getInt("position"),
                monthlyBudgetCents = it.longOrNull("monthly_budget_cents"),
                rollover = it.getBoolean("rollover"),
                archived = it.getBoolean("archived"),
            )
        }
    }

    suspend fun create(userId: UUID, req: CreateCategoryRequest): CategoryDto {
        val name = cleanName(req.name)
        validateBudget(req.monthlyBudgetCents)
        val id = db.tx {
            uniqueName {
                one(
                    """INSERT INTO categories (user_id, name, position, monthly_budget_cents, rollover)
                       VALUES (?, ?, (SELECT coalesce(max(position) + 1, 0) FROM categories WHERE user_id = ?), ?, ?)
                       RETURNING id""",
                    userId, name, userId, req.monthlyBudgetCents, req.rollover,
                ) { it.uuid("id") }!!
            }
        }
        return get(userId, id)
    }

    suspend fun update(userId: UUID, id: UUID, req: UpdateCategoryRequest): CategoryDto {
        val name = req.name?.let(::cleanName)
        validateBudget(req.monthlyBudgetCents)
        db.tx {
            requireOwned(Owned.CATEGORY, id, userId)
            uniqueName {
                if (name != null) update("UPDATE categories SET name = ? WHERE id = ?", name, id)
            }
            when {
                req.clearBudget -> update("UPDATE categories SET monthly_budget_cents = NULL WHERE id = ?", id)
                req.monthlyBudgetCents != null ->
                    update("UPDATE categories SET monthly_budget_cents = ? WHERE id = ?", req.monthlyBudgetCents, id)
            }
            req.rollover?.let { update("UPDATE categories SET rollover = ? WHERE id = ?", it, id) }
            // Archiving hides a category from pickers and budgets; its past transactions keep it.
            req.archived?.let { update("UPDATE categories SET archived = ? WHERE id = ?", it, id) }
        }
        return get(userId, id)
    }

    /** Sets the order categories are shown in. [ids] must list every one of the user's categories. */
    suspend fun reorder(userId: UUID, ids: List<String>) = db.tx {
        val parsed = requireAllOwned(Owned.CATEGORY, ids, userId, "ids")
        val total = one("SELECT count(*) AS n FROM categories WHERE user_id = ?", userId) { it.getInt("n") } ?: 0
        if (parsed.size != total) throw badRequest("ids must list all $total categories once")
        parsed.forEachIndexed { i, id -> update("UPDATE categories SET position = ? WHERE id = ?", i, id) }
    }

    /**
     * Merges [sourceId] into [targetId]: transactions, split lines and rules move to the target,
     * the source's default monthly budget is added to the target's, and the source is deleted.
     * Manual choices stay manual — they just point at the merged category.
     */
    suspend fun merge(userId: UUID, sourceId: UUID, targetId: UUID) = db.tx {
        if (sourceId == targetId) throw badRequest("Can't merge a category into itself")
        requireOwned(Owned.CATEGORY, sourceId, userId)
        requireOwned(Owned.CATEGORY, targetId, userId)
        if (exists("SELECT 1 FROM categories WHERE id = ? AND archived", targetId)) {
            throw badRequest("Can't merge into an archived category")
        }
        update("UPDATE transactions SET category_id = ?, updated_at = now() WHERE category_id = ?", targetId, sourceId)
        update("UPDATE splits SET category_id = ? WHERE category_id = ?", targetId, sourceId)
        update("UPDATE rules SET category_id = ? WHERE category_id = ?", targetId, sourceId)
        mergeMonthBudgets(sourceId, targetId)
        update(
            """UPDATE categories t SET monthly_budget_cents = CASE
                   WHEN s.monthly_budget_cents IS NULL THEN t.monthly_budget_cents
                   ELSE coalesce(t.monthly_budget_cents, 0) + s.monthly_budget_cents END
               FROM categories s WHERE t.id = ? AND s.id = ?""",
            targetId, sourceId,
        )
        update("DELETE FROM categories WHERE id = ?", sourceId)
    }

    /**
     * Before a merge deletes the source (and its overrides, by cascade): for every month either category
     * overrides, the target gets an override equal to both categories' budgets for that month added up.
     * A month where neither has a budget stays "No budget". Must run before the defaults are summed.
     */
    private fun Tx.mergeMonthBudgets(sourceId: UUID, targetId: UUID) {
        val defaults = query("SELECT id, monthly_budget_cents FROM categories WHERE id = ANY(?)", uuids(listOf(sourceId, targetId))) {
            it.uuid("id") to it.longOrNull("monthly_budget_cents")
        }.toMap()
        val overrides = query("SELECT category_id, month, amount_cents FROM budgets WHERE category_id = ANY(?)", uuids(listOf(sourceId, targetId))) {
            (it.uuid("category_id") to it.date("month")) to it.longOrNull("amount_cents")
        }.toMap()
        fun budget(id: UUID, month: LocalDate): Long? =
            if ((id to month) in overrides) overrides[id to month] else defaults[id]
        for (month in overrides.keys.map { it.second }.toSet()) {
            val parts = listOfNotNull(budget(targetId, month), budget(sourceId, month))
            update(
                """INSERT INTO budgets (category_id, month, amount_cents) VALUES (?, ?, ?)
                   ON CONFLICT (category_id, month) DO UPDATE SET amount_cents = excluded.amount_cents""",
                targetId, month, parts.takeIf { it.isNotEmpty() }?.sum(),
            )
        }
    }

    private suspend fun get(userId: UUID, id: UUID): CategoryDto =
        list(userId, includeArchived = true).first { it.id == id.toString() }

    private fun cleanName(raw: String): String {
        val n = normalizeName(raw)
        if (n.isEmpty() || n.length > 60) throw badRequest("Category name must be 1–60 characters", field = "name")
        if (n.equals("Uncategorized", ignoreCase = true)) throw badRequest("\"Uncategorized\" is reserved", field = "name")
        return n
    }

    private fun validateBudget(cents: Long?) {
        if (cents != null && cents < 0) throw badRequest("Budget can't be negative", field = "monthlyBudgetCents")
    }
}

/** Trims and collapses inner whitespace, so "  Dining   out " and "Dining out" are the same name. */
internal fun normalizeName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

/** Turns a unique-name violation into a 409 the app can show next to the name field. */
internal inline fun <T> Tx.uniqueName(block: Tx.() -> T): T =
    try {
        block()
    } catch (e: PSQLException) {
        if (e.sqlState == "23505") throw conflict("That name is already used", "duplicate_name") else throw e
    }
