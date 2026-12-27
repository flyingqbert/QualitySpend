package com.qualityspend.service

import com.qualityspend.db.Tx
import java.util.UUID

/**
 * Takes the Plaid item's transaction-scoped advisory lock (released at commit or rollback), waiting while another
 * transaction holds it: the item's sync lock. Every sync's apply holds it, and so does every writer of balance alert
 * episodes ([BalanceAlertEpisodes]), so a sync and an account PATCH on the same item are serialized and each sees the
 * other's committed balances and levels. Keyed on a 64-bit hash of the item id, namespaced so other locks can't
 * collide. Taking it again in the same transaction is harmless (Postgres counts it).
 */
internal fun Tx.lockItemSync(itemId: UUID) {
    one("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "plaid_item_sync:$itemId") { }
}
