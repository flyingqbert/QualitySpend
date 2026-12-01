package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.shared.api.AccountDto
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/** Columns [accountDto] reads. */
internal const val ACCOUNT_COLUMNS =
    "id, name, mask, type, subtype, hidden, in_overview, balance_current, balance_available, credit_limit, " +
        "credit_limit_manual, balance_updated_at"

internal fun ResultSet.accountDto() = AccountDto(
    id = uuid("id").toString(),
    name = getString("name"),
    mask = getString("mask"),
    type = getString("type"),
    subtype = getString("subtype"),
    hidden = getBoolean("hidden"),
    balanceCents = longOrNull("balance_current"),
    availableCents = longOrNull("balance_available"),
    creditLimitCents = longOrNull("credit_limit"),
    manualCreditLimitCents = longOrNull("credit_limit_manual"),
    inOverview = getBoolean("in_overview"),
    balanceUpdatedAt = instantOrNull("balance_updated_at")?.toString(),
)

/**
 * Inserts accounts Plaid reports for this item and refreshes every known one's balances. Name, mask
 * and the person's "Show in QualitySpend" choice are left as they are. Only touches this user's rows.
 */
internal fun Tx.upsertAccounts(userId: UUID, itemId: UUID, accounts: List<PlaidAccount>, now: Instant = Instant.now()) {
    accounts.forEach { a ->
        val b = a.balances
        update(
            """INSERT INTO accounts (user_id, item_id, plaid_account_id, name, mask, type, subtype,
                                     balance_current, balance_available, credit_limit, balance_updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT (plaid_account_id) DO UPDATE SET
                   balance_current = EXCLUDED.balance_current,
                   balance_available = EXCLUDED.balance_available,
                   credit_limit = EXCLUDED.credit_limit,
                   balance_updated_at = EXCLUDED.balance_updated_at
               WHERE accounts.user_id = EXCLUDED.user_id""",
            userId, itemId, a.accountId, a.name, a.mask, a.type, a.subtype,
            b?.current.toCents(), b?.available.toCents(), b?.limit.toCents(), if (b != null) now else null,
        )
    }
}

private fun Double?.toCents(): Long? = this?.let { BigDecimal.valueOf(it).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact() }
