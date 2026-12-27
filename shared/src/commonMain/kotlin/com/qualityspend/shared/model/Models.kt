package com.qualityspend.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Instant

/** How a transaction got its category; [wire] is the API and database value (`category_source`). */
enum class CategorySource(val wire: String) {
    Plaid("plaid"), Rule("rule"), Manual("manual"), None("none");
    companion object { fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: None }
}

data class Split(val categoryId: String, val amount: Money)

data class Transaction(
    val id: String,
    val accountId: String,
    val date: LocalDate,
    val merchant: String,
    val amount: Money,
    val pending: Boolean,
    /** Null means Uncategorized. */
    val categoryId: String?,
    val categorySource: CategorySource,
    val plaidCategory: String?,
    /** Card payment, transfer or income: left out of budgets. */
    val excluded: Boolean,
    val needsReview: Boolean,
    val note: String?,
    val labelIds: List<String>,
    val splits: List<Split>,
    /** Paid from a savings goal: left out of budgets and Overview spending in full. */
    val paidFromGoal: PaidFromGoal? = null,
    /** Place within its day in the bank's list (lower = nearer the top); 0 from an older server. */
    val bankOrder: Long = 0,
) {
    val isSplit: Boolean get() = splits.isNotEmpty()

    /**
     * Counts in budgets and Overview's spending totals (with the account rules): not paid from savings. Same rule as
     * the server's SPENDING_TRANSACTIONS.
     */
    val countsInSpending: Boolean get() = paidFromGoal == null

    /** Spending (not income, a refund, a card payment or a transfer) can be paid from savings. Same rule as the server. */
    val canPayFromSavings: Boolean get() = amount.cents > 0 && !excluded
    val isUncategorized: Boolean get() = categoryId == null && !isSplit && !excluded

    /**
     * An "Always categorize [merchant]" rule (Merchant is, applied to past) files this one and takes it out of
     * Needs review: same merchant (the server compares trimmed, ignoring case), unless its category was picked by
     * hand (rules never overwrite those).
     */
    fun filedByMerchantRule(merchant: String): Boolean =
        categorySource != CategorySource.Manual && this.merchant.trim().equals(merchant.trim(), ignoreCase = true)

    /**
     * The one-tap "confirm" suggestion on a needs-review row: the category the bank data or a rule
     * picked. Null when the person already chose (manual) or nothing matched.
     */
    val suggestedCategoryId: String?
        get() = categoryId?.takeIf { categorySource == CategorySource.Plaid || categorySource == CategorySource.Rule }
}

/**
 * A purchase paid from a savings goal: [amount] is what the goal's ledger gave (at most what it had saved;
 * the purchase leaves budgets in full either way). [entryId] is that ledger line; it starts with
 * [SavingsEntry.PENDING_PREFIX] while the payment is still being saved (optimistic).
 */
data class PaidFromGoal(val goalId: String, val goalName: String, val entryId: String, val amount: Money) {
    val isPending: Boolean get() = entryId.startsWith(SavingsEntry.PENDING_PREFIX)
}

data class Category(
    val id: String,
    val name: String,
    val position: Int,
    /** Null means "No budget (track only)". */
    val monthlyBudget: Money?,
    val rollover: Boolean,
    val archived: Boolean,
) {
    companion object {
        /** Filter value and picker id for "Uncategorized". */
        const val UNCATEGORIZED_ID = "uncategorized"
        const val UNCATEGORIZED_NAME = "Uncategorized"
    }
}

data class Label(val id: String, val name: String)

enum class RuleField(val wire: String, val label: String) {
    Merchant("merchant", "Merchant"), Amount("amount", "Amount"), Account("account", "Account"),
    PlaidCategory("plaid_category", "Bank category");
    companion object {
        fun parse(s: String) = parseOrNull(s) ?: Merchant
        fun parseOrNull(s: String) = entries.firstOrNull { it.wire == s }
    }
}

enum class RuleOp(val wire: String, val label: String) {
    Contains("contains", "contains"), Is("is", "is"), StartsWith("starts_with", "starts with"),
    GreaterThan("gt", "is more than"), LessThan("lt", "is less than");
    companion object {
        fun parse(s: String) = parseOrNull(s) ?: Contains
        fun parseOrNull(s: String) = entries.firstOrNull { it.wire == s }
    }
}

