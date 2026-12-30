package com.qualityspend.shared.api

import kotlinx.serialization.SerialName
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
data class ErrorResponse(
    val code: String,
    val message: String,
    /** The request field a validation error is about ("goalCents", "name", "month"), when the server knows it. */
    val field: String? = null,
)

// ---------- Account & devices ----------

@Serializable
data class MeResponse(
    /** The signed-in person (in a family, not the data owner). */
    val userId: String,
    val email: String?,
    val displayName: String?,
    val deviceId: String,
    /** "owner" (their own data, or a family's owner) or "member" (sees and edits [familyOwnerName]'s data). */
    val role: String = "owner",
    /** A member's family owner (display name, else email); null for an owner. */
    val familyOwnerName: String? = null,
    /** The guides ("bills", "welcome", "welcome_web") this person has seen. Null from an older server: don't show any by itself. */
    val seenGuides: List<String>? = null,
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
    /**
     * `android` | `ios` | `web` (null = as before: Android or iOS). `web`: the server adds Plaid's OAuth `redirect_uri`,
     * chosen from its own per-environment allow-list (`PLAID_WEB_REDIRECT_URIS`), never from the client.
     */
    val platform: String? = null,
)

@Serializable
data class LinkTokenResponse(val linkToken: String, val expiration: String)

@Serializable
data class ExchangeRequest(
    val publicToken: String,
    val institutionId: String? = null,
    val institutionName: String? = null,
    /**
     * The accounts Link says were picked. With [institutionId], the server refuses a login that's already linked
     * before exchanging the token: on Plaid's Trial plan every exchanged login counts toward the limit, even removed.
     */
    val accounts: List<LinkedAccountDto> = emptyList(),
)

/** One account from Plaid Link's success metadata: last four, type ("depository") and subtype ("checking"). */
@Serializable
data class LinkedAccountDto(val mask: String? = null, val type: String? = null, val subtype: String? = null)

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
    /** "Pending charges come in reversed": sync flips this card's pending amounts (BCU reports them negative). */
    val pendingReversed: Boolean = false,
    /** ISO-8601 instant the balances were fetched. */
    val balanceUpdatedAt: String? = null,
    /**
     * Money set aside on paper in this account: what's saved in its active and reached savings goals
     * (paused ones too: the money is still set aside). Not part of the bank's numbers.
     */
    val setAsideCents: Long = 0,
    /**
     * Server-computed: what the bank says can be spent from a checking or savings account (`available`, else
     * `balance`). Null for cards and loans, without a balance, or from an older server.
     */
    val spendableCents: Long? = null,
    /** Server-computed Free to spend: [spendableCents] − [setAsideCents]; below 0 when more is set aside than is there. */
    val freeToSpendCents: Long? = null,
    /**
     * Server-computed: the account sheet's Free to spend breakdown, from the balance down to Free to spend (the lines
     * add up to [freeToSpendCents]). Null when nothing is set aside here.
     */
    val breakdown: List<BreakdownLineDto>? = null,
    /** 529 accounts only: the saved projection inputs; null until the owner sets one up (or from an older server). */
    val plan529: Plan529Dto? = null,
    /**
     * Near-limit alert: dollars left before the limit, in cents ($0.01–$1,000,000, less than the limit); null = off or
     * not set yet (balance-alerts custom-amounts.md §5).
     */
    val creditAlertLeftCents: Long? = null,
    /** Low balance alert level in cents ($0.01–$1,000,000); null = Off. */
    val lowBalanceCents: Long? = null,
)

/**
 * A 529 account's projection inputs (design/529-projection/projection.md §7). [growthBp]: 0–1200 in steps of 50;
 * [monthlyContributionCents]: 0–10,000,000 (added each month before the draw start); [drawStartMonth]: "YYYY-MM", the
 * first yearly draw; [drawYears]: 1–10. Checked by `Plan529Math.problem`; the projection itself is worked out on device.
 */
@Serializable
data class Plan529Dto(
    val growthBp: Int,
    val monthlyContributionCents: Long,
    val drawStartMonth: String,
    val drawYears: Int,
)

/**
 * One line of an account's Free to spend breakdown. [kind]: `balance` (the bank's balance, the row's headline),
 * `available` (only available is reported), `pending` (balance − available, taken off), `adjustment` (available is
 * higher than the balance: added), `goal` (a savings goal's money, taken off; [goalId] set). [amountCents] is the
 * line's size: `pending`, `adjustment` and `goal` lines are never negative; the sign comes from [kind].
 */
@Serializable
data class BreakdownLineDto(val kind: String, val label: String, val amountCents: Long, val goalId: String? = null)

/** PATCH /v1/accounts/{id} */
@Serializable
data class AccountUpdate(
    val shown: Boolean? = null,
    val inOverview: Boolean? = null,
    val pendingReversed: Boolean? = null,
    /** Typed-in credit limit in cents (> 0). */
    val creditLimitCents: Long? = null,
    /** Removes the typed-in limit (back to whatever the bank reports). */
    val clearCreditLimit: Boolean = false,
    /** 529 accounts only: saves the whole plan (every field; omitted = unchanged). */
    val plan529: Plan529Dto? = null,
    /** Removes the 529 plan. Sending it with [plan529] is a 400. */
    val clearPlan529: Boolean = false,
    /**
     * Turns the near-limit alert on at this amount left (cards and credit lines): $0.01 to $1,000,000 and less than the
     * effective limit this PATCH leaves (custom-amounts.md §5.2).
     */
    val creditAlertLeftCents: Long? = null,
    /** Turns the near-limit alert off (it stays off until the owner turns it on). Sending it with [creditAlertLeftCents] is a 400. */
    val clearCreditAlert: Boolean = false,
    /** Low balance alert level in cents (checking and savings): $0.01 to $1,000,000. */
    val lowBalanceCents: Long? = null,
    /** Turns the low balance alert Off. Sending it with [lowBalanceCents] is a 400. */
    val clearLowBalance: Boolean = false,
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
    /** The bank's logo, relative to the API base and versioned (`/v1/institutions/ins_1/logo?v=…`); null = no logo. */
    val logoUrl: String? = null,
    /** Plaid's `primary_color` (`#RRGGBB`), only sent with a [logoUrl]. */
    val brandColor: String? = null,
    /**
     * When Plaid last pulled this bank's transactions (ISO-8601), which is what "updated" means to a person; null until
     * a sync has read it. [lastSyncedAt] is only when we last asked Plaid, which says nothing about the bank.
     */
    val bankCheckedAt: String? = null,
)

