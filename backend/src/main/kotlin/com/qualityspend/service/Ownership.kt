package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.toUuidOr400
import java.util.UUID

/** Tables whose rows belong to a single user. */
internal enum class Owned(val table: String, val label: String) {
    CATEGORY("categories", "Category"),
    LABEL("labels", "Label"),
    RULE("rules", "Rule"),
    TRANSACTION("transactions", "Transaction"),
    ITEM("plaid_items", "Connection"),
    ACCOUNT("accounts", "Account"),
    GOAL("savings_goals", "Goal"),
    BILL_TYPE("bill_types", "Bill"),
    RETIREMENT_PERSON("retirement_people", "Person"),
}

/** 404s unless [id] exists and belongs to [userId] (other people's rows look exactly like missing ones). */
internal fun Tx.requireOwned(kind: Owned, id: UUID, userId: UUID) {
    if (!exists("SELECT 1 FROM ${kind.table} WHERE id = ? AND user_id = ?", id, userId)) throw notFound(kind.label)
}

/** Parses a list of ids and checks every one belongs to [userId]. */
internal fun Tx.requireAllOwned(kind: Owned, ids: Collection<String>, userId: UUID, field: String): List<UUID> {
    val parsed = ids.map { it.toUuidOr400(field) }.distinct()
    if (parsed.isEmpty()) return parsed
    val found = query("SELECT id FROM ${kind.table} WHERE user_id = ? AND id = ANY(?)", userId, uuids(parsed)) { it.uuid("id") }
    if (found.size != parsed.size) throw badRequest("Unknown ${kind.label.lowercase()} in $field", field = field)
    return parsed
}