data class Rule(
    val id: String,
    val field: RuleField,
    val op: RuleOp,
    /** For amount rules a dollar value like "50.00". */
    val value: String,
    val categoryId: String?,
    val labelIds: List<String>,
    val position: Int,
    val enabled: Boolean,
) {
    /** `Merchant contains “Holiday”`, `Amount is more than $50`. */
    fun conditionText(): String {
        val v = if (field == RuleField.Amount) (Money.parse(value)?.formatShort() ?: value) else "“$value”"
        return "${field.label} ${op.label} $v"
    }

    /**
     * Like [conditionText], but an account rule names the account it matches: `Account is BCU Visa Signature ••4417`.
     * (The server matches an account rule's value against the account's name or mask, e.g. "4417".)
     */
    fun conditionText(accounts: List<Account>): String {
        if (field != RuleField.Account) return conditionText()
        val match = accounts.firstOrNull { a ->
            a.id == value || a.mask.equals(value, ignoreCase = true) || a.name.equals(value, ignoreCase = true)
        }
        return if (match != null && op == RuleOp.Is) "${field.label} is ${match.displayName}" else conditionText()
    }

    fun toDraft() = RuleDraft(field, op, value, categoryId, labelIds, enabled)
}

data class RuleDraft(
    val field: RuleField,
    val op: RuleOp,
    val value: String,
    val categoryId: String? = null,
    val labelIds: List<String> = emptyList(),
    val enabled: Boolean = true,
) {
    companion object {
        /** "Account is …": the value is the account's mask (or name), which is what the server matches on — never its id. */
        fun forAccount(account: Account, categoryId: String? = null, labelIds: List<String> = emptyList()) =
            RuleDraft(RuleField.Account, RuleOp.Is, account.mask ?: account.name, categoryId, labelIds)
    }
}

data class ApplyResult(val matched: Int, val updated: Int)
data class RuleSaved(val rule: Rule, val applied: ApplyResult?)

/** The two states the apps show; [wire] is the API value. The server maps Plaid's item states onto these. */
enum class ConnectionStatus(val wire: String) {
    Connected("connected"), NeedsReauth("needs_reauth");
    companion object { fun parse(s: String) = if (s == NeedsReauth.wire) NeedsReauth else Connected }
}

data class Account(
    val id: String,
    val name: String,
    val mask: String?,
    val type: String,
    val subtype: String?,
    /** "Show in QualitySpend". Off: still syncs, but its transactions are left out everywhere. */
    val shown: Boolean = true,
    /** Plaid's balance (refreshed on every sync); null when the bank doesn't report one. Credit: amount owed. */
    val balance: Money? = null,
    /** Credit: credit left. Depository: balance minus pending. */
    val available: Money? = null,
    /** Credit only, as the bank reports it (many credit unions don't). */
    val creditLimit: Money? = null,
    /** A credit limit the person typed in; wins over [creditLimit]. */
    val manualCreditLimit: Money? = null,
    /** "Count in Overview & budgets": off = its transactions are in Transactions only. */
    val inOverview: Boolean = true,
    /** "Pending charges come in reversed": the server flips this card's pending amounts as they sync. */
    val pendingReversed: Boolean = false,
    /** Set aside on paper in this account's savings goals (server's sum; see `setAsideIn` for a live one). */
    val setAside: Money = Money.ZERO,
    /** The server's Free to spend (null from an older server or the fakes); see `spendable` / `freeToSpend`. */
    val freeToSpendFigures: FreeToSpendFigures? = null,
    /** 529 accounts: the saved projection inputs; null until set up. */
    val plan529: Plan529? = null,
    /**
     * Near-limit alert (cards and credit lines): fires when a sync brings the credit left to or below this many cents;
     * null = off (or not set yet: no limit). The household's, set by the owner (custom-amounts.md §2.2).
     */
    val creditAlertLeftCents: Long? = null,
    /** Low balance alert level (checking and savings) in cents; null = Off. */
    val lowBalanceCents: Long? = null,
) {
    /** [freeToSpendFigures] while this account still has the numbers they were worked out from. */
    internal val serverFreeToSpend: FreeToSpendFigures?
        get() = freeToSpendFigures?.takeIf { it.type == type && it.balance == balance && it.available == available && it.setAside == setAside }

    /** The limit to show: the typed-in one, else the bank's. */
    val effectiveCreditLimit: Money? get() = manualCreditLimit ?: creditLimit
    /** A card or a credit line (e.g. a HELOC, which Plaid types as a loan with a limit): show what's left. */
    val isCreditLine: Boolean get() = type == "credit" || (type == "loan" && effectiveCreditLimit != null)
    /** Cards and credit lines can take a typed-in limit; loans and bank accounts can't. */
    val canSetCreditLimit: Boolean get() = type == "credit" || (type == "loan" && creditLimit != null)
    /** The balance is money owed (cards and loans). */
    val balanceIsOwed: Boolean get() = type == "credit" || type == "loan"

    /**
     * A savings goal can keep its money here: a checking or savings account that's shown in QualitySpend.
     * The server's contribution job uses the same rule (`canHoldGoalSql`), so both agree on which goals are paused.
     */
    val canHoldGoal: Boolean get() = shown && type == "depository"

    /** "BCU Visa Signature ••4417". */
    val displayName: String get() = if (mask.isNullOrEmpty()) name else "$name ••$mask"
}

