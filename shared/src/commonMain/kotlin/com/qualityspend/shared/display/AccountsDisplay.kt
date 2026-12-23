package com.qualityspend.shared.display

import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import kotlin.time.Instant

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
    /**
     * The last line of Accounts: "Version 0.1.0 (292)". [build]: the build number (the commit count, as Play and
     * TestFlight see it; the web's commit sha). Blank or missing: "Version 0.1.0".
     */
    fun versionText(versionName: String, build: String?): String =
        if (build.isNullOrBlank()) "Version $versionName" else "Version $versionName ($build)"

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

    /** The summary header's title: "2 banks connected", "3 banks connected". */
    fun banksTitle(n: Int): String = "$n ${if (n == 1) "bank" else "banks"} connected"

    /** The summary's status when [k] of [n] banks need re-auth: "1 of 3 needs attention", "2 of 3 need attention". */
    fun banksAttention(k: Int, n: Int): String = "$k of $n ${if (k == 1) "needs" else "need"} attention"

    /**
     * The bank's logo tile (design/bank-logos/plan.md §2.2, §7), the one place the tile color is worked out: null when
     * the server has no logo ([Connection.logoUrl] null: the generic bank icon), else the logo's URL (relative to the
     * API base, versioned) on an opaque plate of [Connection.brandColor] at 12% over white, the same in light and dark
     * themes. Each channel is `round(255 + 0.12 × (c − 255))`. No (or malformed) brand color: a white plate with a
     * hairline; a near-white plate (every channel ≥ 0xF8) gets the hairline too. Web's `bankLogo` (display/accounts.ts, golden-tested) is the same rule.
     */
    fun bankLogo(c: Connection): BankLogoModel? {
        val url = c.logoUrl ?: return null
        val rgb = c.brandColor?.takeIf { BRAND_COLOR.matches(it) }?.substring(1)?.toLong(16)
            ?: return BankLogoModel(url, tileArgb = 0xFFFFFFFF, hairline = true)
        fun tint(shift: Int): Long {
            val d = 255 - ((rgb shr shift) and 0xFF)
            // 255 − 0.12·d rounded; 12·d/100 is never exactly x.5, so integer half-up rounding is exact.
            return (255 - (12 * d + 50) / 100) shl shift
        }
        val tile = tint(16) or tint(8) or tint(0)
        // A near-white plate (every channel ≥ 0xF8) would vanish on a white surface: it gets the hairline too.
        val nearWhite = listOf(16, 8, 0).all { ((tile shr it) and 0xFF) >= NEAR_WHITE }
        return BankLogoModel(url, tileArgb = 0xFF000000 or tile, hairline = nearWhite)
    }

    private val BRAND_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

    /** A plate channel at or above this is near-white (see [bankLogo]). */
    private const val NEAR_WHITE = 0xF8L

    /** The banks card's button that syncs every Connected bank in one tap (same as pull to refresh). */
    const val SYNC_ALL = "Sync all banks"
    const val SYNC_ALL_LOADING = "Syncing all banks…"

    /** The summary's status when no bank needs re-auth (the single bank's "Connected" label). */
    const val BANKS_CONNECTED = "Connected"

    /**
     * Overview's account card and Accounts' Banks section with 2+ connections: one summary that expands to the
     * per-bank rows. Null for 0 or 1 connection (those screens stay as they are). [connections] in any order (sorted
     * here with [sortConnections]); [syncing]: Accounts passes any bank (or pull to refresh) syncing, Overview always false.
     *
     * - [BanksSummary.status]: "k of n need(s) attention" when any bank needs re-auth, else "Connected".
     * - [BanksSummary.detail], first match wins: [syncing] → "syncing…"; then among Connected banks only (re-auth
     *   banks are ignored): any history pending → "syncing history…"; any never synced → "not synced yet"; else the
     *   every bank's Plaid check known → the oldest, "updated 3 hours ago"; else the oldest sync, "synced 3 hours ago";
     *   no Connected banks → null.
     * - [BanksSummary.pinned]: the re-auth banks in order, each with its Fix name; [BanksSummary.showFix] =
     *   [canManageBanks]; a member's [BanksSummary.ownerNoteCount] = pinned.size (picks "it" or "them").
     * - [BanksSummary.showSyncAll]: any bank is Connected ([SYNC_ALL] under the header, owners and members alike).
     */
    /**
     * The banks in display order: the ones needing re-auth first, then the server's order (oldest link first). Web's
     * `sortConnections` (display/accounts.ts, golden-tested) is the same rule.
     */
    fun sortConnections(connections: List<Connection>): List<Connection> =
        connections.sortedBy { if (it.status == ConnectionStatus.NeedsReauth) 0 else 1 }

    fun banksSummary(connections: List<Connection>, canManageBanks: Boolean, syncing: Boolean, now: Instant): BanksSummary? {
        val connections = sortConnections(connections)
        val n = connections.size
        if (n < 2) return null
        val reauth = connections.filter { it.status == ConnectionStatus.NeedsReauth }
        val connected = connections.filter { it.status != ConnectionStatus.NeedsReauth }
        val k = reauth.size
        val title = banksTitle(n)
        val status = if (k > 0) banksAttention(k, n) else BANKS_CONNECTED
        val detail = when {
            syncing -> "syncing…"
            connected.isEmpty() -> null
            connected.any { it.historyPending } -> "syncing history…"
            connected.any { it.lastSyncedAt == null } -> "not synced yet"
            connected.all { it.bankCheckedAt != null } -> "updated " + Formatters.ago(connected.minOf { it.bankCheckedAt!! }, now)
            else -> "synced " + Formatters.ago(connected.minOf { it.lastSyncedAt!! }, now)
        }
        val pinned = reauth.map { c -> connectionTitle(c).let { PinnedBank(c.id, it, fixLabel(it), bankLogo(c)) } }
        return BanksSummary(
            title = title,
            tone = if (k > 0) BanksTone.Attention else BanksTone.Connected,
            status = status,
            detail = detail,
            accessibilityLabel = "$title. $status" + (detail?.let { ", $it" } ?: ""),
            pinned = pinned,
            showFix = canManageBanks,
            ownerNoteCount = if (canManageBanks) 0 else pinned.size,
            showSyncAll = connected.isNotEmpty(),
        )
    }
}

