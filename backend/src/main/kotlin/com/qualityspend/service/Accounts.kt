package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.plaidDollarsToCents
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.Plan529Dto
import com.qualityspend.shared.model.BalanceAlertLevels
import org.slf4j.LoggerFactory
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/**
 * Saved in this account's goals that hold money (paused ones included). Correlated on the outer query's
 * `accounts` row: [ACCOUNT_COLUMNS] must be selected `FROM $ACCOUNTS_FROM` with no alias (as every caller does),
 * else `accounts.id` would refer to the wrong row.
 */
private const val SET_ASIDE_SQL =
    "(SELECT coalesce(sum(se.amount_cents), 0) FROM savings_entries se JOIN savings_goals sg ON sg.id = se.goal_id " +
        "WHERE sg.account_id = accounts.id AND sg.status IN $HOLDS_MONEY_SQL AND se.removed_at IS NULL)"

/** Columns [accountDto] reads. Select them `FROM $ACCOUNTS_FROM` without an alias (see SET_ASIDE_SQL). */
internal const val ACCOUNT_COLUMNS =
    "id, name, mask, type, subtype, shown, in_overview, pending_reversed, balance_current, balance_available, credit_limit, " +
        "credit_limit_manual, balance_updated_at, $SET_ASIDE_SQL AS set_aside_cents, " +
        "growth_bp, monthly_contribution_cents, draw_start_month, draw_years, credit_alert_left_cents, low_balance_cents"

/**
 * What [ACCOUNT_COLUMNS] are selected from: accounts plus their 529 plan, if any. The plan table adds no `id`,
 * `user_id` or other column `accounts` has, so callers' unqualified WHERE/ORDER BY columns stay unambiguous.
 */
internal const val ACCOUNTS_FROM = "accounts LEFT JOIN account_529_plans ON account_529_plans.account_id = accounts.id"


internal fun ResultSet.accountDto() = AccountDto(
    id = uuid("id").toString(),
    name = getString("name"),
    mask = getString("mask"),
    type = getString("type"),
    subtype = getString("subtype"),
    shown = getBoolean("shown"),
    balanceCents = longOrNull("balance_current"),
    availableCents = longOrNull("balance_available"),
    creditLimitCents = longOrNull("credit_limit"),
    manualCreditLimitCents = longOrNull("credit_limit_manual"),
    inOverview = getBoolean("in_overview"),
    pendingReversed = getBoolean("pending_reversed"),
    balanceUpdatedAt = instantOrNull("balance_updated_at")?.toString(),
    setAsideCents = getLong("set_aside_cents"),
    plan529 = getString("draw_start_month")?.let {
        Plan529Dto(getInt("growth_bp"), getLong("monthly_contribution_cents"), it, getInt("draw_years"))
    },
    creditAlertLeftCents = longOrNull("credit_alert_left_cents"),
    lowBalanceCents = longOrNull("low_balance_cents"),
)

/**
 * Inserts accounts Plaid reports for this item and refreshes every known one's balances. Name, mask
 * and the person's "Show in QualitySpend" choice are left as they are. Only touches this user's rows.
 *
 * `balance_as_of` is Plaid's own time for the balance (`balances.last_updated_datetime`, only some institutions send
 * it; null otherwise). `missing_since` marks this item's accounts Plaid didn't list this time (kept from the first
 * sync that missed them) and clears on the ones it did (design/retirement-balances/plan.md §2.6).
 *
 * Balance alerts (design/balance-alerts/plan.md §8): `iso_currency_code` is refreshed with the balances (Plaid's
 * unofficial code when there's no ISO one, so it never counts as USD), and a new card with a limit starts at the default
 * near-limit amount (design/balance-alerts/custom-amounts.md §2.2). Episodes are decided by [BalanceAlertEpisodes], which the sync calls right after this.
 */
internal fun Tx.upsertAccounts(userId: UUID, itemId: UUID, accounts: List<PlaidAccount>, now: Instant = Instant.now()) {
    accounts.forEach { a ->
        val b = a.balances
        update(
            """INSERT INTO accounts (user_id, item_id, plaid_account_id, name, mask, type, subtype,
                                     balance_current, balance_available, credit_limit, balance_updated_at, balance_as_of,
                                     iso_currency_code, credit_alert_left_cents, credit_alert_off)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT (plaid_account_id) DO UPDATE SET
                   balance_current = EXCLUDED.balance_current,
                   balance_available = EXCLUDED.balance_available,
                   credit_limit = EXCLUDED.credit_limit,
                   balance_updated_at = EXCLUDED.balance_updated_at,
                   balance_as_of = EXCLUDED.balance_as_of,
                   iso_currency_code = COALESCE(EXCLUDED.iso_currency_code, accounts.iso_currency_code),
                   missing_since = NULL
               WHERE accounts.user_id = EXCLUDED.user_id""",
            userId, itemId, a.accountId, a.name, a.mask, a.type, a.subtype,
            b?.current?.let(::plaidDollarsToCents), b?.available?.let(::plaidDollarsToCents), b?.limit?.let(::plaidDollarsToCents), if (b != null) now else null,
            b?.lastUpdatedDatetime?.let(::plaidInstantOrNull),
            (b?.isoCurrencyCode ?: b?.unofficialCurrencyCode)?.trim()?.take(MAX_CURRENCY_CODE)?.ifEmpty { null },
            // A new card with a limit starts on at the default; one without waits (never set) for reconcile; credit
            // lines start off (custom-amounts.md §2.2).
            if (a.type == "credit") b?.limit?.let(::plaidDollarsToCents)?.takeIf { it > 0 }?.let(BalanceAlertLevels::defaultLeftCents) else null,
            a.type == "loan",
        )
    }
    update(
        "UPDATE accounts SET missing_since = ? WHERE item_id = ? AND user_id = ? AND missing_since IS NULL AND plaid_account_id <> ALL(?)",
        now, itemId, userId, texts(accounts.map { it.accountId }),
    )
}

private val accountsLog = LoggerFactory.getLogger("Accounts")

/**
 * Plaid's ISO-8601 date-time ("2026-12-16T14:02:00Z", or with an offset); null when it can't be read (debug-logged with
 * the text only, which is a date: no account id or amount).
 */
internal fun plaidInstantOrNull(s: String): Instant? {
    val parsed = runCatching { java.time.OffsetDateTime.parse(s).toInstant() }.getOrNull() ?: runCatching { Instant.parse(s) }.getOrNull()
    if (parsed == null) accountsLog.debug("Couldn't read Plaid's balance date-time {}; using none", s.take(MAX_LOGGED_DATE))
    return parsed
}

private const val MAX_LOGGED_DATE = 40
private const val MAX_CURRENCY_CODE = 16