data class Connection(
    val id: String,
    val institutionName: String?,
    val status: ConnectionStatus,
    val lastSyncedAt: Instant?,
    /** True until the first full history sync arrives ("Syncing history…"). */
    val historyPending: Boolean,
    val accounts: List<Account>,
    /** The bank's logo, relative to the API base (versioned); null = no logo (the generic bank icon). */
    val logoUrl: String? = null,
    /** Plaid's brand color (`#RRGGBB`); only ever set with [logoUrl]. */
    val brandColor: String? = null,
    /** When Plaid last pulled this bank's transactions ("updated 3 hours ago"); null until the server has read it. */
    val bankCheckedAt: Instant? = null,
)

/** [refreshing]: the server also asked the bank to check now; what it finds arrives in a few minutes. */
data class SyncResult(val added: Int, val modified: Int, val removed: Int, val refreshing: Boolean = false)

/**
 * The signed-in person ([userId]; in a family, not the data owner). [role]: whose data this is; a member sees and
 * edits [familyOwnerName]'s data (null for an owner). Gate screens with `role.capabilities`, never on the role itself.
 */
data class Me(
    val userId: String,
    val email: String?,
    val displayName: String?,
    val deviceId: String,
    val role: FamilyRole = FamilyRole.Owner,
    val familyOwnerName: String? = null,
    /**
     * The guides this person has seen ([GUIDE_BILLS], [GUIDE_WELCOME], [GUIDE_WELCOME_WEB]); null from an older server:
     * don't show any by itself. Unknown strings (a newer server's) are ignored.
     */
    val seenGuides: List<String>? = null,
) {
    companion object {
        /** The walkthrough "How to use Bills". */
        const val GUIDE_BILLS = "bills"

        /** "Getting started" on Android and iOS (design/onboarding/plan.md). Covers the web too. */
        const val GUIDE_WELCOME = "welcome"

        /** "Getting started" on the web (four pages, no alerts page). Never covers the phones. */
        const val GUIDE_WELCOME_WEB = "welcome_web"
    }
}

data class Device(
    val id: String,
    val displayName: String,
    /** "android" | "ios" | "web" */
    val platform: String,
    val lastActiveAt: Instant,
    val current: Boolean,
)

data class BudgetLine(
    val categoryId: String,
    val categoryName: String,
    /** Null means "No budget (track only)". */
    val budget: Money?,
    val carryIn: Money,
    val spent: Money,
    /** budget + carry-in − spent; negative is over budget. Null without a budget. */
    val remaining: Money?,
    val rollover: Boolean,
    /** Chart color 0..5 (most spending over the last 12 months, same in every month); null = the gray "Other". */
    val colorSlot: Int? = null,
    /** The server's status and percent (null from an older server or the fakes); see `display()`. */
    val figures: BudgetLineFigures? = null,
) {
    /** [figures] while this line still has the numbers they were worked out from. */
    internal val serverFigures: BudgetLineFigures?
        get() = figures?.takeIf { it.budget == budget && it.carryIn == carryIn && it.spent == spent && it.remaining == remaining }
}

