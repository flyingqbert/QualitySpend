package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertMath
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.Money

/** Text for one account's balance row, so Android and iOS say exactly the same thing. */
data class AccountBalanceDisplay(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    /** "Credit card", "Checking" */
    val typeLabel: String,
    /** "$412.38" (credit: the amount owed); null when the bank hasn't reported a balance. */
    val balanceText: String?,
    /**
     * Credit: "$4,587.62 available of $5,000.00" or "Over limit by $12.00". Depository: "$2,134.07 available"
     * when it differs from the balance, or "$434.07 free to spend" when money is set aside in savings goals.
     * "Balance not reported yet" without a balance.
     */
    val detailText: String?,
    /** Credit line with a limit: share of the limit used, 0..1 (capped); null otherwise (no bar). */
    val creditUsed: Float?,
    val overLimit: Boolean,
    /** TalkBack / VoiceOver: "BCU Visa Signature ••4417, credit card, $412.38 owed, $4,587.62 available of $5,000.00". */
    val accessibilityLabel: String,
    /** "Count in Overview & budgets" is off: the row says "Not in Overview". */
    val notInOverview: Boolean = false,
    /** "$1,700.00 set aside" when savings goals hold money in this account; null otherwise. */
    val setAsideText: String? = null,
    /** Free to spend is below $0 ([detailText] "−$120.00 free to spend"): warning style, with the warning icon. */
    val freeOver: Boolean = false,
)

/** "Credit card", "Checking", "HSA", "Student loan": Plaid's subtype (or type), sentence case. */
val Account.typeLabel: String get() {
    val raw = (subtype ?: type).lowercase()
    SPECIAL_TYPE_LABELS[raw]?.let { return it }
    val label = raw.replaceFirstChar { it.uppercase() }
    return if (type == "loan" && subtype != null && "loan" !in raw && raw != "mortgage" && raw != "home equity") "$label loan" else label
}

private val SPECIAL_TYPE_LABELS = mapOf(
    "hsa" to "HSA", "ira" to "IRA", "roth" to "Roth IRA", "401k" to "401(k)", "403b" to "403(b)", "cd" to "CD",
    "529" to "529 plan", "ebt" to "EBT", "paypal" to "PayPal",
)

/**
 * [setAside]: what savings goals hold in this account (`setAsideIn(goals)` for a live number). [visibility] Hidden
 * (Hide balances) masks every amount ("$••••", spoken "hidden") but keeps the words, the credit-used bar and the
 * over-limit / below-$0 warnings.
 */
fun Account.balanceDisplay(setAside: Money = this.setAside, visibility: AmountVisibility): AccountBalanceDisplay {
    val v = visibility
    val balance = balance
    val free = if (setAside.cents > 0) freeToSpend(setAside) else null
    var over = false
    var used: Float? = null
    var spokenDetail: String? = null
    val detail: String? = when {
        balance == null -> "Balance not reported yet"
        isCreditLine -> {
            val limit = effectiveCreditLimit
            // The balance alert's own math (BalanceAlertMath): a typed-in limit wins; BCU's "available" 0 with no limit
            // is "not reported", not $0 left. So the row and the Near-limit alert can't disagree.
            val left = BalanceAlertMath.creditLeftCents(balance.cents, available?.cents, creditLimit?.cents, manualCreditLimit?.cents)?.let(::Money)
            if (limit != null && limit.cents > 0) used = (balance.cents.toFloat() / limit.cents).coerceIn(0f, 1f)
            when {
                left == null -> null
                left.cents < 0 -> {
                    over = true; used = 1f
                    spokenDetail = "over limit by ${v.spoken { left.abs.format() }}"
                    "Over limit by ${v.text { left.abs.format() }}"
                }
                limit != null -> "${v.text { left.format() }} available of ${v.text { limit.format() }}"
                else -> "${v.text { left.format() }} available"
            }
        }
        // Money set aside on paper: what's left to spend replaces "available" (it's worked out from it).
        free != null -> "${v.text { free.formatSigned() }} free to spend"
        // Only bank accounts have an "available" that means something (balance minus pending). A loan's is 0.
        type == "depository" -> available?.takeIf { it != balance }?.let { "${v.text { it.format() }} available" }
        else -> null
    }
    val amount = balance?.let { b -> v.text { b.format() } }
    val spokenAmount = balance?.let { b -> v.spoken { b.format() } }
    val setAsideText = setAside.takeIf { it.cents > 0 }?.let { "${v.text { it.format() }} set aside" }
    val spoken = listOfNotNull(
        displayName,
        typeLabel.lowercase(),
        spokenAmount?.let { if (balanceIsOwed && !v.isHidden) "$it owed" else "balance $it" },
        setAside.takeIf { it.cents > 0 }?.let { "${v.spoken { it.format() }} set aside" },
        when {
            free != null && free.isNegative -> overSetAsideText(free, v).let { if (v.isHidden) it.lowercase() else it }
            // Hidden: "available hidden", "free to spend hidden" (the words first, so it reads as a sentence).
            v.isHidden && detail != null && balance != null -> spokenDetail ?: when {
                free != null -> "free to spend ${HiddenAmounts.SPOKEN}"
                else -> "available ${HiddenAmounts.SPOKEN}"
            }
            else -> detail
        },
        if (!inOverview) "not counted in Overview" else null,
    ).joinToString(", ")
    return AccountBalanceDisplay(
        id, displayName, typeLabel, amount, detail, used, over, spoken, notInOverview = !inOverview,
        setAsideText = setAsideText,
        freeOver = free?.isNegative == true,
    )
}


