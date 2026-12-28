package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.conflict
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.longOrNull
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.BalanceAlertMath
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.plaid.LinkTokenCreate
import com.qualityspend.plaid.LinkUser
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidWebhook
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.LinkTokenResponse
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.shared.model.withFreeToSpend
import com.qualityspend.toUuidOr400
import com.qualityspend.db.Tx
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.group
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Plan529Math
import kotlinx.datetime.YearMonth
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Bank connections ("Items"). The access token Plaid returns is encrypted and stored against the
 * user's account — never sent to a device — so linking once makes the data visible on every device.
 */
class ConnectionService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val cipher: TokenCipher,
    private val scheduler: SyncScheduler,
    private val sync: SyncService,
    private val webhookUrl: String?,
    private val clock: java.time.Clock = java.time.Clock.systemUTC(),
    /** PLAID_WEB_REDIRECT_URIS: the only redirect URIs a web link token can carry. */
    private val webRedirectUris: List<String> = emptyList(),
    /** Bank logos: fetched right after linking (after the item commits), so the 201 usually carries the logo. */
    private val institutions: InstitutionService? = null,
    /** Push notifications: an account edit's balance alert episodes (always silent), after commit. */
    private val notifications: NotificationHooks = NotificationHooks.None,
) {
    private val log = LoggerFactory.getLogger(ConnectionService::class.java)

    suspend fun list(userId: UUID): List<ConnectionDto> = db.tx {
        val accounts = query(
            "SELECT item_id, $ACCOUNT_COLUMNS FROM $ACCOUNTS_FROM WHERE user_id = ? ORDER BY name",
            userId,
        ) { it.uuid("item_id") to it.accountDto() }
        val goals = goalsOf(userId, today = null)
        val byItem = accounts.map { (item, a) -> item to a.withFreeToSpend(goals) }.groupBy({ it.first }, { it.second })
        query(CONNECTIONS_SQL, userId) {
            val id = it.uuid("id")
            val logoUrl = it.getString("logo_version")?.let { v -> InstitutionService.logoUrl(it.getString("institution_id"), v) }
            ConnectionDto(
                id = id.toString(),
                institutionName = it.getString("institution_name"),
                status = ItemStatus.parse(it.getString("status")).connectionStatus.wire,
                lastSyncedAt = it.instantOrNull("last_synced_at")?.toString(),
                historyPending = !it.getBoolean("history_ready") && !investmentOnly(byItem[id].orEmpty()),
                accounts = byItem[id].orEmpty(),
                logoUrl = logoUrl,
                brandColor = if (logoUrl != null) it.getString("primary_color") else null,
                bankCheckedAt = it.instantOrNull("bank_checked_at")?.toString(),
            )
        }
    }

    /**
     * One account's settings; only the fields sent change. "Show in QualitySpend" (accounts that are off keep
     * syncing; their transactions are left out of every list and total, see VISIBLE_TRANSACTIONS),
     * "Count in Overview & budgets" (see OVERVIEW_TRANSACTIONS), "Pending charges come in reversed" (V23), a
     * typed-in credit limit, and the balance alert amounts (design/balance-alerts/custom-amounts.md §5.2).
     * 404s for someone else's account. Under the item's sync lock (taken before anything is read), so a sync of the
     * same bank waits for this edit and sees its level; a changed level or limit, or the account shown again, re-decides
     * its alert episodes silently (an edit never sends, §2.5).
     */
    suspend fun updateAccount(userId: UUID, accountId: UUID, u: AccountUpdate): AccountDto {
        val (dto, started) = db.tx {
            requireOwned(Owned.ACCOUNT, accountId, userId)
            one("SELECT item_id FROM accounts WHERE id = ?", accountId) { it.uuid("item_id") }?.let { lockItemSync(it) }
            updateAccountLocked(userId, accountId, u)
        }
        if (started.isNotEmpty()) {
            runCatching { notifications.balanceAlertsStarted(started) }.onFailure { log.error("Balance alert notification hook failed", it) }
        }
        return dto
    }

    private data class AlertBefore(
        val type: String,
        val subtype: String?,
        val plaidLimit: Long?,
        val manualLimit: Long?,
        val creditLeft: Long?,
        val creditOff: Boolean,
        val lowCents: Long?,
        val shown: Boolean,
    )

    /**
     * Before any change is made: custom-amounts.md §5.2's errors, every message from shared [BalanceAlertLevels.Errors].
     * A near-limit amount is checked against the effective limit this same PATCH leaves.
     */
    private fun checkAlerts(u: AccountUpdate, a: AlertBefore) {
        if (u.creditAlertLeftCents != null && u.clearCreditAlert) throw badRequest(BalanceAlertLevels.Errors.BOTH, field = "creditAlertLeftCents")
        if (u.lowBalanceCents != null && u.clearLowBalance) throw badRequest(BalanceAlertLevels.Errors.BOTH, field = "lowBalanceCents")
        u.creditAlertLeftCents?.let { c ->
            if (!BalanceAlertLevels.amountAllowed(c)) throw badRequest(BalanceAlertLevels.Errors.AMOUNT, code = "invalid", field = "creditAlertLeftCents")
            val manual = if (u.clearCreditLimit) null else u.creditLimitCents ?: a.manualLimit
            val limit = BalanceAlertMath.effectiveLimitCents(a.plaidLimit, manual)
            if (!BalanceAlertLevels.canHaveCreditAlert(a.type, limit)) {
                throw badRequest(BalanceAlertLevels.Errors.NOT_CREDIT, code = "not_credit", field = "creditAlertLeftCents")
            }
            if (limit == null || limit <= 0) throw badRequest(BalanceAlertLevels.Errors.NO_LIMIT, code = "no_limit", field = "creditAlertLeftCents")
            if (c >= limit) throw badRequest(BalanceAlertLevels.Errors.belowLimit(limit), code = "above_limit", field = "creditAlertLeftCents")
        }
        u.lowBalanceCents?.let { c ->
            if (!BalanceAlertLevels.amountAllowed(c)) throw badRequest(BalanceAlertLevels.Errors.AMOUNT, code = "invalid", field = "lowBalanceCents")
            if (!BalanceAlertLevels.canHaveLowBalanceAlert(a.type, a.subtype)) {
                throw badRequest(BalanceAlertLevels.Errors.NOT_DEPOSITORY, code = "not_depository", field = "lowBalanceCents")
            }
        }
    }

    private fun Tx.updateAccountLocked(userId: UUID, accountId: UUID, u: AccountUpdate): Pair<AccountDto, List<AlertEpisode>> {
        u.creditLimitCents?.let { if (it <= 0) throw badRequest("Credit limit must be more than \$0", field = "creditLimitCents") }
        if (u.plan529 != null || u.clearPlan529) checkPlan529(userId, accountId, u)
        val before = one(
            "SELECT type, subtype, credit_limit, credit_limit_manual, credit_alert_left_cents, credit_alert_off, low_balance_cents, shown FROM accounts WHERE id = ?",
            accountId,
        ) {
            AlertBefore(
                it.getString("type"), it.getString("subtype"), it.longOrNull("credit_limit"), it.longOrNull("credit_limit_manual"),
                it.longOrNull("credit_alert_left_cents"), it.getBoolean("credit_alert_off"), it.longOrNull("low_balance_cents"), it.getBoolean("shown"),
            )
        }!!
        checkAlerts(u, before)
        val wasShown = before.shown
        u.shown?.let { update("UPDATE accounts SET shown = ? WHERE id = ?", it, accountId) }
        if (u.shown == true && !wasShown) {
            // Savings goals in this account were paused while it was hidden: they save again from today, no catch-up.
            val goals = query("SELECT id FROM savings_goals WHERE account_id = ?", accountId) { it.uuid("id") }
            resumeSaving(goals, userToday(userId, clock))
        }
        u.inOverview?.let { update("UPDATE accounts SET in_overview = ? WHERE id = ?", it, accountId) }
        u.pendingReversed?.let { on ->
            // Only a real change flips the pending rows already stored (and their split lines), so a repeat is harmless.
            val changed = update("UPDATE accounts SET pending_reversed = ? WHERE id = ? AND pending_reversed <> ?", on, accountId, on) > 0
            if (changed) {
                update(
                    """UPDATE splits SET amount_cents = -amount_cents
                       WHERE transaction_id IN (SELECT id FROM transactions WHERE account_id = ? AND pending)""",
                    accountId,
                )
                val flipped = query(
                    "UPDATE transactions SET amount_cents = -amount_cents, updated_at = now() WHERE account_id = ? AND pending RETURNING id, amount_cents",
                    accountId,
                ) { it.uuid("id") to it.getLong("amount_cents") }
                // Paid from savings never gives more than the purchase now costs.
                val today = userToday(userId, clock)
                flipped.forEach { (id, cents) -> fitPaidToAmount(id, cents, today) }
            }
        }
        when {
            u.clearCreditLimit -> update("UPDATE accounts SET credit_limit_manual = NULL WHERE id = ?", accountId)
            u.creditLimitCents != null -> update("UPDATE accounts SET credit_limit_manual = ? WHERE id = ?", u.creditLimitCents, accountId)
        }
        // Intent (custom-amounts.md §2.4): an amount turns the alert on (and clears a sticky off); the clear turns it off.
        val creditLeft = if (u.clearCreditAlert) null else u.creditAlertLeftCents ?: before.creditLeft
        val creditOff = if (u.clearCreditAlert) true else if (u.creditAlertLeftCents != null) false else before.creditOff
        val lowCents = if (u.clearLowBalance) null else u.lowBalanceCents ?: before.lowCents
        if (creditLeft != before.creditLeft || creditOff != before.creditOff || lowCents != before.lowCents) {
            update(
                "UPDATE accounts SET credit_alert_left_cents = ?, credit_alert_off = ?, low_balance_cents = ? WHERE id = ?",
                creditLeft, creditOff, lowCents, accountId,
            )
        }
        when {
            u.clearPlan529 -> update("DELETE FROM account_529_plans WHERE account_id = ?", accountId)
            u.plan529 != null -> {
                val p = u.plan529!!
                update(
                    """INSERT INTO account_529_plans (account_id, growth_bp, monthly_contribution_cents, draw_start_month, draw_years)
                       VALUES (?, ?, ?, ?, ?)
                       ON CONFLICT (account_id) DO UPDATE SET
                           growth_bp = EXCLUDED.growth_bp,
                           monthly_contribution_cents = EXCLUDED.monthly_contribution_cents,
                           draw_start_month = EXCLUDED.draw_start_month,
                           draw_years = EXCLUDED.draw_years,
                           updated_at = now()""",
                    accountId, p.growthBp, p.monthlyContributionCents, p.drawStartMonth, p.drawYears,
                )
            }
        }
        // An edit re-decides the account's episodes, silently: a level or the manual limit changed, or it's shown again.
        val manualAfter = when {
            u.clearCreditLimit -> null
            u.creditLimitCents != null -> u.creditLimitCents
            else -> before.manualLimit
        }
        val edited = creditLeft != before.creditLeft || lowCents != before.lowCents || manualAfter != before.manualLimit ||
            (u.shown == true && !wasShown)
        val started = if (edited) BalanceAlertEpisodes.recompute(this, listOf(accountId), AlertMode.Edit, clock.instant()) else emptyList()
        val dto = one("SELECT $ACCOUNT_COLUMNS FROM $ACCOUNTS_FROM WHERE id = ?", accountId) { it.accountDto() }!!.withFreeToSpend(goalsOf(userId, today = null))
        return dto to started
    }

    /**
     * Before any change is made: a plan only with no clear, only on a 529 account, and within [Plan529Math]'s limits
     * (the shared raw check, with [Plan529Math.SERVER_SLACK_MONTHS] for a device across a month boundary from us).
     */
    private fun Tx.checkPlan529(userId: UUID, accountId: UUID, u: AccountUpdate) {
        if (u.plan529 != null && u.clearPlan529) throw badRequest(PLAN_529_BOTH, code = "invalid", field = "plan529")
        val (type, subtype) = one("SELECT type, subtype FROM accounts WHERE id = ?", accountId) { it.getString("type") to it.getString("subtype") }!!
        if (Account(accountId.toString(), "", null, type, subtype).group != AccountGroup.Plans529) {
            throw badRequest(NOT_529, code = "not_529")
        }
        val p = u.plan529 ?: return
        val today = userToday(userId, clock).let { YearMonth(it.year, it.monthValue) }
        Plan529Math.problem(p.growthBp, p.monthlyContributionCents, p.drawStartMonth, p.drawYears, today, Plan529Math.SERVER_SLACK_MONTHS)
            ?.let { throw badRequest(it.message, code = "invalid", field = it.field) }
    }

    /** A short-lived token the app uses to open Plaid Link — or, with an itemId, to fix a connection (update mode). */
    suspend fun createLinkToken(userId: UUID, req: LinkTokenRequest, origin: String? = null): LinkTokenResponse {
        val platform = req.platform?.trim()?.lowercase()
        if (platform != null && platform !in LINK_PLATFORMS) {
            throw badRequest("platform must be one of ${LINK_PLATFORMS.joinToString(", ")}", field = "platform")
        }
        val web = platform == "web"
        val redirectUri = if (web) webRedirectUri(origin) else null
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
                // Plaid takes a package name or a redirect URI, not both; only Android (or an older client) sends one.
                androidPackageName = req.androidPackageName.takeIf { platform == null || platform == "android" },
                redirectUri = redirectUri,
            ),
        )
        return LinkTokenResponse(created.linkToken, created.expiration)
    }

    /**
     * The web app's OAuth return page, from this environment's allow-list only: the entry on the caller's origin
     * (the browser's Origin header) when there is one, else the first. The client never supplies the URI itself.
     * With no allow-list configured, the token has no redirect URI: Link still works for banks without OAuth.
     */
    private fun webRedirectUri(origin: String?): String? {
        if (webRedirectUris.isEmpty()) {
            log.warn("Web link token without a redirect_uri: PLAID_WEB_REDIRECT_URIS isn't set, so OAuth banks can't finish linking")
            return null
        }
        fun originOf(u: String) = runCatching { java.net.URI(u) }.getOrNull()?.let { uri ->
            val port = if (uri.port == -1) "" else ":${uri.port}"
            "${uri.scheme}://${uri.host}$port".lowercase()
        }
        val wanted = origin?.trim()?.lowercase()?.trimEnd('/')
        return webRedirectUris.firstOrNull { wanted != null && originOf(it) == wanted } ?: webRedirectUris.first()
    }

    /** Finishes linking: swaps Link's public_token for an access token, stores it encrypted, and starts the first sync. */
    suspend fun exchange(userId: UUID, req: ExchangeRequest): ConnectionDto {
        // Checked before exchanging when Link said what was picked: on Plaid's Trial plan every exchanged login
        // counts toward the limit, even one that's removed straight away.
        val picked = req.accounts.mapNotNull { a -> a.mask?.let { AccountKey(it, a.type, a.subtype) } }.toSet()
        db.tx { duplicateOf(userId, req.institutionId?.take(MAX_INPUT_ID), picked) }?.let { throw alreadyLinked(it) }
        val exchanged = plaid.exchangePublicToken(req.publicToken)
        val accounts = plaid.getAccounts(exchanged.accessToken)
        val institutionId = accounts.item.institutionId ?: req.institutionId?.take(MAX_INPUT_ID)
        val itemId = db.tx {
            if (exists("SELECT 1 FROM plaid_items WHERE plaid_item_id = ?", exchanged.itemId)) {
                throw conflict("This bank login is already linked", "already_linked")
            }
            // The same login linked a second time (a new Link session instead of Fix): Plaid makes a new item with
            // new ids, so it's caught by an account it shares with a bank already linked here (same last four and type).
            val keys = accounts.accounts.mapNotNull { a -> a.mask?.let { AccountKey(it, a.type, a.subtype) } }.toSet()
            duplicateOf(userId, institutionId, keys)?.let { return@tx null to it }
            val id = one(
                """INSERT INTO plaid_items (user_id, plaid_item_id, access_token_enc, institution_id, institution_name)
                   VALUES (?, ?, ?, ?, ?) RETURNING id""",
                userId, exchanged.itemId, cipher.encrypt(exchanged.accessToken),
                // Plaid's own values win over what the client says (the name is shown back to the user).
                accounts.item.institutionId ?: req.institutionId?.take(MAX_INPUT_ID),
                accounts.item.institutionName ?: req.institutionName?.trim()?.take(MAX_INSTITUTION_NAME)?.ifEmpty { null },
            ) { it.uuid("id") }!!
            upsertAccounts(userId, id, accounts.accounts)
            id to null
        }.let { (id, duplicate) ->
            if (duplicate != null) {
                // Plaid bills per item: drop the new one, keep the bank that's already here (its history, goals and settings).
                try {
                    plaid.removeItem(exchanged.accessToken)
                } catch (e: PlaidException) {
                    log.warn("Couldn't remove a duplicate Plaid item: {}", e.errorCode)
                }
                throw alreadyLinked(duplicate)
            }
            id!!
        }
        // The first sync often comes back empty while Plaid loads history; the
        // SYNC_UPDATES_AVAILABLE webhook (or "Sync now") brings it in.
        scheduler.schedule(itemId)
        // After the item committed and outside any lock; bounded by its own timeout and never throws.
        institutions?.ensure(institutionId)
        return list(userId).first { it.id == itemId.toString() }
    }

    /** An account's last four, type and subtype: how the same login is recognised across Plaid items. */
    private data class AccountKey(val mask: String, val type: String?, val subtype: String?)

    private fun alreadyLinked(bank: String) =
        conflict("$bank is already linked. If it needs you to sign in again, tap Fix on it in Accounts.", "already_linked")

    /** The name of a bank already linked by [userId] at [institutionId] that has one of [keys]; null if none. */
    private fun com.qualityspend.db.Tx.duplicateOf(userId: UUID, institutionId: String?, keys: Set<AccountKey>): String? {
        if (institutionId == null || keys.isEmpty()) return null
        val existing = query(
            """SELECT i.institution_name, a.mask, a.type, a.subtype FROM plaid_items i JOIN accounts a ON a.item_id = i.id
               WHERE i.user_id = ? AND i.institution_id = ? AND a.mask IS NOT NULL""",
            userId, institutionId,
        ) { (it.getString("institution_name") ?: "This bank") to AccountKey(it.getString("mask"), it.getString("type"), it.getString("subtype")) }
        return existing.firstOrNull { it.second in keys }?.first
    }

    /** Called after Link update mode succeeds. The access token stays the same; only the status changes. */
    suspend fun reauthComplete(userId: UUID, itemId: UUID): ConnectionDto {
        db.tx {
            requireOwned(Owned.ITEM, itemId, userId)
            sync.markStatus(this, itemId, ItemStatus.Connected)
        }
        scheduler.schedule(itemId)
        return list(userId).first { it.id == itemId.toString() }
    }

    /**
     * "Sync now": asks Plaid to check the bank right away ([requestRefresh]), then runs the same job the webhook
     * triggers. The sync only gets what Plaid already has; what the refresh finds comes minutes later by webhook.
     */
    suspend fun syncNow(userId: UUID, itemId: UUID): SyncResultDto {
        db.tx { requireOwned(Owned.ITEM, itemId, userId) }
        val refreshing = requestRefresh(itemId)
        return sync.sync(itemId).copy(refreshing = refreshing)
    }

    /**
     * `/transactions/refresh`, at most once per item every [REFRESH_EVERY] (one still in flight counts as refreshing).
     * Where Plaid refuses the product (INVALID_PRODUCT: not on this plan) it isn't asked again until the server
     * restarts. Never throws: Sync now works without it.
     */
    private suspend fun requestRefresh(itemId: UUID): Boolean {
        if (refreshUnavailable.get()) return false
        val now = clock.instant()
        lastRefresh[itemId]?.let { if (now < it.plus(REFRESH_EVERY)) return true }
        val token = db.tx {
            one("SELECT access_token_enc FROM plaid_items WHERE id = ? AND status = 'connected'", itemId) { cipher.decrypt(it.getBytes(1)) }
        } ?: return false
        return try {
            plaid.refreshTransactions(token)
            lastRefresh[itemId] = now
            true
        } catch (e: PlaidException) {
            if (e.errorType == "INVALID_PRODUCT" || e.errorCode == "PRODUCTS_NOT_SUPPORTED") {
                if (refreshUnavailable.compareAndSet(false, true)) log.info("Plaid transactions refresh isn't available: {}", e.message)
            } else {
                log.warn("Item {}: transactions refresh failed: {}", itemId, e.message)
            }
            false
        } catch (e: Exception) {
            log.warn("Item {}: transactions refresh failed: {}", itemId, e.message)
            false
        }
    }

    private val lastRefresh = java.util.concurrent.ConcurrentHashMap<UUID, java.time.Instant>()
    private val refreshUnavailable = java.util.concurrent.atomic.AtomicBoolean(false)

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
        db.tx {
            // Retirement people linked to this bank's accounts go back to typed, at the total they showed (their
            // links go too). Before the delete: the balances go with it.
            val accounts = query("SELECT id FROM accounts WHERE item_id = ?", itemId) { it.uuid("id") }
            val bank = one("SELECT institution_name FROM plaid_items WHERE id = ?", itemId) { it.getString("institution_name") }
            RetirementLinks.releaseForAccounts(this, userId, accounts, bank, clock.instant())
            // Purchases paid from savings go with the bank: their goals get the money back.
            val gone = query("SELECT t.id FROM transactions t JOIN accounts a ON a.id = t.account_id WHERE a.item_id = ?", itemId) { it.uuid("id") }
            releasePaid(gone, userToday(userId, sync.clock))
            update("DELETE FROM plaid_items WHERE id = ?", itemId)
        }
    }

    /**
     * Points every bank's webhooks at this environment's PLAID_WEBHOOK_URL. Plaid fixes the URL when a bank is linked,
     * so banks linked elsewhere (locally, before the move to Google Cloud) need this once. Returns how many were updated;
     * one bank failing doesn't stop the rest.
     */
    suspend fun pointWebhooksHere(): Int {
        val url = webhookUrl ?: return 0
        val tokens = db.tx { query("SELECT id, access_token_enc FROM plaid_items") { it.uuid("id") to cipher.decrypt(it.getBytes("access_token_enc")) } }
        return tokens.count { (itemId, token) ->
            runCatching { plaid.updateItemWebhook(token, url) }
                .onFailure { log.warn("Couldn't update the webhook of item {}: {}", itemId, it.message) }
                .isSuccess
        }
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
                if (code == "ITEM_LOGIN_REQUIRED") sync.markStatus(itemId, ItemStatus.LoginRequired)
            }
            "ITEM" to "LOGIN_REPAIRED" -> {
                sync.markStatus(itemId, ItemStatus.Connected)
                scheduler.schedule(itemId)
            }
            "ITEM" to "PENDING_DISCONNECT", "ITEM" to "PENDING_EXPIRATION" -> sync.markStatus(itemId, ItemStatus.PendingDisconnect)
            "ITEM" to "USER_PERMISSION_REVOKED", "ITEM" to "USER_ACCOUNT_REVOKED" -> sync.markStatus(itemId, ItemStatus.LoginRequired)
            else -> log.debug("Ignoring webhook {}/{}", w.webhookType, w.webhookCode)
        }
    }
}