/**
 * Sync now's answer. [refreshing]: the server also asked Plaid to check the bank right away (`/transactions/refresh`);
 * anything it finds arrives within minutes through the webhook, after this answer. False where Plaid doesn't offer it.
 */
@Serializable
data class SyncResultDto(val added: Int, val modified: Int, val removed: Int, val refreshing: Boolean = false)

/** LOCAL ONLY (`POST /v1/dev/reset`): delete transactions (optionally rules and labels) and sync again. */
@Serializable
data class DevResetRequest(val removeRules: Boolean = false, val removeLabels: Boolean = false)

@Serializable
data class DevResetResult(val removed: Int, val added: Int, val failedConnections: Int = 0)

/** LOCAL ONLY: `POST /v1/dev/notifications/test`. [type]: one `PushType` wire value; null sends one of every type. */
@Serializable
data class DevNotificationTestRequest(val type: String? = null)

/** How many sends the configured push sender accepted (one per type per device). */
@Serializable
data class DevNotificationTestResult(val sent: Int)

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
    /** Paid from a savings goal: left out of budgets and Overview spending in full. Null otherwise. */
    val paidFromGoal: PaidFromGoalDto? = null,
    /**
     * The rule that filed it when [categorySource] is `rule` (null otherwise, or when that rule was deleted). Undo sends
     * it back in a [TransactionSnapshotDto], so a restored row keeps its rule link.
     */
    val ruleId: String? = null,
    /**
     * Its place within its day in the bank's list (lower = nearer the top): lists sort by [date], then this. [date] is
     * the day of the purchase when the bank reports one (what the bank's list shows), else the day Plaid gives.
     */
    val bankOrder: Long = 0,
)

/** A purchase paid from savings: which goal, and what the goal's `paid` ledger entry took (at most what was saved). */
@Serializable
data class PaidFromGoalDto(val goalId: String, val goalName: String, val entryId: String, val amountCents: Long)

/** POST /v1/transactions/{id}/paid-from-goal */
@Serializable
data class PayFromGoalRequest(val goalId: String)

/** The purchase and the goal after paying from it (or undoing that). */
@Serializable
data class PaidFromGoalResult(val transaction: TransactionDto, val goal: SavingsGoalDto)

@Serializable
data class TransactionPage(val items: List<TransactionDto>, val nextCursor: String?)

/**
 * `GET /v1/transactions/summary` (same filters as the list): [count] matches; [totalCents] = purchases minus
 * refunds, leaving out card payments, transfers and income ([excludedCount] of them).
 */
@Serializable
data class TransactionSummaryDto(val count: Int, val totalCents: Long, val excludedCount: Int = 0)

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

/**
 * `POST /v1/transactions/bulk`: the rows are either [ids] or everything [filter] matches (resolved by the server over
 * visible transactions; 1,000 rows at most, 400 above), not both. Every change is optional.
 */
@Serializable
data class BulkTransactionUpdate(
    val ids: List<String> = emptyList(),
    val filter: TransactionFilterDto? = null,
    /**
     * Files the rows under this category by hand (`category_source = manual`). Split purchases are skipped, and so is
     * [reviewed] / [markReviewed] for them ([BulkUpdateResponse.splitsKept]); labels and [excluded] still apply.
     */
    val categoryId: String? = null,
    val addLabelIds: List<String> = emptyList(),
    val removeLabelIds: List<String> = emptyList(),
    val markReviewed: Boolean = false,
    /** true = mark reviewed (same as [markReviewed]), false = back to Needs review. */
    val reviewed: Boolean? = null,
    /** Not spending (card payment, transfer, income) or back to spending. */
    val excluded: Boolean? = null,
    /**
     * With [filter] only: how many rows the client showed as matching ("Select all 214 matching"). When the filter now
     * matches a different number the change is refused (409 `count_changed`), so it never touches rows nobody saw.
     */
    val expectedCount: Int? = null,
)

/** The `GET /v1/transactions` filters as a body (bulk "Select all N matching"). Same meaning as the query parameters. */
@Serializable
data class TransactionFilterDto(
    val month: String? = null,
    val from: String? = null,
    val to: String? = null,
    /** Category ids and/or `uncategorized`; a row matching any of them. */
    val category: List<String> = emptyList(),
    val accountId: String? = null,
    val labelId: String? = null,
    val needsReview: Boolean? = null,
    val pending: Boolean? = null,
    val excluded: Boolean? = null,
    /** plaid | rule | manual | none; a row matching any of them. */
    val categorySource: List<String> = emptyList(),
    val search: String? = null,
    val overview: Boolean = false,
    /** Only what budgets count (see the `spending` query parameter). */
    val spending: Boolean = false,
)

/**
 * What a bulk change can touch on one row, as it was before (bulk response) or as it should be again (restore).
 * [ruleId] is the rule that filed it when [categorySource] is `rule`.
 */
@Serializable
data class TransactionSnapshotDto(
    val id: String,
    val categoryId: String?,
    /** plaid | rule | manual | none */
    val categorySource: String,
    val ruleId: String? = null,
    val excluded: Boolean,
    val needsReview: Boolean,
    val labelIds: List<String>,
)

/** `POST /v1/transactions/restore` (Undo a bulk change): send back the bulk response's [BulkUpdateResponse.previous]. */
@Serializable
data class RestoreTransactionsRequest(val items: List<TransactionSnapshotDto>)

/**
 * [restored] rows put back (returned in [items]); [skipped]: rows that weren't restored because they're gone, hidden,
 * someone else's, or now paid from savings while the snapshot says excluded.
 */
@Serializable
data class RestoreTransactionsResponse(val restored: Int, val skipped: Int, val items: List<TransactionDto>)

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
    /**
     * Its chart color, 0–5: the categories with the most spending over the last 12 months (counting from today, so
     * the same in every month shown), biggest first. Null: it shares the gray "Other".
     */
    val colorSlot: Int? = null,
    /** Server-computed: `under` | `over` (remaining below 0) | `no_budget`. Null from an older server. */
    val status: String? = null,
    /** Server-computed: spent as a whole percent of budget + carry-in, uncapped (111). Null without a budget. */
    val percent: Int? = null,
)

