package com.qualityspend.service

import com.qualityspend.shared.model.CategorySource
import com.qualityspend.ApiException
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidTransaction
import com.qualityspend.plaid.plaidDollarsToCents
import com.qualityspend.shared.api.SyncResultDto
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Pulls new, changed and removed transactions from Plaid's /transactions/sync and stores them.
 * Runs when a webhook says there's something new, when someone taps "Sync now", and right after linking.
 */
class SyncService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val cipher: TokenCipher,
    private val categorizer: Categorizer,
    /** Sets aside savings contributions after each sync (its own transactions, after this one commits). */
    private val savings: SavingsJob,
    private val recurring: RecurringTagger = RecurringTagger(),
) {
    private val log = LoggerFactory.getLogger(SyncService::class.java)
    /** The clock savings dates use (injected in tests). */
    internal val clock get() = savings.clock
    private val locks = ConcurrentHashMap<UUID, Mutex>()

    suspend fun sync(itemId: UUID): SyncResultDto = locks.computeIfAbsent(itemId) { Mutex() }.withLock {
        data class Item(val userId: UUID, val token: String, val cursor: String?)
        val item = db.tx {
            one("SELECT user_id, access_token_enc, sync_cursor FROM plaid_items WHERE id = ?", itemId) {
                Item(it.uuid("user_id"), cipher.decrypt(it.getBytes("access_token_enc")), it.getString("sync_cursor"))
            }
        } ?: throw notFound("Connection")

        // Collect every page first; if Plaid's data changes mid-way, start over from the saved cursor.
        val added = mutableListOf<PlaidTransaction>()
        val modified = mutableListOf<PlaidTransaction>()
        val removed = mutableListOf<String>()
        var cursor = item.cursor
        var restarts = 0
        while (true) {
            val page = try {
                plaid.syncTransactions(item.token, cursor)
            } catch (e: PlaidException) {
                when (e.errorCode) {
                    "TRANSACTIONS_SYNC_MUTATION_DURING_PAGINATION" -> {
                        if (++restarts > 3) throw e
                        added.clear(); modified.clear(); removed.clear(); cursor = item.cursor
                        continue
                    }
                    "ITEM_LOGIN_REQUIRED" -> {
                        markStatus(itemId, ItemStatus.LoginRequired)
                        throw ApiException(HttpStatusCode.Conflict, "needs_reauth", "The bank needs you to sign in again")
                    }
                    else -> throw e
                }
            }
            added += page.added
            modified += page.modified
            removed += page.removed.map { it.transactionId }
            cursor = page.nextCursor
            if (!page.hasMore) break
        }

        // Every sync refreshes balances (Plaid's cached ones; free with Transactions) and picks up
        // accounts that show up after linking (e.g. a second card on the same login).
        val accounts = plaid.getAccounts(item.token).accounts
        db.tx { upsertAccounts(item.userId, itemId, accounts) }

        db.tx {
            val accounts = accountIds(item.userId)
            val ctx = ApplyContext(item.userId, loadRules(item.userId), categorizer.starterIds(this, item.userId), accounts)
            // Order matters: a posted charge (in "added") inherits from its pending version before
            // the pending version is deleted (in "removed").
            added.forEach { applyAdded(ctx, it) }
            modified.forEach { applyModified(ctx, it) }
            // A removed purchase that was paid from savings gives the goal its money back first.
            if (removed.isNotEmpty()) {
                val gone = removed.mapNotNull { one("SELECT id FROM transactions WHERE plaid_txn_id = ? AND user_id = ?", it, item.userId) { r -> r.uuid("id") } }
                val today = userToday(item.userId, savings.clock)
                releasePaid(gone, today)
                // A removed deposit a goal counted as a paycheck stops counting (a re-sent one counts once).
                releasePaychecks(gone, today)
            }
            removed.forEach { update("DELETE FROM transactions WHERE plaid_txn_id = ? AND user_id = ?", it, item.userId) }
            update(
                """UPDATE plaid_items SET sync_cursor = ?, last_synced_at = now(),
                       status = CASE WHEN status = '${ItemStatus.PendingDisconnect.db}' THEN status ELSE '${ItemStatus.Connected.db}' END,
                       history_ready = history_ready OR ?
                   WHERE id = ?""",
                cursor, added.isNotEmpty(), itemId,
            )
            // New charges can complete a series (the third monthly Netflix), and hand labels teach it new
            // merchants: label what's recurring now. One query over the person's history; cheap.
            recurring.tag(this, item.userId)
        }
        // After the sync has committed: a savings problem must never undo a sync (runForUser never throws).
        savings.runForUser(item.userId)
        log.info("Synced item {}: +{} ~{} -{}", itemId, added.size, modified.size, removed.size)
        SyncResultDto(added.size, modified.size, removed.size)
    }

    suspend fun markStatus(itemId: UUID, status: ItemStatus) = db.tx {
        update("UPDATE plaid_items SET status = ? WHERE id = ?", status.db, itemId)
    }

    private data class AccountInfo(val id: UUID, val name: String, val mask: String?)

    private class ApplyContext(
        val userId: UUID,
        val rules: List<Rule>,
        val starters: Map<String, UUID>,
        val accounts: Map<String, AccountInfo>,
    )

    private fun Tx.accountIds(userId: UUID): Map<String, AccountInfo> =
        query("SELECT id, plaid_account_id, name, mask FROM accounts WHERE user_id = ?", userId) {
            it.getString("plaid_account_id") to AccountInfo(it.uuid("id"), it.getString("name"), it.getString("mask"))
        }.toMap()

    private fun Tx.applyAdded(ctx: ApplyContext, t: PlaidTransaction) {
        val account = ctx.accounts[t.accountId] ?: return
        if (exists("SELECT 1 FROM transactions WHERE plaid_txn_id = ?", t.transactionId)) {
            applyModified(ctx, t) // already stored (a retried sync); treat as an update
            return
        }
        val amount = plaidDollarsToCents(t.amount)
        val merchant = merchantOf(t)
        val pfc = t.personalFinanceCategory
        val excluded = StarterCategories.map(pfc?.primary, pfc?.detailed) == StarterCategories.Mapping.Excluded

        // A pending charge that just posted: carry over everything the person already did to it.
        data class Prior(val id: UUID, val categoryId: UUID?, val source: CategorySource, val ruleId: UUID?, val needsReview: Boolean, val note: String?, val amount: Long, val excluded: Boolean, val recurringTagged: Boolean)
        val prior = t.pendingTransactionId?.let { pendingId ->
            one(
                """SELECT id, category_id, category_source, rule_id, needs_review, note, amount_cents, excluded, recurring_tagged
                   FROM transactions WHERE plaid_txn_id = ? AND user_id = ?""",
                pendingId, ctx.userId,
            ) {
                Prior(
                    it.uuid("id"), it.uuidOrNull("category_id"), CategorySource.parse(it.getString("category_source")), it.uuidOrNull("rule_id"),
                    it.getBoolean("needs_review"), it.getString("note"), it.getLong("amount_cents"), it.getBoolean("excluded"),
                    it.getBoolean("recurring_tagged"),
                )
            }
        }

        val decision = if (prior != null && prior.source == CategorySource.Manual) null else ctx.decide(t, account)
        val categoryId = decision?.categoryId ?: prior?.categoryId
        val source = decision?.source ?: prior!!.source
        val ruleId = decision?.ruleId ?: prior?.ruleId
        val amountChanged = prior != null && prior.amount != amount
        // A rule that sets the category is trusted: no review needed (a changed amount still asks).
        val ruleFiled = decision?.source == CategorySource.Rule
        val needsReview = when {
            prior != null -> (prior.needsReview && !ruleFiled) || amountChanged
            else -> !excluded && !ruleFiled
        }

        val newId = one(
            """INSERT INTO transactions (user_id, account_id, plaid_txn_id, pending_txn_id, date, merchant, amount_cents,
                   pending, plaid_category_primary, plaid_category_detailed, category_id, category_source, rule_id,
                   excluded, needs_review, reviewed_at, note, recurring_tagged)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN NULL ELSE now() END, ?, ?)
               RETURNING id""",
            ctx.userId, account.id, t.transactionId, t.pendingTransactionId, LocalDate.parse(t.date), merchant, amount,
            t.pending, pfc?.primary, pfc?.detailed, categoryId, source.wire, ruleId,
            prior?.excluded ?: excluded, needsReview, needsReview, prior?.note, prior?.recurringTagged ?: false,
        ) { it.uuid("id") }!!

        if (prior != null) {
            update("UPDATE transaction_labels SET transaction_id = ? WHERE transaction_id = ?", newId, prior.id)
            // Split lines only still add up if the amount didn't change between pending and posted.
            if (!amountChanged) update("UPDATE splits SET transaction_id = ? WHERE transaction_id = ?", newId, prior.id)
            // "Paid from savings" carries over too; a charge that posted for less takes only that from the goal.
            update("UPDATE savings_entries SET transaction_id = ? WHERE transaction_id = ?", newId, prior.id)
            if (amount < prior.amount) fitPaidToAmount(newId, amount, userToday(ctx.userId, savings.clock))
            update("DELETE FROM transactions WHERE id = ?", prior.id)
        }
        decision?.labelIds?.forEach { addTransactionLabel(newId, it) }
    }

    private fun Tx.applyModified(ctx: ApplyContext, t: PlaidTransaction) {
        val account = ctx.accounts[t.accountId] ?: return
        data class Existing(val id: UUID, val source: CategorySource)
        val existing = one(
            "SELECT id, category_source FROM transactions WHERE plaid_txn_id = ? AND user_id = ?",
            t.transactionId, ctx.userId,
        ) { Existing(it.uuid("id"), CategorySource.parse(it.getString("category_source"))) }
        if (existing == null) {
            applyAdded(ctx, t)
            return
        }
        val pfc = t.personalFinanceCategory
        val amount = plaidDollarsToCents(t.amount)
        update(
            """UPDATE transactions SET account_id = ?, date = ?, merchant = ?, amount_cents = ?, pending = ?,
                   plaid_category_primary = ?, plaid_category_detailed = ?, updated_at = now() WHERE id = ?""",
            account.id, LocalDate.parse(t.date), merchantOf(t), amount, t.pending, pfc?.primary, pfc?.detailed, existing.id,
        )
        // Paid from savings: the goal never gives more than the purchase now costs.
        fitPaidToAmount(existing.id, amount, userToday(ctx.userId, savings.clock))
        if (existing.source != CategorySource.Manual) {
            val d = ctx.decide(t, account)
            update(
                "UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ? WHERE id = ?",
                d.categoryId, d.source.wire, d.ruleId, existing.id,
            )
            if (d.source == CategorySource.Rule) {
                update("UPDATE transactions SET needs_review = false, reviewed_at = coalesce(reviewed_at, now()) WHERE id = ? AND needs_review", existing.id)
            }
            d.labelIds.forEach { addTransactionLabel(existing.id, it) }
        }
        // If the amount changed and the split no longer adds up, drop it and ask for a fresh look.
        val splitTotal = one("SELECT sum(amount_cents) AS s FROM splits WHERE transaction_id = ?", existing.id) {
            it.getLong("s").takeUnless { _ -> it.wasNull() }
        }
        if (splitTotal != null && splitTotal != amount) {
            update("DELETE FROM splits WHERE transaction_id = ?", existing.id)
            update("UPDATE transactions SET needs_review = true, reviewed_at = NULL WHERE id = ?", existing.id)
        }
    }

    private fun ApplyContext.decide(t: PlaidTransaction, account: AccountInfo): Categorizer.Decision {
        val pfc = t.personalFinanceCategory
        return categorizer.decide(
            rules,
            RuleFacts(merchantOf(t), plaidDollarsToCents(t.amount), account.name, account.mask, pfc?.primary, pfc?.detailed),
            starters,
        )
    }

    companion object {
        fun merchantOf(t: PlaidTransaction): String = t.merchantName?.takeIf { it.isNotBlank() } ?: t.name
    }
}

/** Runs syncs in the background. Locally that's a coroutine; in Google Cloud it becomes Cloud Tasks. */
interface SyncScheduler {
    fun schedule(itemId: UUID)
}

class InProcessSyncScheduler(private val sync: SyncService) : SyncScheduler {
    private val log = LoggerFactory.getLogger(InProcessSyncScheduler::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun schedule(itemId: UUID) {
        scope.launch {
            runCatching { sync.sync(itemId) }.onFailure { log.warn("Background sync of item {} failed: {}", itemId, it.message) }
        }
    }
}