/**
 * The "Accounts in QualitySpend" groups, in screen order. [key] is what a device stores to remember a collapsed group
 * ([AccountsDisplay.COLLAPSED_GROUPS_PREF_KEY]); [title] is the group's heading.
 */
enum class AccountGroup(val key: String, val title: String) {
    CardsAndLoans("cards_loans", "Cards and loans"),
    CheckingAndSavings("checking_savings", "Checking and savings"),
    Plans529("529_plans", "529 plans"),
    Retirement("retirement", "Retirement"),
    Other("other", "Other"),
}

/**
 * Credit cards and loans; checking, savings and other plain bank accounts; 529 plans; retirement accounts (an
 * investment account Plaid marks 401(k), IRA, pension…: [RETIREMENT_ACCOUNT_SUBTYPES]); everything else (HSA, brokerage).
 */
val Account.group: AccountGroup get() {
    val sub = subtype?.lowercase()
    return when {
        type == "credit" || type == "loan" -> AccountGroup.CardsAndLoans
        type == "depository" && (sub == null || sub in BANK_SUBTYPES) -> AccountGroup.CheckingAndSavings
        sub == "529" -> AccountGroup.Plans529
        (type == "investment" || type == "brokerage") && sub in RETIREMENT_ACCOUNT_SUBTYPES -> AccountGroup.Retirement
        else -> AccountGroup.Other
    }
}

private val BANK_SUBTYPES = setOf("checking", "savings", "money market", "cd", "cash management")

/** Plaid investment subtypes that are retirement accounts: the backend's `RETIREMENT_SUBTYPES` (Visibility.kt) keys. */
val RETIREMENT_ACCOUNT_SUBTYPES: Set<String> = setOf(
    "401a", "401k", "403b", "457b", "roth 401k", "thrift savings plan", "profit sharing plan", "ira", "roth", "sep ira",
    "simple ira", "sarsep", "keogh", "pension", "retirement",
)

/** One group of rows: its heading, its count ("2 accounts", beside the heading) and its rows in their incoming order. */
data class AccountGroupSection<T>(val group: AccountGroup, val countText: String, val items: List<T>)

/**
 * [items] grouped by [Account.group] in [AccountGroup] order, empty groups left out. Null when they all fall in one
 * group: the list shows as it always has, without headings.
 */
fun <T> accountGroups(items: List<T>, account: (T) -> Account): List<AccountGroupSection<T>>? {
    val byGroup = items.groupBy { account(it).group }
    if (byGroup.size <= 1) return null
    return AccountGroup.entries.mapNotNull { g -> byGroup[g]?.let { AccountGroupSection(g, AccountsDisplay.groupCount(it.size), it) } }
}

/** How many accounts across every connection are shown in QualitySpend (the last one can't be turned off). */
fun List<Connection>.shownAccountCount(): Int = sumOf { c -> c.accounts.count { it.shown } }