/**
 * The connections list. Joins only the logo's version and color (never `logo_png`); items with no institution id,
 * no institutions row yet or no logo get null for both. Only Plaid-shaped ids (`ins_` + digits) get a logo URL.
 */
/** Plaid's Transactions product has no history for investment accounts (529s, brokerage): nothing to wait for. */
internal fun investmentOnly(accounts: List<AccountDto>): Boolean =
    accounts.isNotEmpty() && accounts.all { it.type == "investment" }

internal const val CONNECTIONS_SQL =
    """SELECT i.id, i.institution_name, i.status, i.last_synced_at, i.bank_checked_at, i.history_ready, i.institution_id,
              ins.logo_version, ins.primary_color
       FROM plaid_items i LEFT JOIN institutions ins ON ins.institution_id = i.institution_id
       WHERE i.user_id = ? ORDER BY i.created_at"""

private val REFRESH_EVERY: java.time.Duration = java.time.Duration.ofHours(1) // Refresh is billed per call: at most hourly per bank
private const val MAX_INSTITUTION_NAME = 100
private const val MAX_INPUT_ID = 64
private val LINK_PLATFORMS = listOf("android", "ios", "web")
/** PATCH /v1/accounts/{id}'s 529 plan answers that aren't [Plan529Math.problem]'s (projection.md §7.3). */
private const val NOT_529 = "Only 529 plans have a projection."
private const val PLAN_529_BOTH = "Send a plan or clearPlan529, not both."
