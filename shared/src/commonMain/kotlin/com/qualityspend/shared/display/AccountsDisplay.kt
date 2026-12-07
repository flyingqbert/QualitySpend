package com.qualityspend.shared.display

/**
 * The Accounts screen's sentences that carry a name, a count or a state (Android, web Accounts, and iOS when it lands):
 * the "Accounts in QualitySpend" summary, Sync now's and Manage's accessible names, the Manage Plaid accounts switches,
 * an account row's type line, the credit limit helper, and Plaid Link's and Sync now's results. The cards' own lines are
 * [connectionTitle], [connectionSourceText], [connectionDetail] and [balanceDisplay]; the breakdown is [setAsideBreakdown].
 *
 * Android builds the Kotlin-side labels from here (`AccountsUiState`). Intentional exception (as [OverviewDisplay]): the
 * lines Android shows from its localizable resources (`strings_accounts.xml` `accounts_fixed`, `accounts_linked`,
 * `accounts_not_in_overview`, `accounts_credit_used`, `accounts_credit_limit_bank`, `accounts_fix_connection_for`;
 * `strings_common.xml` `common_sync_fix`) say the same words, so changing that wording means editing both places.
 */
object AccountsDisplay {
    /** After Fix (Plaid Link update mode, then `reauth-complete`). */
    const val FIXED = "Connection fixed. Syncing resumes on every device."

    /** Sync now answered `needs_reauth`: the card switches to Fix. */
    const val SYNC_FIX = "Fix the bank connection to sync again."

    /** A typed credit limit that isn't more than $0. */
    const val LIMIT_INVALID = "Enter a limit like 5,000"

    /** Why the last shown account's switch is locked (replaces "on" for screen readers). */
    const val LAST_ACCOUNT_LOCKED = "On. Can't turn off: at least one account must stay in QualitySpend"

    /** After a new link: "Linked Baxter Credit Union. Transactions appear …"; "your bank" when Link didn't name it. */
    fun linked(institutionName: String?): String =
        "Linked ${institutionName ?: "your bank"}. Transactions appear here and on your other devices within a few minutes."

    /** "4 of 9 accounts active", "1 of 1 account active". */
    fun activeSummary(active: Int, total: Int): String = "$active of $total ${if (total == 1) "account" else "accounts"} active"

    /** A group heading's count: "1 account", "2 accounts". */
    fun groupCount(n: Int): String = "$n ${if (n == 1) "account" else "accounts"}"

    /** The per-device setting holding the collapsed groups' [AccountGroup.key]s (none stored = every group open). */
    const val COLLAPSED_GROUPS_PREF_KEY = "accounts_collapsed_groups"

    /** Manage's accessible name: "Manage Plaid accounts, 4 of 9 active". */
    fun manageLabel(active: Int, total: Int): String = "Manage Plaid accounts, $active of $total active"

    /** Sync now's accessible name: "Sync now: check BCU Visa Signature ••4417 for new transactions". */
    fun syncLabel(connectionTitle: String): String = "Sync now: check $connectionTitle for new transactions"

    /** Fix's accessible name: "Fix connection for Checking ••0000". */
    fun fixLabel(connectionTitle: String): String = "Fix connection for $connectionTitle"

    /** A Manage Plaid accounts switch's accessible name: "Show BCU Visa Signature ••4417 in QualitySpend". */
    fun showLabel(accountTitle: String): String = "Show $accountTitle in QualitySpend"

    /** An account row's type line when it isn't counted on Overview: "Credit card · Not in Overview". */
    fun notInOverview(typeLabel: String): String = "$typeLabel · Not in Overview"

    /** The credit-used bar's name: "BCU Visa Signature ••4417 credit used". */
    fun creditUsedLabel(accountTitle: String): String = "$accountTitle credit used"

    /** Under the credit limit field: what the bank reports ("$5,000.00"), or that it reports none (null). */
    fun creditLimitHelp(bankLimit: String?): String =
        if (bankLimit != null) "Your bank reports $bankLimit. Enter a different limit to use yours instead."
        else "Your bank doesn't report a limit. Enter it to see how much credit is left."
}