/** [BanksSummary.tone]: [Attention] when at least one bank needs re-auth (warning colors), else [Connected]. */
enum class BanksTone { Connected, Attention }

/** A re-auth bank shown under the collapsed summary: its [title] ([connectionTitle]), Fix's accessible name and its logo. */
data class PinnedBank(val id: String, val title: String, val fixLabel: String, val logo: BankLogoModel? = null)

/**
 * A bank's logo tile ([AccountsDisplay.bankLogo]): [url] relative to the API base (fetched without the auth header),
 * [tileArgb] the opaque plate color as `0xAARRGGBB`, [hairline] = no brand color (white plate, 1px hairline border).
 */
data class BankLogoModel(val url: String, val tileArgb: Long, val hairline: Boolean) {
    /** [tileArgb] as `#RRGGBB` (web, golden files). */
    val tileHex: String get() = "#" + (tileArgb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')
}

/** Everything the connected banks summary says; see [AccountsDisplay.banksSummary]. */
data class BanksSummary(
    /** "3 banks connected". */
    val title: String,
    val tone: BanksTone,
    /** "Connected" or "1 of 3 needs attention". */
    val status: String,
    /** "synced 3 hours ago", "syncing…", "syncing history…", "not synced yet", or null (every bank needs re-auth). */
    val detail: String?,
    /** The header's name: "3 banks connected. Connected, synced 3 hours ago". */
    val accessibilityLabel: String,
    /** Banks needing re-auth, in [AccountsDisplay.sortConnections] order (shown collapsed, each with its own Fix). */
    val pinned: List<PinnedBank>,
    /** Owners get Fix; members don't. */
    val showFix: Boolean,
    /** 0 for an owner; for a member, how many banks the owner-fixes note covers (1 = "it", more = "them"). */
    val ownerNoteCount: Int,
    /** Show [AccountsDisplay.SYNC_ALL] under the header: at least one bank is Connected. */
    val showSyncAll: Boolean = false,
)
