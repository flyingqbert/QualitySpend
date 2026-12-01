package com.qualityspend.shared.api

import kotlinx.serialization.Serializable

/*
 * Request and response bodies for the QualitySpend HTTP API.
 *
 * Shared by the backend and (later) the iOS/Android apps through Kotlin Multiplatform,
 * so both sides always agree on field names. Money is always integer cents, where a
 * positive amount is money spent and a negative amount is a refund or payment
 * (the same sign convention Plaid uses). Months are "YYYY-MM"; dates are "YYYY-MM-DD".
 */

@Serializable
data class ErrorResponse(val code: String, val message: String)

// ---------- Account & devices ----------

@Serializable
data class MeResponse(
    val userId: String,
    val email: String?,
    val displayName: String?,
    val deviceId: String,
)

@Serializable
data class DeviceDto(
    val id: String,
    val displayName: String,
    val platform: String,
    val lastActiveAt: String,
    val current: Boolean,
)

// ---------- Plaid connections ----------

@Serializable
data class LinkTokenRequest(
    /** Set to re-open Link in update mode for an item that needs re-auth. */
    val itemId: String? = null,
    /** Android needs the app's package name; iOS/web leave this null. */
    val androidPackageName: String? = null,
)

@Serializable
data class LinkTokenResponse(val linkToken: String, val expiration: String)

@Serializable
data class ExchangeRequest(
    val publicToken: String,
    val institutionId: String? = null,
    val institutionName: String? = null,
)

@Serializable
data class AccountDto(
    val id: String,
    val name: String,
    val mask: String?,
    val type: String,
    val subtype: String?,
    /** "Show in QualitySpend". Off: still syncs, but its transactions are left out everywhere. */
    val shown: Boolean = true,
    /** Plaid's balances in cents, refreshed on every sync; null when the bank doesn't report one. Credit: amount owed. */
    val balanceCents: Long? = null,
    /** Credit: credit left. Depository: balance minus pending. */
    val availableCents: Long? = null,
    /** Credit only, as the bank reports it. */
    val creditLimitCents: Long? = null,
    /** A credit limit the person typed in (for banks that don't report one); wins over [creditLimitCents]. */
    val manualCreditLimitCents: Long? = null,
    /** "Count in Overview & budgets": off = in Transactions only. */
    val inOverview: Boolean = true,
    /** ISO-8601 instant the balances were fetched. */
    val balanceUpdatedAt: String? = null,
)

/** PATCH /v1/accounts/{id} */
@Serializable
data class AccountUpdate(
    val shown: Boolean? = null,
    val inOverview: Boolean? = null,
    /** Typed-in credit limit in cents (> 0). */
    val creditLimitCents: Long? = null,
    /** Removes the typed-in limit (back to whatever the bank reports). */
    val clearCreditLimit: Boolean = false,
)

@Serializable
data class ConnectionDto(
    val id: String,
    val institutionName: String?,
    /** "connected" or "needs_reauth" — the two states the UI shows. */
    val status: String,
    val lastSyncedAt: String?,
    /** True until the first full history sync has arrived ("Syncing history…"). */
    val historyPending: Boolean,
    val accounts: List<AccountDto>,
)

@Serializable
data class SyncResultDto(val added: Int, val modified: Int, val removed: Int)

/** LOCAL ONLY (`POST /v1/dev/reset`): delete transactions (optionally rules and labels) and sync again. */
@Serializable
data class DevResetRequest(val removeRules: Boolean = false, val removeLabels: Boolean = false)

@Serializable
data class DevResetResult(val removed: Int, val added: Int, val failedConnections: Int = 0)

// ---------- Transactions ----------

@Serializable
data class SplitDto(val categoryId: String, val amountCents: Long)

@Serializable
data class TransactionDto(
    val id: String,
    val accountId: String,
    val date: String,
    val merchant: String,
    val amountCents: Long,
    val pending: Boolean,
    val categoryId: String?,
    /** plaid | rule | manual | none */
    val categorySource: String,
    val plaidCategory: String?,
    /** Not spending (card payment, transfer, income): left out of budgets. */
    val excluded: Boolean,
    val needsReview: Boolean,
    val note: String?,
    val labelIds: List<String>,
    val splits: List<SplitDto>,
)

@Serializable
data class TransactionPage(val items: List<TransactionDto>, val nextCursor: String?)

