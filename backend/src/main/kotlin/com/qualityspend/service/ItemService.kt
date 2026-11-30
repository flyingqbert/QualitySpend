package com.qualityspend.service

import com.qualityspend.conflict
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.plaid.LinkTokenCreate
import com.qualityspend.plaid.LinkUser
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidWebhook
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.ItemDto
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.LinkTokenResponse
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.toUuidOr400
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Bank connections ("Items"). The access token Plaid returns is encrypted and stored against the
 * user's account — never sent to a device — so linking once makes the data visible on every device.
 */
class ItemService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val cipher: TokenCipher,
    private val scheduler: SyncScheduler,
    private val sync: SyncService,
    private val webhookUrl: String?,
) {
    private val log = LoggerFactory.getLogger(ItemService::class.java)

    suspend fun list(userId: UUID): List<ItemDto> = db.tx {
        val accounts = query(
            "SELECT id, item_id, name, mask, type, subtype, hidden FROM accounts WHERE user_id = ? ORDER BY name",
            userId,
        ) {
            it.uuid("item_id") to AccountDto(
                it.uuid("id").toString(), it.getString("name"), it.getString("mask"), it.getString("type"),
                it.getString("subtype"), it.getBoolean("hidden"),
            )
        }
            .groupBy({ it.first }, { it.second })
        query(
            """SELECT id, institution_name, status, last_synced_at, history_ready FROM plaid_items
               WHERE user_id = ? ORDER BY created_at""",
            userId,
        ) {
            val id = it.uuid("id")
            ItemDto(
                id = id.toString(),
                institutionName = it.getString("institution_name"),
                status = if (it.getString("status") == "connected") "connected" else "needs_reauth",
                lastSyncedAt = it.instantOrNull("last_synced_at")?.toString(),
                historyPending = !it.getBoolean("history_ready"),
                accounts = accounts[id].orEmpty(),
            )
        }
    }

    /**
     * "Show in QualitySpend" for one account. Hidden accounts keep syncing; their transactions are
     * left out of every list and total (see VISIBLE_TRANSACTIONS). 404s for someone else's account.
     */
    suspend fun setAccountHidden(userId: UUID, accountId: UUID, hidden: Boolean): AccountDto = db.tx {
        requireOwned(Owned.ACCOUNT, accountId, userId)
        update("UPDATE accounts SET hidden = ? WHERE id = ?", hidden, accountId)
        one("SELECT id, name, mask, type, subtype, hidden FROM accounts WHERE id = ?", accountId) {
            AccountDto(
                it.uuid("id").toString(), it.getString("name"), it.getString("mask"), it.getString("type"),
                it.getString("subtype"), it.getBoolean("hidden"),
            )
        }!!
    }

    /** A short-lived token the app uses to open Plaid Link — or, with an itemId, to fix a connection (update mode). */
    suspend fun createLinkToken(userId: UUID, req: LinkTokenRequest): LinkTokenResponse {
        val accessToken = req.itemId?.let { raw ->
            val itemId = raw.toUuidOr400("itemId")
            db.tx {
                requireOwned(Owned.ITEM, itemId, userId)
                one("SELECT access_token_enc FROM plaid_items WHERE id = ?", itemId) { cipher.decrypt(it.getBytes(1)) }
            }
        }
        val created = plaid.createLinkToken(
            LinkTokenCreate(
                user = LinkUser(userId.toString()),
                products = if (accessToken == null) listOf("transactions") else null,
                transactions = if (accessToken == null) com.qualityspend.plaid.LinkTransactionsOptions() else null,
                webhook = webhookUrl,
                accessToken = accessToken,
                androidPackageName = req.androidPackageName,
            ),
        )
        return LinkTokenResponse(created.linkToken, created.expiration)
    }

    /** Finishes linking: swaps Link's public_token for an access token, stores it encrypted, and starts the first sync. */
    suspend fun exchange(userId: UUID, req: ExchangeRequest): ItemDto {
        val exchanged = plaid.exchangePublicToken(req.publicToken)
        val accounts = plaid.getAccounts(exchanged.accessToken)
        val itemId = db.tx {
            if (exists("SELECT 1 FROM plaid_items WHERE plaid_item_id = ?", exchanged.itemId)) {
                throw conflict("This bank login is already linked", "already_linked")
            }
            val id = one(
                """INSERT INTO plaid_items (user_id, plaid_item_id, access_token_enc, institution_id, institution_name)
                   VALUES (?, ?, ?, ?, ?) RETURNING id""",
                userId, exchanged.itemId, cipher.encrypt(exchanged.accessToken),
                req.institutionId ?: accounts.item.institutionId, req.institutionName,
            ) { it.uuid("id") }!!
            accounts.accounts.forEach { a ->
                update(
                    """INSERT INTO accounts (user_id, item_id, plaid_account_id, name, mask, type, subtype)
                       VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (plaid_account_id) DO NOTHING""",
                    userId, id, a.accountId, a.name, a.mask, a.type, a.subtype,
                )
            }
            id
        }
        // The first sync often comes back empty while Plaid loads history; the
        // SYNC_UPDATES_AVAILABLE webhook (or "Sync now") brings it in.
        scheduler.schedule(itemId)
        return list(userId).first { it.id == itemId.toString() }
    }

    /** Called after Link update mode succeeds. The access token stays the same; only the status changes. */
    suspend fun reauthComplete(userId: UUID, itemId: UUID): ItemDto {
        db.tx {
            requireOwned(Owned.ITEM, itemId, userId)
            update("UPDATE plaid_items SET status = 'connected' WHERE id = ?", itemId)
        }
        scheduler.schedule(itemId)
        return list(userId).first { it.id == itemId.toString() }
    }

    /** "Sync now": the same job the webhook triggers, run right away. */
    suspend fun syncNow(userId: UUID, itemId: UUID): SyncResultDto {
        db.tx { requireOwned(Owned.ITEM, itemId, userId) }
        return sync.sync(itemId)
    }

    /** Unlinks a bank: tells Plaid to forget the login, then deletes its accounts and transactions here. */
    suspend fun remove(userId: UUID, itemId: UUID) {
        val token = db.tx {
            requireOwned(Owned.ITEM, itemId, userId)
            one("SELECT access_token_enc FROM plaid_items WHERE id = ?", itemId) { cipher.decrypt(it.getBytes(1)) }!!
        }
        try {
            plaid.removeItem(token)
        } catch (e: PlaidException) {
            if (e.errorCode != "ITEM_NOT_FOUND") throw e
        }
        db.tx { update("DELETE FROM plaid_items WHERE id = ?", itemId) }
    }

    /** Reacts to a (verified) Plaid webhook. Unknown items and webhook types are ignored. */
    suspend fun handleWebhook(w: PlaidWebhook) {
        val plaidItemId = w.itemId ?: return
        val itemId = db.tx { one("SELECT id FROM plaid_items WHERE plaid_item_id = ?", plaidItemId) { it.uuid("id") } }
            ?: return log.info("Webhook for unknown item {}", plaidItemId)

        when (w.webhookType to w.webhookCode) {
            "TRANSACTIONS" to "SYNC_UPDATES_AVAILABLE" -> {
                if (w.historicalUpdateComplete == true) {
                    db.tx { update("UPDATE plaid_items SET history_ready = true WHERE id = ?", itemId) }
                }
                scheduler.schedule(itemId)
            }
            "ITEM" to "ERROR" -> {
                val code = (w.error?.get("error_code") as? JsonPrimitive)?.content
                if (code == "ITEM_LOGIN_REQUIRED") sync.markStatus(itemId, "login_required")
            }
            "ITEM" to "LOGIN_REPAIRED" -> {
                sync.markStatus(itemId, "connected")
                scheduler.schedule(itemId)
            }
            "ITEM" to "PENDING_DISCONNECT", "ITEM" to "PENDING_EXPIRATION" -> sync.markStatus(itemId, "pending_disconnect")
            "ITEM" to "USER_PERMISSION_REVOKED", "ITEM" to "USER_ACCOUNT_REVOKED" -> sync.markStatus(itemId, "login_required")
            else -> log.debug("Ignoring webhook {}/{}", w.webhookType, w.webhookCode)
        }
    }
}
