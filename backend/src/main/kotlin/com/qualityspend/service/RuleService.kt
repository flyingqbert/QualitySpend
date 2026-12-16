package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.shared.api.ApplyRuleResult
import com.qualityspend.shared.api.RuleDto
import com.qualityspend.shared.api.RuleRequest
import com.qualityspend.toUuidOr400
import java.util.UUID

class RuleService(
    private val db: Db,
    private val categorizer: Categorizer,
    /** Told after apply-to-past and Run all rules commit which category-months they moved spending in (E1). */
    private val notifications: NotificationHooks = NotificationHooks.None,
) {

    suspend fun list(userId: UUID): List<RuleDto> = db.tx { loadRules(userId).map { it.toDto() } }

    suspend fun create(userId: UUID, req: RuleRequest, actor: UUID? = null): Pair<RuleDto, ApplyRuleResult?> {
        val value = RuleEngine.validate(req.field, req.op, req.value)
        val id = db.tx {
            requireNotDuplicate(userId, req.field, req.op, value, exceptId = null)
            val categoryId = req.categoryId?.toUuidOr400("categoryId")?.also { requireOwned(Owned.CATEGORY, it, userId) }
            val labelIds = requireAllOwned(Owned.LABEL, req.labelIds, userId, "labelIds")
            if (categoryId == null && labelIds.isEmpty()) throw badRequest("A rule needs a category or at least one label")
            val id = one(
                """INSERT INTO rules (user_id, field, op, value, category_id, enabled, position)
                   VALUES (?, ?, ?, ?, ?, ?, (SELECT coalesce(max(position) + 1, 0) FROM rules WHERE user_id = ?))
                   RETURNING id""",
                userId, req.field, req.op, value, categoryId, req.enabled, userId,
            ) { it.uuid("id") }!!
            setLabels(id, labelIds)
            id
        }
        val applied = if (req.applyToPast) applyToPast(userId, id, actor) else null
        return get(userId, id) to applied
    }

    suspend fun update(userId: UUID, id: UUID, req: RuleRequest, actor: UUID? = null): Pair<RuleDto, ApplyRuleResult?> {
        val value = RuleEngine.validate(req.field, req.op, req.value)
        db.tx {
            requireOwned(Owned.RULE, id, userId)
            requireNotDuplicate(userId, req.field, req.op, value, exceptId = id)
            val categoryId = req.categoryId?.toUuidOr400("categoryId")?.also { requireOwned(Owned.CATEGORY, it, userId) }
            val labelIds = requireAllOwned(Owned.LABEL, req.labelIds, userId, "labelIds")
            if (categoryId == null && labelIds.isEmpty()) throw badRequest("A rule needs a category or at least one label")
            update(
                "UPDATE rules SET field = ?, op = ?, value = ?, category_id = ?, enabled = ? WHERE id = ?",
                req.field, req.op, value, categoryId, req.enabled, id,
            )
            setLabels(id, labelIds)
        }
        val applied = if (req.applyToPast) applyToPast(userId, id, actor) else null
        return get(userId, id) to applied
    }

    suspend fun delete(userId: UUID, id: UUID) = db.tx {
        requireOwned(Owned.RULE, id, userId)
        update("DELETE FROM rules WHERE id = ?", id)
    }

    /** Sets rule order (first match wins). [ids] must list every rule once. */
    suspend fun reorder(userId: UUID, ids: List<String>) = db.tx {
        val parsed = requireAllOwned(Owned.RULE, ids, userId, "ids")
        val total = one("SELECT count(*) AS n FROM rules WHERE user_id = ?", userId) { it.getInt("n") } ?: 0
        if (parsed.size != total) throw badRequest("ids must list all $total rules once")
        update(
            "UPDATE rules r SET position = v.pos FROM unnest(?::uuid[], ?::int4[]) AS v(id, pos) WHERE r.id = v.id AND r.user_id = ?",
            uuids(parsed), ints(parsed.indices.toList()), userId,
        )
    }

    /**
     * "Apply to past transactions": re-runs the whole rule list (so first-match-wins still holds)
     * over every transaction not categorized by hand, and reports how many this rule matched.
     */
    suspend fun applyToPast(userId: UUID, ruleId: UUID, actor: UUID? = null): ApplyRuleResult {
        val touched = HashSet<SpendingKey>()
        val result = db.tx {
            requireOwned(Owned.RULE, ruleId, userId)
            categorizer.recategorizeAll(this, userId, onlyRuleId = ruleId, touched = touched)
        }
        spendingChanged(userId, touched, actor)
        return result
    }

    /** "Run all rules": re-runs the whole rule list over every transaction not categorized by hand. */
    suspend fun applyAll(userId: UUID, actor: UUID? = null): ApplyRuleResult {
        val touched = HashSet<SpendingKey>()
        val result = db.tx { categorizer.recategorizeAll(this, userId, touched = touched) }
        spendingChanged(userId, touched, actor)
        return result
    }

    /** After commit; never throws into the rule run. */
    private suspend fun spendingChanged(userId: UUID, touched: Set<SpendingKey>, actor: UUID?) {
        if (touched.isEmpty()) return
        runCatching { notifications.spendingChanged(userId, touched, actor) }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            org.slf4j.LoggerFactory.getLogger(RuleService::class.java).error("Spending notification hook failed", it)
        }
    }

    private suspend fun get(userId: UUID, id: UUID): RuleDto = db.tx { loadRules(userId).first { it.id == id }.toDto() }

    /** One rule per condition: same field, operator and value (ignoring case) is a 409 `duplicate_rule`. */
    private fun Tx.requireNotDuplicate(userId: UUID, field: String, op: String, value: String, exceptId: UUID?) {
        val taken = one(
            """SELECT 1 FROM rules WHERE user_id = ? AND field = ? AND op = ? AND lower(value) = lower(?)
               AND (?::uuid IS NULL OR id <> ?::uuid) LIMIT 1""",
            userId, field, op, value, exceptId, exceptId,
        ) { true } ?: false
        if (taken) throw conflict("You already have a rule for that. Edit it instead.", "duplicate_rule")
    }

    private fun Tx.setLabels(ruleId: UUID, labelIds: List<UUID>) {
        update("DELETE FROM rule_labels WHERE rule_id = ?", ruleId)
        if (labelIds.isNotEmpty()) {
            update("INSERT INTO rule_labels (rule_id, label_id) SELECT ?, unnest(?::uuid[])", ruleId, uuids(labelIds))
        }
    }

    private fun Rule.toDto() = RuleDto(
        id = id.toString(),
        field = field,
        op = op,
        value = value,
        categoryId = categoryId?.toString(),
        labelIds = labelIds.map(UUID::toString),
        position = position,
        enabled = enabled,
    )
}

/** All of a user's rules in order, with their labels. */
internal fun Tx.loadRules(userId: UUID): List<Rule> {
    val labels = query(
        "SELECT rl.rule_id, rl.label_id FROM rule_labels rl JOIN rules r ON r.id = rl.rule_id WHERE r.user_id = ?",
        userId,
    ) { it.uuid("rule_id") to it.uuid("label_id") }.groupBy({ it.first }, { it.second })
    return query(
        "SELECT id, field, op, value, category_id, position, enabled FROM rules WHERE user_id = ? ORDER BY position, created_at",
        userId,
    ) {
        val id = it.uuid("id")
        Rule(
            id = id,
            field = it.getString("field"),
            op = it.getString("op"),
            value = it.getString("value"),
            categoryId = it.uuidOrNull("category_id"),
            labelIds = labels[id].orEmpty(),
            position = it.getInt("position"),
            enabled = it.getBoolean("enabled"),
        )
    }
}