@Serializable
data class BudgetMonthDto(
    val month: String,
    val lines: List<BudgetLineDto>,
    val totalBudgetCents: Long,
    val totalSpentCents: Long,
    val uncategorizedCents: Long,
    /** Server-computed: spent in categories that have a budget ("$2,184.37 of $2,800"). Null from an older server. */
    val spentInBudgetedCents: Long? = null,
    /** Server-computed: [totalBudgetCents] − [spentInBudgetedCents]; negative is over. */
    val leftCents: Long? = null,
    /** Server-computed: [spentInBudgetedCents] as a whole percent of [totalBudgetCents] (0 without budgets), uncapped. */
    val percent: Int? = null,
    /** The person's today (yyyy-mm-dd, their time zone) that [daysLeft] counts from. */
    val asOf: String? = null,
    /** Server-computed: whole days left in [month] after [asOf] (0 = the last day); null when [month] isn't [asOf]'s month. */
    val daysLeft: Int? = null,
)

@Serializable
data class SetBudgetRequest(val amountCents: Long?)

// ---------- Small results ----------

/**
 * Optional body of `POST /v1/devices/sign-out-others`. [platform] null (or no body at all): every other device;
 * "ios" / "android" / "web": only that platform's other devices. Anything else is a 400.
 */
@Serializable
data class SignOutOthersRequest(val platform: String? = null)

@Serializable
data class SignOutOthersResponse(val signedOut: Int)

/**
 * [updated]: rows at least one part of the request was applied to (also when the value was already the same).
 * [previous]: each of them as it was before the change, for Undo (`POST /v1/transactions/restore`).
 */
@Serializable
data class BulkUpdateResponse(
    val updated: Int,
    val previous: List<TransactionSnapshotDto> = emptyList(),
    /** Split purchases that kept their split: the category was skipped. 0 without a category in the request. */
    val splitsKept: Int = 0,
    /** Rows this request moved out of Needs review. */
    val reviewed: Int = 0,
)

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
    /** Overview's Saving card: the goals that hold money (active or reached), display order. */
    val goalsSummary: GoalsSummaryDto = GoalsSummaryDto(),
    /**
     * Transactions that need review on visible accounts with "Count in Overview" off, any month. Overview leaves them
     * out of [needsReviewCount] and [reviewPreview]; its caught-up card says they wait in Review.
     */
    val needsReviewElsewhereCount: Int = 0,
    /** The Spent card's graph. Null from an older server (no graph). */
    val spendingDays: SpendingDaysDto? = null,
)

/**
 * Running spending totals by day, counted exactly like [BudgetMonthDto.totalSpentCents]: index 0 is the 1st. Daily
 * amounts are the differences. A refund can make a total go down. `GET /v1/budgets/{month}/{categoryId}/days` sends the
 * same for one category, ending at its line's `spentCents`.
 */
@Serializable
data class SpendingDaysDto(
    /**
     * The month shown, through the person's today (the whole month once it's over), so the last total is the month's
     * `totalSpentCents`. Empty for a month that hasn't started and has no spending.
     */
    val totalsCents: List<Long>,
    /** The whole month before it; empty when nothing was spent in it. */
    val previousTotalsCents: List<Long>,
)

/** One calendar year of spending, month by month: `GET /v1/spending/years/{year}` (Year in review). */
@Serializable
data class SpendingYearDto(
    val year: Int,
    /** January to December, always twelve; 0 for a month with no spending or one that hasn't started. */
    val months: List<SpendingMonthDto>,
    /** The sum of [months]. */
    val totalSpentCents: Long,
    /** The first year with any spending, so nothing is earlier; this year (the person's zone) when there's none yet. */
    val firstYear: Int,
)

/** One month of [SpendingYearDto]: the same total as [BudgetMonthDto.totalSpentCents], Overview's Spent card. */
@Serializable
data class SpendingMonthDto(
    /** "2026-11" */
    val month: String,
    val totalSpentCents: Long,
)

/**
 * The Saving card on Overview, so Overview is one call. Same goal shape as `GET /v1/goals`; the totals are the
 * server's (over [goals]: active and reached), so every app shows the same numbers.
 */
@Serializable
data class GoalsSummaryDto(
    val goals: List<SavingsGoalDto> = emptyList(),
    val count: Int = 0,
    val totalSavedCents: Long = 0,
    val totalGoalCents: Long = 0,
)

const val OVERVIEW_REVIEW_PREVIEW = 5

// ---------- Savings goals ----------

/**
 * A savings goal: money set aside on paper inside a checking/savings account (nothing moves at the bank).
 * [savedCents] is the sum of the goal's ledger entries.
 */
@Serializable
data class SavingsGoalDto(
    val id: String,
    val name: String,
    val position: Int,
    val goalCents: Long,
    /** Null when the account's bank was removed; the app asks for another account. */
    val accountId: String?,
    val contributionCents: Long,
    /** day_of_month | paycheck */
    val schedule: String,
    /** 1–28, or 31 = last day of the month (day_of_month only). */
    val scheduleDay: Int,
    /** active | reached | paid | completed */
    val status: String,
    val savedCents: Long,
    /** Schedule bookkeeping for the shared next-contribution maths (don't show): see GoalMath.nextScheduledDate. */
    val scheduleStart: String,
    val scheduledThrough: String?,
    /** Set when [schedule] is paycheck. */
    val paycheck: PaycheckScheduleDto? = null,
    /** Set while an auto increase is on. */
    val autoIncrease: AutoIncreaseDto? = null,
    /** Reached, paid from and kept below its target: saves nothing more (see SavingsGoal.kept). */
    val kept: Boolean = false,
    /** Off: nothing is set aside on its own (only money added by hand); [contributionCents] is then 0 or the last amount. */
    val autoSave: Boolean = true,
    /** "Pause saving": nothing is set aside until it's resumed (only with [autoSave]). */
    val paused: Boolean = false,
    /**
     * Server-computed values as of the user's today ([GoalDerivedDto.asOf]), from the same shared `GoalMath` and goal
     * display the apps run. Null from an older server.
     */
    val derived: GoalDerivedDto? = null,
)

/**
 * What a goal works out to as of [asOf] (the user's today), so web, iOS and Android show the same values. Texts are
 * English; [statusKey] and the raw values let a client word them itself.
 */