data class BudgetMonth(
    val month: YearMonth,
    val lines: List<BudgetLine>,
    val totalBudget: Money,
    /** Everything spent this month, including no-budget categories and Uncategorized. */
    val totalSpent: Money,
    val uncategorized: Money,
    /** The server's month totals (null from an older server or the fakes); see `summary()`. */
    val figures: BudgetMonthFigures? = null,
) {
    /** [figures] while this month still has the lines and total they were worked out from. */
    internal val serverFigures: BudgetMonthFigures?
        get() = figures?.takeIf { it.totalBudget == totalBudget && it.lines == lines }

    /** Spent in categories that have a budget ("$2,184.37 of $2,800"): the server's, else worked out here. */
    val spentInBudgeted: Money get() = serverFigures?.spentInBudgeted ?: localSpentInBudgeted
    internal val localSpentInBudgeted: Money get() = lines.filter { it.budget != null }.map { it.spent }.sum()
    val budgetedLines: List<BudgetLine> get() = lines.filter { it.budget != null }
}

/** Running spending totals in cents by day, index 0 = the 1st (see `SpendingDaysDto`). */
data class SpendingDays(
    /** The month shown, through today. */
    val totals: List<Long>,
    /** The whole month before; empty when nothing was spent in it. */
    val previousTotals: List<Long>,
)

/** One calendar year of spending (Year in review); see `SpendingYearDto`. */
data class SpendingYear(
    val year: Int,
    /** January to December; each total equals Overview's for that month. */
    val months: List<SpendingMonth>,
    val total: Money,
    /** The first year with spending: there's nothing to show before it. */
    val firstYear: Int,
)

data class SpendingMonth(val month: YearMonth, val total: Money)

data class Overview(
    val month: YearMonth,
    val budget: BudgetMonth,
    val needsReviewCount: Int,
    val uncategorizedCount: Int,
    val reviewPreview: List<Transaction>,
    val connections: List<Connection>,
    /** The Saving card: the goals that hold money, from the same call. */
    val goalsSummary: GoalsSummary = GoalsSummary(),
    /** Needs review on accounts not counted in Overview, any month (see `OverviewDto.needsReviewElsewhereCount`). */
    val needsReviewElsewhereCount: Int = 0,
    /** The Spent card's graph; null from an older server. */
    val spendingDays: SpendingDays? = null,
) {
    /**
     * The Saving card's goals: [live] (the goals repository, once something loaded it, so edits show at once) or else
     * the server's [goalsSummary]; only goals that hold money, display order.
     */
    fun savingGoals(live: List<SavingsGoal>?): List<SavingsGoal> =
        (live ?: goalsSummary.goals).filter { it.status.holdsMoney }.sortedBy { it.position }

    /**
     * The Saving card's goals and totals: the server's [goalsSummary] as sent, or, once the goals repository loaded
     * ([live], which moves optimistically), the same totals recomputed on device by [GoalsSummary.of].
     */
    fun savingSummary(live: List<SavingsGoal>?): GoalsSummary =
        if (live == null) goalsSummary.copy(goals = savingGoals(null)) else GoalsSummary.of(savingGoals(live))
}

/**
 * What `/v1/overview` says about savings goals: the ones holding money (active or reached), display order, and the
 * server's totals over them ([count], [totalSaved], [totalGoal]).
 */
data class GoalsSummary(
    val goals: List<SavingsGoal> = emptyList(),
    val count: Int = 0,
    val totalSaved: Money = Money(0),
    val totalGoal: Money = Money(0),
) {
    companion object {
        /** The server's totals, recomputed on device for optimistic edits (and fakes): only goals that hold money. */
        fun of(goals: List<SavingsGoal>): GoalsSummary {
            val holding = goals.filter { it.status.holdsMoney }
            return GoalsSummary(
                goals = holding,
                count = holding.size,
                totalSaved = Money(holding.sumOf { it.saved.cents }),
                totalGoal = Money(holding.sumOf { it.goal.cents }),
            )
        }
    }
}

data class ReviewQueue(val items: List<Transaction> = emptyList(), val loading: Boolean = false, val error: com.qualityspend.shared.core.AppError? = null) {
    val count: Int get() = items.size
}

/**
 * The category whose name [name] collides with (same name ignoring case and surrounding spaces), other than
 * [exceptId]. The server enforces the same rule; clients check first so the error shows without a round trip.
 */
fun List<Category>.nameClash(name: String, exceptId: String? = null): Category? {
    val n = name.trim()
    return firstOrNull { it.id != exceptId && it.name.equals(n, ignoreCase = true) }
}
