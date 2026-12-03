package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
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

/** [setAside]: what savings goals hold in this account (`setAsideIn(goals)` for a live number). */
fun Account.balanceDisplay(setAside: Money = this.setAside): AccountBalanceDisplay {
    val balance = balance
    val free = if (setAside.cents > 0) freeToSpend(setAside) else null
    var over = false
    var used: Float? = null
    val detail: String? = when {
        balance == null -> "Balance not reported yet"
        isCreditLine -> {
            val limit = effectiveCreditLimit
            // Some banks (BCU) send "available" as 0 with no limit: that's "not reported", not $0 left.
            val reported = available?.takeUnless { it.cents == 0L && creditLimit == null }
            // A typed-in limit is the person's own number: work out what's left from it.
            val left = if (manualCreditLimit != null) manualCreditLimit - balance else reported ?: limit?.let { it - balance }
            if (limit != null && limit.cents > 0) used = (balance.cents.toFloat() / limit.cents).coerceIn(0f, 1f)
            when {
                left == null -> null
                left.cents < 0 -> { over = true; used = 1f; "Over limit by ${left.abs.format()}" }
                limit != null -> "${left.format()} available of ${limit.format()}"
                else -> "${left.format()} available"
            }
        }
        // Money set aside on paper: what's left to spend replaces "available" (it's worked out from it).
        free != null -> "${free.formatSigned()} free to spend"
        // Only bank accounts have an "available" that means something (balance minus pending). A loan's is 0.
        type == "depository" -> available?.takeIf { it != balance }?.let { "${it.format()} available" }
        else -> null
    }
    val amount = balance?.format()
    val spoken = listOfNotNull(
        displayName,
        typeLabel.lowercase(),
        amount?.let { if (balanceIsOwed) "$it owed" else "balance $it" },
        setAside.takeIf { it.cents > 0 }?.let { "${it.format()} set aside" },
        if (free != null && free.isNegative) overSetAsideText(free) else detail,
        if (!inOverview) "not counted in Overview" else null,
    ).joinToString(", ")
    return AccountBalanceDisplay(
        id, displayName, typeLabel, amount, detail, used, over, spoken, notInOverview = !inOverview,
        setAsideText = setAside.takeIf { it.cents > 0 }?.let { "${it.format()} set aside" },
        freeOver = free?.isNegative == true,
    )
}


/** How many accounts across every connection are shown in QualitySpend (the last one can't be turned off). */
fun List<Connection>.shownAccountCount(): Int = sumOf { c -> c.accounts.count { it.shown } }