@Serializable
data class GoalDerivedDto(
    val asOf: String,
    /** What's still to save, never below zero. */
    val leftCents: Long,
    /** Saved as a share of the goal, 0–100. */
    val percent: Int,
    /** The contribution with the auto increases due by [asOf] applied ([SavingsGoalDto.contributionCents] without one). */
    val effectiveContributionCents: Long,
    /** The next contribution (cut to what's left); null when nothing more is scheduled (reached, closed, paused, auto save off). */
    val nextContribution: NextContributionDto?,
    /** When the auto increase next applies (null without one). */
    val increaseNextOn: String?,
    /** "YYYY-MM" the scheduled contributions reach the goal; null when not saving, already reached or not known. */
    val projectedReachMonth: String?,
    /** "Reaches $1,200 by Nov 2027" */
    val projectionText: String?,
    /** Active with Auto save on, but its account is missing, hidden or can't hold a goal: nothing is set aside. */
    val pausedByAccount: Boolean,
    /** Offer "Pause saving" / "Resume saving". */
    val canPause: Boolean,
    /** Offer "Take money out". */
    val canWithdraw: Boolean,
    /** The goal can pay for a purchase ("Paid from savings" lists it). */
    val canPayFrom: Boolean,
    /** schedule | needs_account | auto_save_off | saving_paused | reached | kept | paid | completed */
    val statusKey: String,
    /** The row's status: "$200 on the 1st", "Paused: pick an account", "Auto save off", "Paused", "Goal reached", "Kept · not saving", "Paid", "Completed". */
    val statusText: String,
    /** "$200 on the 1st", "$100 every other paycheck" (increases applied); null with Auto save off. */
    val scheduleText: String?,
    /** The goal sheet's line under the bar: "$3,300 to go · next $200 on Dec 1", "$3,300 to go", "Goal reached". */
    val progressText: String,
    /** "Increases 5% every 3 months · next on Mar 1" while saving with an auto increase. */
    val increaseText: String?,
)

/**
 * The next contribution: [date] is null for a paycheck whose payer's cadence isn't known; [paychecksAway] (1 = the next
 * one) is set for paychecks, whose [date] is an estimate. [text]: "Next: $210 on Mar 1", "Next: $100 around Dec 11".
 */
@Serializable
data class NextContributionDto(val date: String?, val amountCents: Long, val paychecksAway: Int?, val text: String)

/**
 * POST /v1/goals/preview: the goal editor's draft, as POST /v1/goals or PATCH /v1/goals/{id} would take it ([goalId] set:
 * an edit of that goal, whose omitted [accountId] keeps its account). Nothing is saved.
 */
@Serializable
data class GoalPreviewRequest(
    val goalId: String? = null,
    val goalCents: Long,
    val accountId: String? = null,
    val contributionCents: Long = 0,
    val schedule: String = "day_of_month",
    val scheduleDay: Int = 1,
    val paycheckPayer: String? = null,
    val paycheckEvery: Int = 1,
    /** Null (or kind "off"): no auto increase. */
    val autoIncrease: AutoIncreaseDto? = null,
    val autoSave: Boolean = true,
)

/** A goal's paycheck schedule. [counted]: paychecks seen since the schedule started (every [every]th one saves, starting with the first). */
@Serializable
data class PaycheckScheduleDto(
    /** The payer's key (from a paycheck candidate). */
    val payer: String,
    val payerName: String,
    val every: Int,
    val counted: Int = 0,
    /** The payer's latest posted deposit into the account, and its usual gap in days (null = not steady yet). */
    val lastOn: String? = null,
    val cadenceDays: Int? = null,
)

/**
 * [kind] percent ([value] in basis points, at most 10,000) | amount ([value] in cents). Server-set: [nextOn] (the next
 * increase) and [anchorOn] (the first one: every increase falls on anchorOn + k × everyMonths).
 */
@Serializable
data class AutoIncreaseDto(
    val kind: String,
    val value: Long,
    val everyMonths: Int,
    val nextOn: String? = null,
    val anchorOn: String? = null,
)

/** One repeating deposit into an account (GET /v1/goals/paycheck-candidates?accountId=). [recent] newest first, amounts positive. */
@Serializable
data class PaycheckCandidateDto(
    val payer: String,
    val name: String,
    val cadenceDays: Int? = null,
    val recent: List<PaycheckDepositDto>,
)

@Serializable
data class PaycheckDepositDto(val date: String, val amountCents: Long)

@Serializable
data class CreateGoalRequest(
    val name: String,
    val goalCents: Long,
    val accountId: String,
    /** Required (> 0) with [autoSave]; ignored without it. */
    val contributionCents: Long = 0,
    val schedule: String = "day_of_month",
    val scheduleDay: Int = 1,
    /** Required for schedule = paycheck: a candidate's payer, with how often to save (1 = every paycheck). */
    val paycheckPayer: String? = null,
    val paycheckEvery: Int = 1,
    /** Null: off. The first increase is everyMonths from today ([AutoIncreaseDto.nextOn] is ignored). */
    val autoIncrease: AutoIncreaseDto? = null,
    /** False: the goal only grows by money added by hand (no amount, paycheck schedule or auto increase). */
    val autoSave: Boolean = true,
)

/** Only the fields that change. [status] "completed" is Mark complete, "active" reopens a completed goal. */
@Serializable
data class UpdateGoalRequest(
    val name: String? = null,
    val goalCents: Long? = null,
    val accountId: String? = null,
    val contributionCents: Long? = null,
    val schedule: String? = null,
    val scheduleDay: Int? = null,
    val status: String? = null,
    /** With schedule = paycheck (or on a paycheck goal): the payer, and how often. A new payer or schedule restarts the count from today. */
    val paycheckPayer: String? = null,
    val paycheckEvery: Int? = null,
    /** kind "off" turns it off; a new everyMonths (or turning it on) sets the next increase everyMonths from today. */
    val autoIncrease: AutoIncreaseDto? = null,
    /**
     * False turns Auto save off (clears the paycheck schedule and auto increase). True turns it back on: it needs an
     * amount (sent, or the goal's last one) and saves from today, without catching up.
     */
    val autoSave: Boolean? = null,
    /** True pauses saving (an active goal with Auto save on); false resumes it from today, without catching up. */
    val paused: Boolean? = null,
)

/** One ledger line (removed lines aren't listed). [amountCents] is positive for money added, negative for money taken out. */
@Serializable
data class SavingsEntryDto(
    val id: String,
    val goalId: String,
    /** scheduled | one_time | withdrawal | paid */
    val kind: String,
    val amountCents: Long,
    val onDate: String,
    val transactionId: String? = null,
    val note: String? = null,
    val createdAt: String,
    /** A scheduled line set aside on a paycheck (not a month); stored with the entry. */
    val fromPaycheck: Boolean = false,
)

/** `GET /v1/goals/{id}/entries?limit=&cursor=`: newest first; [nextCursor] is null on the last page. */
@Serializable
data class SavingsEntryPage(val items: List<SavingsEntryDto>, val nextCursor: String?)