@Serializable
data class TransactionUpdate(
    val categoryId: String? = null,
    /** Set true to move the transaction back to Uncategorized. */
    val clearCategory: Boolean = false,
    /**
     * Set true to drop a hand-picked category and let rules, then the bank's category, decide again
     * (what "Undo" after categorizing needs). Ignored when [categoryId] or [clearCategory] is set.
     */
    val autoCategory: Boolean = false,
    /** An empty string clears the note. */
    val note: String? = null,
    /** Replaces the transaction's labels. */
    val labelIds: List<String>? = null,
    val reviewed: Boolean? = null,
    val excluded: Boolean? = null,
)

@Serializable
data class BulkTransactionUpdate(
    val ids: List<String>,
    val categoryId: String? = null,
    val addLabelIds: List<String> = emptyList(),
    val markReviewed: Boolean = false,
)

@Serializable
data class SplitsRequest(val splits: List<SplitDto>)

// ---------- Categories, labels, rules ----------

@Serializable
data class CategoryDto(
    val id: String,
    val name: String,
    val position: Int,
    /** Null means "No budget (track only)". */
    val monthlyBudgetCents: Long?,
    val rollover: Boolean,
    val archived: Boolean,
)

@Serializable
data class CreateCategoryRequest(
    val name: String,
    val monthlyBudgetCents: Long? = null,
    val rollover: Boolean = false,
)

@Serializable
data class UpdateCategoryRequest(
    val name: String? = null,
    val monthlyBudgetCents: Long? = null,
    /** Set true to switch a category to "No budget (track only)". */
    val clearBudget: Boolean = false,
    val rollover: Boolean? = null,
    val archived: Boolean? = null,
)

@Serializable
data class ReorderRequest(val ids: List<String>)

@Serializable
data class MergeCategoryRequest(val intoCategoryId: String)

@Serializable
data class LabelDto(val id: String, val name: String)

@Serializable
data class CreateLabelRequest(val name: String)

@Serializable
data class RuleDto(
    val id: String,
    /** merchant | amount | account | plaid_category */
    val field: String,
    /** contains | is | starts_with | gt | lt (gt/lt only for amount) */
    val op: String,
    /** For amount rules this is a decimal dollar value, e.g. "50.00". */
    val value: String,
    val categoryId: String?,
    val labelIds: List<String>,
    val position: Int,
    val enabled: Boolean,
)

@Serializable
data class RuleRequest(
    val field: String,
    val op: String,
    val value: String,
    val categoryId: String? = null,
    val labelIds: List<String> = emptyList(),
    val enabled: Boolean = true,
    /** Run the new rule over existing transactions (manual choices are never overwritten). */
    val applyToPast: Boolean = false,
)

@Serializable
data class ApplyRuleResult(val matched: Int, val updated: Int)

// ---------- Budgets ----------

@Serializable
data class BudgetLineDto(
    val categoryId: String,
    val categoryName: String,
    val budgetCents: Long?,
    val carryInCents: Long,
    val spentCents: Long,
    /** budget + carry-in − spent; negative means over budget. Null when there is no budget. */
    val remainingCents: Long?,
    val rollover: Boolean,
)

@Serializable
data class BudgetMonthDto(
    val month: String,
    val lines: List<BudgetLineDto>,
    val totalBudgetCents: Long,
    val totalSpentCents: Long,
    val uncategorizedCents: Long,
)

@Serializable
data class SetBudgetRequest(val amountCents: Long?)

// ---------- Small results ----------

@Serializable
data class SignOutOthersResponse(val signedOut: Int)

@Serializable
data class BulkUpdateResponse(val updated: Int)

@Serializable
data class RuleWithResult(val rule: RuleDto, val applied: ApplyRuleResult?)

// ---------- Overview ----------

/**
 * Everything the app's Overview screen needs in one round-trip: the month's budget lines and totals,
 * how many transactions need review (plus the first few to show), and each connection's status.
 */
@Serializable
data class OverviewDto(
    val month: String,
    val budget: BudgetMonthDto,
    val needsReviewCount: Int,
    /** How many of this month's transactions are Uncategorized (not excluded, not split). */
    val uncategorizedCount: Int,
    /** Newest needs-review transactions first, at most [OVERVIEW_REVIEW_PREVIEW]. */
    val reviewPreview: List<TransactionDto>,
    val connections: List<ConnectionDto>,
)

const val OVERVIEW_REVIEW_PREVIEW = 5
