package com.qualityspend.service

import com.qualityspend.db.Db
import com.qualityspend.db.uuid
import com.qualityspend.shared.api.DevResetRequest
import com.qualityspend.shared.api.DevResetResult
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * LOCAL DEVELOPMENT ONLY (routes are registered only when dev sign-in is on, which needs APP_ENV=local).
 * Deletes one person's transactions (their labels and splits cascade), optionally their rules and labels,
 * clears every bank's sync cursor and syncs again, so Plaid sends the whole history fresh.
 * Keeps bank connections, accounts, categories and budgets.
 */
class DevService(private val db: Db, private val sync: SyncService) {
    private val log = LoggerFactory.getLogger(DevService::class.java)

    suspend fun resetAndResync(userId: UUID, req: DevResetRequest): DevResetResult {
        val (removed, itemIds) = db.tx {
            val removed = update("DELETE FROM transactions WHERE user_id = ?", userId)
            if (req.removeRules) update("DELETE FROM rules WHERE user_id = ?", userId)
            if (req.removeLabels) update("DELETE FROM labels WHERE user_id = ?", userId)
            update("UPDATE plaid_items SET sync_cursor = NULL WHERE user_id = ?", userId)
            removed to query("SELECT id FROM plaid_items WHERE user_id = ?", userId) { it.uuid("id") }
        }
        var added = 0
        var failed = 0
        for (id in itemIds) {
            try {
                added += sync.sync(id).added
            } catch (e: Exception) {
                // A bank that needs re-auth can't sync; the others still do. Its cursor stays cleared.
                failed++
                log.warn("Dev reset: sync failed for item {}", id, e)
            }
        }
        return DevResetResult(removed = removed, added = added, failedConnections = failed)
    }
}