/** Add money (one_time) or take money out (withdrawal). [amountCents] is always positive here. */
@Serializable
data class AddEntryRequest(
    val kind: String,
    val amountCents: Long,
    val note: String? = null,
)

/** The new entry and the goal after it (saved amount, status). */
@Serializable
data class GoalEntryResult(val goal: SavingsGoalDto, val entry: SavingsEntryDto)

// ---------- Bills ----------

/**
 * One bill card for a month. [amountCents] null: nothing that month (shown as "—"). [source]: "entry" (imported from
 * the sheet), "manual" (typed in), "label" (posted transactions with [labelId]) or "carried"; null with no amount.
 */
@Serializable
data class BillCardDto(
    val typeId: String,
    val name: String,
    /** bill | withholding */
    val kind: String,
    val amountCents: Long? = null,
    /** Who was paid ("AT&T"), when the sheet named one, or the labeled transactions' merchant. */
    val payee: String? = null,
    val paid: Boolean = false,
    /**
     * entry (imported from the sheet) | manual (typed in while paying; replaced once the labeled transaction posts) |
     * label (the month's posted transactions with [labelId]; can't be typed over) | carried (withholding: last
     * month's amount, until this month's is set).
     */
    val source: String? = null,
    val labelId: String? = null,
    val labelName: String? = null,
    /** The first month ("YYYY-MM") a removed card is no longer on the screen; null: it isn't removed. */
    val endMonth: String? = null,
    /** The first month ("YYYY-MM") [labelId] counts for; null: every month (or no label). */
    val labelFrom: String? = null,
)

/** Budgets › Bills for one month: cards in their fixed order (bills, then withholding). */
@Serializable
data class BillMonthDto(
    val month: String,
    val cards: List<BillCardDto>,
    /** The balance the month's bills come out of (from the sheet); null when there isn't one. */
    val balanceBeforeCents: Long? = null,
    /** Server-computed: the bill cards' amounts added up. Null from an older server. */
    val billsTotalCents: Long? = null,
    /** Server-computed: the withholding cards' amounts added up. */
    val withholdingTotalCents: Long? = null,
    /** Server-computed: [balanceBeforeCents] − bills − withholding (the sheet's "Account Balance (New)"); null without a balance. */
    val leftCents: Long? = null,
    /** Suggested bills to offer, in order: only for this month and the next, never hidden ones or ones a card covers. */
    val suggestions: List<BillSuggestionDto> = emptyList(),
    /** True when some hidden suggestions could be shown again (this month and the next only). */
    val canRestoreSuggestions: Boolean = false,
    /** Which cards hold which labels, as of this month (for the label picker). */
    val labelUse: List<BillLabelUseDto> = emptyList(),
)

/** A suggested bill ("electricity", "Electricity"). The server owns the list. */
@Serializable
data class BillSuggestionDto(val key: String, val name: String)

/**
 * A label a bill card holds. [inUse]: that card is on the screen this month or later, so another can't pick the label
 * (every such card is listed). Otherwise it's the old card whose months the chart of a card picking the label now shows
 * (at most one per label, and only for labels not in use).
 */
@Serializable
data class BillLabelUseDto(val labelId: String, val typeId: String, val cardName: String, val inUse: Boolean)

/**
 * One month of a bill card's history (the bar chart). [cardName]: the card the month comes from, when it's an older one
 * with another name that held the same label.
 */
@Serializable
data class BillPointDto(val month: String, val amountCents: Long? = null, val payee: String? = null, val cardName: String? = null)

/**
 * GET /v1/bill-types/{id}/chart: a bill card's 12 months up to the month (oldest first) and the chart sheet's numbers
 * over the months with an amount above $0 (all null when there are none). The average is in whole cents, rounded down.
 */
@Serializable
data class BillHistoryDto(
    val points: List<BillPointDto>,
    val averageCents: Long? = null,
    val highCents: Long? = null,
    val lowCents: Long? = null,
    /** A removed card's label went on to this card; null when it isn't removed or no later card holds the label. */
    val continuesOn: BillContinuesOnDto? = null,
)

/** The next card to hold a removed card's label, and the month ("YYYY-MM") it counts from. */
@Serializable
data class BillContinuesOnDto(val cardName: String, val month: String)

/**
 * Changes a bill card: its [name], and its label: [labelId] ties one of the household's, [newLabelName] creates one (or
 * uses the one with that name) and ties it, [clearLabel] clears it.
 */
@Serializable
data class BillTypeUpdate(
    val labelId: String? = null,
    val clearLabel: Boolean = false,
    val name: String? = null,
    val newLabelName: String? = null,
    /** The month on screen ("YYYY-MM"); absent: this month. */
    val month: String? = null,
)

/** POST /v1/bills/{month}/types: adds a card from that month on. */
@Serializable
data class CreateBillTypeRequest(
    /** A random uuid the client makes; sending the same one again changes nothing and returns the card. */
    val createId: String,
    /** bill | withholding */
    val kind: String,
    val name: String,
    /** The suggestion it was added from, which is then hidden. */
    val suggestionKey: String? = null,
    /** Required for withholding (0 is fine); not allowed for a bill. */
    val amountCents: Long? = null,
)

@Serializable
data class CreatedBillTypeDto(
    val typeId: String,
    /** new | back (an older card with this name is on the screen again, with its label and earlier months). */
    val result: String,
    val month: BillMonthDto,
)

/** The month ("YYYY-MM") a card is removed from. */
@Serializable
data class RemoveBillTypeRequest(val month: String)

/** What a remove changed, to send back with Undo. Months are "YYYY-MM". */
@Serializable
data class BillTypePreviousDto(val startMonth: String? = null, val labelId: String? = null, val labelFrom: String? = null)

/** [previous] is null when the card was already removed from that month. */
@Serializable
data class RemovedBillTypeDto(val month: BillMonthDto, val previous: BillTypePreviousDto? = null)

/** Undo of a remove: the [month] it was removed from and the remove's [previous]. */
@Serializable
data class RestoreBillTypeRequest(val month: String, val previous: BillTypePreviousDto)

/** Suggestions to hide or show again: some [keys], or [all]; exactly one of the two. */
@Serializable
data class BillSuggestionsRequest(val keys: List<String>? = null, val all: Boolean = false)

/**
 * A card's amount for one month. Withholding: what to hold back (it carries to the next month). A bill: what's being
 * paid, until its labeled transaction posts (400 after that).
 */
@Serializable
data class BillAmountUpdate(val amountCents: Long)

/** The month's "Balance before" (null clears it: the month's math is hidden). */
@Serializable
data class BillBalanceUpdate(val balanceBeforeCents: Long? = null)


// ---------- Retirement (typed in by hand; the math is the shared RetirementMath) ----------

/**
 * GET /v1/retirement: the household's assumptions, its 0–2 people (by position) and, with anyone, the [projection]
 * computed on the server (null with nobody), so every client shows the same numbers.
 */
@Serializable
data class RetirementDto(
    val settings: RetirementSettingsDto,
    val people: List<RetirementPersonDto>,
    val projection: RetirementProjectionDto? = null,
    /**
     * The household's shown accounts that can count toward a person's balance (the server's list and labels,
     * design/retirement-balances/plan.md §2.1), retirement ones first. Members get the same list.
     */
    val eligibleAccounts: List<RetirementAccountDto> = emptyList(),
)

/**
 * One account that can count toward retirement. [label] is the server's ("401(k)", "Roth IRA", "Investment" for one
 * [unmarked] as retirement); the row title is "{label} ••{mask}". [balanceCents] as Plaid reports it (positive = money
 * held; may be null or negative). [balanceDate] is Plaid's own time when [balanceAsOf], else when we synced it.
 * [personId]: who it counts for, if anyone. [itemStatus] is its bank's `ConnectionDto.status`.
 */
@Serializable
data class RetirementAccountDto(
    val accountId: String,
    val label: String,
    val mask: String? = null,
    val institutionName: String? = null,
    val unmarked: Boolean = false,
    val balanceCents: Long? = null,
    val balanceDate: String? = null,
    val balanceAsOf: Boolean = false,
    val personId: String? = null,
    val itemStatus: String = "connected",
)

/**
 * Why a linked person's balance isn't syncing (the first linked account with a problem, in this order): `reauth` (its
 * bank needs re-auth), `hidden` (hidden in Accounts), `missing` (Plaid stopped listing it), `no_balance` (Plaid sent
 * none). [accountLabel] is the row title ("401(k) ••3318").
 */
@Serializable
data class RetirementPausedDto(
    val reason: String,
    val accountId: String,
    val itemId: String,
    val institutionName: String? = null,
    val accountLabel: String,
)

/**
 * A person whose links were cleared ([kind] `unlinked`: their bank was unlinked, [name] its name; `moved`: their last
 * account now counts for the other person, [name] its title). Their balance is typed again, at the last synced total.
 * Cleared by a typed save or a new link.
 */
@Serializable
data class RetirementReleasedDto(val at: String, val kind: String, val name: String? = null)

/**
 * PUT / DELETE /v1/retirement/people/{id}/accounts/{accountId}: the whole `/v1/retirement` shape, plus [change] for
 * the snackbar and Undo.
 */
@Serializable
data class RetirementLinkResultDto(
    val settings: RetirementSettingsDto,
    val people: List<RetirementPersonDto>,
    val projection: RetirementProjectionDto? = null,
    val eligibleAccounts: List<RetirementAccountDto> = emptyList(),
    val change: RetirementLinkChangeDto = RetirementLinkChangeDto(),
)

/**
 * [movedFrom]: the person the account counted for before (a move). [releasedPersonId]: a person whose balance is
 * typed in again because this took their last account (the one moved from, or the one unlinked from).
 */
@Serializable
data class RetirementLinkChangeDto(val movedFrom: String? = null, val releasedPersonId: String? = null)

/**
 * The plan at [settings][RetirementDto.settings] as of [asOfMonth] (the user's month, "YYYY-MM"). Monthly incomes are
 * the household's once everyone is drawing; [fullFromMonth] is when that starts. [sumAtStartsCents] adds each person's
 * amount on their own withdrawal month (a sum across dates, not a balance).
 */
@Serializable
data class RetirementProjectionDto(
    val asOfMonth: String,
    val people: List<RetirementPersonProjectionDto>,
    val spendDownMonthly: MonthlyIncomeDto,
    val keepPrincipalMonthly: MonthlyIncomeDto,
    val fullFromMonth: String?,
    val balanceTodayCents: Long,
    val sumAtStartsCents: Long,
    val parts: RetirementPartsDto,
    val chart: RetirementChartDto,
)

@Serializable
data class MonthlyIncomeDto(val beforeTaxCents: Long, val afterTaxCents: Long)

/** Where the money at withdrawals comes from: today's balance, contributions added, growth. */
@Serializable
data class RetirementPartsDto(val todayCents: Long, val addedCents: Long, val growthCents: Long)

/**
 * One person's plan, in the order of [RetirementDto.people]. Years are fractional (the sheet's month math); months are
 * "YYYY-MM". Working: today → [stopMonth]; waiting: → [withdrawalMonth]; drawing: [retirementYears] → [endMonth].
 * [withdrawalStartYear] is the fractional calendar year withdrawals start (the chart's x position).
 */
@Serializable
data class RetirementPersonProjectionDto(
    val personId: String,
    val yearsWorking: Double,
    val yearsWaiting: Double,
    val retirementYears: Int,
    val stopMonth: String,
    val withdrawalMonth: String,
    val endMonth: String,
    val stopAge: Int,
    val withdrawalStartAge: Int,
    val endAge: Int,
    val yearlyContributionCents: Long,
    val atStopWorkCents: Long,
    val atWithdrawalCents: Long,
    val parts: RetirementPartsDto,
    val spendDownYearlyCents: Long,
    val keepPrincipalYearlyCents: Long,
    val withdrawalStartYear: Double,
)

/**
 * The stacked balance-over-time chart (spend-it-down path). [series] holds each person's points (fractional years,
 * straight lines between them); [years] are whole calendar years from today's to [endYear], with [valuesCents]
 * ([person][yearIndex]) and [totalsCents] at each. [stopYears] (null when already stopped) and [withdrawalYears] are
 * the markers, per person.
 */
@Serializable
data class RetirementChartDto(
    val series: List<List<RetirementPointDto>>,
    val years: List<Int>,
    val valuesCents: List<List<Long>>,
    val totalsCents: List<Long>,
    val peakCents: Long,
    val peakMonth: String,
    val endYear: Int,
    val stopYears: List<Double?>,
    val withdrawalYears: List<Double>,
)

@Serializable
data class RetirementPointDto(val year: Double, val balanceCents: Long, val phase: RetirementPhaseDto)

@Serializable
enum class RetirementPhaseDto {
    @SerialName("working") Working,
    @SerialName("waiting") Waiting,
    @SerialName("drawing") Drawing,
}

/** Household-wide, in basis points: returns before (0–1500) and after (0–1200) retirement, flat tax (0–9900). */
@Serializable
data class RetirementSettingsDto(val roiBeforeBp: Int, val roiAfterBp: Int, val taxRateBp: Int)

/** PATCH /v1/retirement/settings: only the fields that change. */
@Serializable
data class UpdateRetirementSettingsRequest(
    val roiBeforeBp: Int? = null,
    val roiAfterBp: Int? = null,
    val taxRateBp: Int? = null,
)

/**
 * One person. Months are "YYYY-MM"; rates are basis points of salary ([matchBp]: of what the person puts in, on
 * contributions up to [matchUpToBp] of salary). [balanceUpdatedAt] is an ISO instant. [contributionKind] is "percent"
 * (puts in [contributionBp] of salary) or "amount" (puts in [contributionMonthlyCents] each month); the other value is
 * kept, so switching back restores it. [matchKind] likewise: "percent" ([matchBp] up to [matchUpToBp]) or "amount"
 * ([matchMonthlyCents] each month, whatever the person puts in; no cap).
 */
@Serializable
data class RetirementPersonDto(
    val id: String,
    /** 0 or 1. */
    val position: Int,
    val name: String,
    val birthMonth: String,
    val salaryCents: Long,
    val contributionBp: Int,
    val matchBp: Int,
    val matchUpToBp: Int,
    val pensionBp: Int,
    val balanceCents: Long,
    val balanceUpdatedAt: String,
    val stopWorkMonth: String,
    val withdrawalAge: Int,
    val retirementYears: Int,
    val contributionKind: String = "percent",
    val contributionMonthlyCents: Long = 0,
    val matchKind: String = "percent",
    val matchMonthlyCents: Long = 0,
    /**
     * `typed`, `linked` (the balance is the sum of [accountIds]' balances, never below 0, dated by the oldest) or
     * `paused` (linked, but [paused] says why one isn't syncing: the newer of the last typed and last synced total).
     * [balanceCents] and [balanceUpdatedAt] are always the value the projection uses.
     */
    val balanceSource: String = "typed",
    /** True when [balanceUpdatedAt] is Plaid's own as-of time ("Balance as of"), false when it's when we synced or typed. */
    val balanceAsOf: Boolean = false,
    val paused: RetirementPausedDto? = null,
    val released: RetirementReleasedDto? = null,
    /** The accounts that count toward this person's balance. */
    val accountIds: List<String> = emptyList(),
    /**
     * Set when [balanceCents] is synced data (linked; paused showing the synced total; typed again at the last synced
     * total until a typed save): the ISO instant it's from. The projection grows it from then to now at the
     * before-retirement return (`RetirementMath.growthYears` / `startBalance`). Null for typed balances (counted as
     * entered today).
     */
    val growsFrom: String? = null,
)

/** POST /v1/retirement/people. A third person is a 400 ("Two people max"). */
@Serializable
data class CreateRetirementPersonRequest(
    val name: String,
    val birthMonth: String,
    val salaryCents: Long,
    val contributionBp: Int = 0,
    val matchBp: Int = 0,
    val matchUpToBp: Int = 0,
    val pensionBp: Int = 0,
    val balanceCents: Long,
    val stopWorkMonth: String,
    val withdrawalAge: Int,
    val retirementYears: Int,
    /** "percent" | "amount". */
    val contributionKind: String = "percent",
    val contributionMonthlyCents: Long = 0,
    /** "percent" | "amount". */
    val matchKind: String = "percent",
    val matchMonthlyCents: Long = 0,
)

/**
 * POST /v1/retirement/preview: the saved plan with [settings] fields and [people] overrides applied, returned with its
 * `projection`. Nothing is saved. A person with an [RetirementPreviewPersonDto.id] overrides that saved person (yours,
 * else 404); one without is someone not added yet (every field required). Saved people not listed stay as saved.
 */
@Serializable
data class RetirementPreviewRequest(
    val settings: UpdateRetirementSettingsRequest? = null,
    val people: List<RetirementPreviewPersonDto> = emptyList(),
)

/** One person in a [RetirementPreviewRequest]: the fields that differ from the saved person (all of them for a new one). */
@Serializable
data class RetirementPreviewPersonDto(
    val id: String? = null,
    val name: String? = null,
    val birthMonth: String? = null,
    val salaryCents: Long? = null,
    val contributionBp: Int? = null,
    val matchBp: Int? = null,
    val matchUpToBp: Int? = null,
    val pensionBp: Int? = null,
    val balanceCents: Long? = null,
    val stopWorkMonth: String? = null,
    val withdrawalAge: Int? = null,
    val retirementYears: Int? = null,
    /** "percent" | "amount". */
    val contributionKind: String? = null,
    val contributionMonthlyCents: Long? = null,
    /** "percent" | "amount". */
    val matchKind: String? = null,
    val matchMonthlyCents: Long? = null,
)

/**
 * PATCH /v1/retirement/people/{id}: only the fields that change. Sending [balanceCents] (even unchanged) stamps
 * balanceUpdatedAt and clears `released`; on a `linked` person it's a 409 `balance_linked`.
 */
@Serializable
data class UpdateRetirementPersonRequest(
    val name: String? = null,
    val birthMonth: String? = null,
    val salaryCents: Long? = null,
    val contributionBp: Int? = null,
    val matchBp: Int? = null,
    val matchUpToBp: Int? = null,
    val pensionBp: Int? = null,
    val balanceCents: Long? = null,
    val stopWorkMonth: String? = null,
    val withdrawalAge: Int? = null,
    val retirementYears: Int? = null,
    /** "percent" | "amount". */
    val contributionKind: String? = null,
    val contributionMonthlyCents: Long? = null,
    /** "percent" | "amount". */
    val matchKind: String? = null,
    val matchMonthlyCents: Long? = null,
)

// ---------- Family ----------

/** GET /v1/family: who shares this data. [role] is the caller's: "owner" or "member". */
@Serializable
data class FamilyDto(
    val role: String,
    val owner: FamilyPersonDto,
    /** Everyone who joined, oldest first. */
    val members: List<FamilyMemberDto>,
    /** Pending (unused, unexpired) invites; always empty for a member. */
    val invites: List<FamilyInviteDto>,
)

@Serializable
data class FamilyPersonDto(
    val id: String,
    val name: String?,
    val email: String?,
    val isYou: Boolean,
)

@Serializable
data class FamilyMemberDto(
    val id: String,
    val name: String?,
    val email: String?,
    val joinedAt: String,
    val isYou: Boolean,
)

@Serializable
data class FamilyInviteDto(
    val id: String,
    val email: String,
    val expiresAt: String,
)

/** POST /v1/family/invites: the invitee's email (only that verified email can use the code). */
@Serializable
data class CreateInviteRequest(val email: String)

/** The new invite. [code] (shown "ABCD-EFGH") is returned only here; [joinUrl] is the QR payload. */
@Serializable
data class CreatedInviteDto(
    val id: String,
    val email: String,
    val code: String,
    val joinUrl: String,
    val expiresAt: String,
)

/** POST /v1/family/join: the code, in any case, with or without the dash. */
@Serializable
data class JoinFamilyRequest(val code: String)

// ---------- Upcoming (design/upcoming-expenses/plan.md §7): recurring series and their next charge

/**
 * GET /v1/upcoming: every listed series as of [today] (the client's `?today=` when it was within 2 days of the server's
 * UTC date, else the server's; YYYY-MM-DD). The server decides every status, section, date bound and total; apps only
 * turn them into words (`UpcomingDisplay`).
 */
@Serializable
data class UpcomingListDto(
    val today: String,
    val horizonDays: Int,
    /** Every expected charge in [today, today + 29] (a weekly series once per week); late and unknown not counted. */
    val totalCents: Long,
    /** Some counted amount varies or some counted date isn't a single date. */
    val totalApprox: Boolean,
    /** In section order (late, next30, later, unknown), by date within a section. */
    val items: List<UpcomingItemDto>,
    /** Merchants hidden with "Not recurring", by name. */
    val dismissed: List<DismissedSeriesDto>,
)

@Serializable
data class UpcomingItemDto(
    /** Opaque (`s_` + 16 characters); stable while the merchant key is. Never parse it. */
    val id: String,
    val merchant: String,
    /** upcoming | late | unknown (`UpcomingStatus`) */
    val status: String,
    /** late | next30 | later | unknown (`UpcomingSection`) */
    val section: String,
    /** One of Overview card's rows (at most 4, at most 1 late). */
    val onCard: Boolean,
    /** weekly | biweekly | monthly | quarterly | yearly (`UpcomingCadence`); null when unknown. */
    val cadence: String?,
    /** Monthly that steps by days ("Every 28 days"); null for calendar monthly and the rest. */
    val stepDays: Int?,
    val expectedOn: String?,
    val earliest: String?,
    val latest: String?,
    /** single | range | around | by | unknown (`UpcomingDateKind`) */
    val dateKind: String,
    /** A late series leaves the list after this date. */
    val dropAfter: String?,
    val usualCents: Long,
    val amountVaries: Boolean,
    /** Lowest and highest of the last 6 posted charges; null before any has posted. */
    val minCents: Long?,
    val maxCents: Long?,
    /** How many posted charges [minCents]..[maxCents] cover (up to 6; fewer for a young series or after a price change). */
    val recentCount: Int,
    val lastChargedOn: String,
    val lastCents: Long,
    val lastPending: Boolean,
    /** detected | labeled (`UpcomingSource`; labeled = a series only because a charge was labeled Recurring by hand) */
    val source: String,
)

@Serializable
data class DismissedSeriesDto(val id: String, val merchant: String)

/** POST /v1/upcoming/{id}/dismiss and /restore. */
@Serializable
data class UpcomingDismissResult(val id: String, val dismissed: Boolean)

// ---------- Notifications (design/push-notifications/events.md §5, delivery.md §4) ----------

/**
 * `GET /v1/notifications/settings` (and the PATCH's answer): the caller's own settings. Times are local wall-clock
 * `"HH:mm"` in 30-minute steps; ranges and defaults are in [com.qualityspend.shared.model.NotificationSettingsRules].
 */
@Serializable
data class NotificationSettingsDto(
    val overBudgetEnabled: Boolean,
    /** The "nearing" warning's percent (50–95, step 5); null = off. */
    val warnPercent: Int?,
    /** Bank re-auth alerts: null for a family member, always (owners only). */
    val reauthEnabled: Boolean?,
    val upcomingEnabled: Boolean,
    val upcomingDaysBefore: Int,
    val upcomingMinCents: Long,
    val upcomingIncludeWeekly: Boolean,
    val upcomingTime: String,
    val reviewDigestEnabled: Boolean,
    val reviewDigestTime: String,
    val quietHoursEnabled: Boolean,
    val quietStart: String,
    val quietEnd: String,
    /** E5 Near credit limit (owner and members; the levels are each account's). */
    val creditLimitEnabled: Boolean = true,
    /** E6 Low balance (owner and members). */
    val lowBalanceEnabled: Boolean = true,
    /** Categories with budget alerts turned off for good. */
    val offCategoryIds: List<String>,
    /** The caller's current month in their time zone ("YYYY-MM"): label mutes with it and send it to unmute. */
    val mutesMonth: String,
    /** Categories muted for [mutesMonth] only. */
    val mutedCategoryIds: List<String>,
    val mutedSeries: List<MutedSeriesDto>,
)

/** An Upcoming series whose reminders are muted; [id] round-trips to `/v1/notifications/muted-series/{id}`. */
@Serializable
data class MutedSeriesDto(val id: String, val merchant: String)

/**
 * `PATCH /v1/notifications/settings`: scalar fields only; null leaves a field as it is. [clearWarnPercent] turns the
 * warning off. A member sending [reauthEnabled] gets 403 `owner_only`.
 */
@Serializable
data class NotificationSettingsUpdate(
    val overBudgetEnabled: Boolean? = null,
    val warnPercent: Int? = null,
    val clearWarnPercent: Boolean = false,
    val reauthEnabled: Boolean? = null,
    val upcomingEnabled: Boolean? = null,
    val upcomingDaysBefore: Int? = null,
    val upcomingMinCents: Long? = null,
    val upcomingIncludeWeekly: Boolean? = null,
    val upcomingTime: String? = null,
    val reviewDigestEnabled: Boolean? = null,
    val reviewDigestTime: String? = null,
    val quietHoursEnabled: Boolean? = null,
    val quietStart: String? = null,
    val quietEnd: String? = null,
    val creditLimitEnabled: Boolean? = null,
    val lowBalanceEnabled: Boolean? = null,
)

/** `POST /v1/devices/push-token`: this device's FCM registration token (1–4096 characters). Never returned. */
@Serializable
data class PushTokenRequest(val token: String)
