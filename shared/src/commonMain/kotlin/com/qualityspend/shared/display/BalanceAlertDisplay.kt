package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSwitch

/** Which balance alert a row or list is about. */
enum class BalanceAlertKind(val switch: NotificationSwitch) {
    /** E5 Near credit limit: a percent of the limit. */
    NearLimit(NotificationSwitch.CreditLimit),
    /** E6 Low balance: an amount in cents. */
    LowBalance(NotificationSwitch.LowBalance),
}

/** What the account settings sheet shows for one balance alert (plan §3.1), placed under the credit limit or the switches. */
sealed interface BalanceAlertSheetItem {
    val kind: BalanceAlertKind

    /**
     * A `NavigationRow(trailing = [trailing], stackTrailing = true)` that swaps the sheet to the level list. TalkBack:
     * one stop, [accessibilityLabel], `onClickLabel` [actionLabel].
     */
    data class Row(
        override val kind: BalanceAlertKind,
        val title: String,
        val subtitle: String,
        val trailing: String,
        val accessibilityLabel: String,
        val actionLabel: String,
    ) : BalanceAlertSheetItem

    /** A card with no effective limit: one `HelperText` line instead of the row. */
    data class Helper(override val kind: BalanceAlertKind, val text: String) : BalanceAlertSheetItem
}

/** "Near credit limit alerts are off for you." + **Turn on**: shown above the options when the viewer's own switch is off. */
data class BalanceAlertOffNote(val text: String, val actionLabel: String, val switch: NotificationSwitch)

/**
 * The level list that replaces the sheet's content (plan §3.2): [title] with a back affordance ([backLabel] spoken),
 * [subtitle] the account, [offNote] (only once settings have loaded and the viewer's switch is off), the options
 * (`OptionRow`s in a `selectableGroup`; the id is the level, null = Off), then the [help] lines. [selectedIndex]:
 * scroll there when the list opens.
 */
data class BalanceAlertList<T>(
    val kind: BalanceAlertKind,
    val title: String,
    val subtitle: String,
    val backLabel: String,
    val offNote: BalanceAlertOffNote?,
    val options: List<PickerOption<T?>>,
    val selectedIndex: Int,
    val help: List<String>,
)

/** Every word of the balance alert rows and lists (plan §3, §5, §6), shared by Android, iOS and web. */
object BalanceAlertDisplay {
    const val NEAR_LIMIT_TITLE = "Near-limit alert"
    const val LOW_BALANCE_TITLE = "Low balance alert"
    const val OFF = "Off"
    const val CHANGE = "Change"
    const val TURN_ON = "Turn on"
    const val NO_LIMIT = "Add a credit limit to get a near-limit alert."
    const val NEAR_LIMIT_OFF_SUBTITLE = "Get an alert before this card reaches its limit."
    const val LOW_BALANCE_OFF_SUBTITLE = "Get an alert when this account runs low."
    const val NEAR_LIMIT_HELP = "Everyone in the family with Near credit limit on gets it."
    const val LOW_BALANCE_HELP = "Everyone in the family with Low balance on gets it."
    const val VISIBILITY_HELP = "Count in Overview doesn't change this; hidden accounts get no alerts."
    const val NEAR_LIMIT_OFF_FOR_YOU = "Near credit limit alerts are off for you."
    const val LOW_BALANCE_OFF_FOR_YOU = "Low balance alerts are off for you."

    /** Snackbar titles; the body is `AppError.message` (a save). */
    const val SAVE_FAILED = "Couldn't save the alert"
    const val TURN_ON_FAILED = "Couldn't turn on alerts"
    /** Tapped a balance alert whose account is gone or hidden (Accounts opens without scrolling). */
    const val ACCOUNT_GONE = NotificationCopy.ACCOUNT_GONE

    /** A level that didn't save (rolled back): "Couldn't save the alert. {AppError.message}". */
    fun saveFailed(message: String): String = "$SAVE_FAILED. $message"

    /** The note's Turn on that didn't save: "Couldn't turn on alerts. {AppError.message}". */
    fun turnOnFailed(message: String): String = "$TURN_ON_FAILED. $message"

    /** "90%" / "Off". */
    fun percentText(percent: Int?): String = percent?.let { "$it%" } ?: OFF

    /** "Below $500" / "Off" (whole dollars drop ".00"; a typed level elsewhere keeps its cents: "Below $300.50"). */
    fun lowText(cents: Long?): String = cents?.let { "Below ${Money(it).formatShort()}" } ?: OFF

    /** "90% of the limit" (a list option). */
    fun percentOption(percent: Int): String = "$percent% of the limit"

    /** "BCU Visa Signature ending in 4417": the account as spoken (no "••"). */
    fun spokenName(account: Account): String = if (account.mask.isNullOrEmpty()) account.name else "${account.name} ending in ${account.mask}"

    /** True when this account gets the Near-limit row or its no-limit helper (cards; credit lines with a limit). */
    fun hasNearLimit(account: Account): Boolean = BalanceAlertLevels.canHaveCreditAlert(account.type, account.effectiveCreditLimit?.cents)

    /** True when this account gets the Low balance row (checking, savings, money market, cash management). */
    fun hasLowBalance(account: Account): Boolean = BalanceAlertLevels.canHaveLowBalanceAlert(account.type, account.subtype)

    /** The sheet's balance alert item for [account], or null when it has none (loans without a limit, CDs, 529s…). */
    fun sheetItem(account: Account): BalanceAlertSheetItem? = when {
        hasNearLimit(account) -> {
            val limit = account.effectiveCreditLimit
            if (limit == null || limit.cents <= 0) {
                BalanceAlertSheetItem.Helper(BalanceAlertKind.NearLimit, NO_LIMIT)
            } else {
                val p = account.creditAlertPercent
                row(
                    BalanceAlertKind.NearLimit, NEAR_LIMIT_TITLE,
                    if (p != null) "When this card passes $p% of its limit." else NEAR_LIMIT_OFF_SUBTITLE, percentText(p),
                )
            }
        }
        hasLowBalance(account) -> {
            val c = account.lowBalanceCents
            row(
                BalanceAlertKind.LowBalance, LOW_BALANCE_TITLE,
                if (c != null) "When a sync brings it below ${Money(c).formatShort()}." else LOW_BALANCE_OFF_SUBTITLE, lowText(c),
            )
        }
        else -> null
    }

    private fun row(kind: BalanceAlertKind, title: String, subtitle: String, trailing: String) =
        BalanceAlertSheetItem.Row(kind, title, subtitle, trailing, "$title, $trailing, $subtitle", CHANGE)

    /**
     * Which level list the open account's sheet can swap in: the kind of its alert row, for the owner ([editable]) only.
     * Null for a member's read-only sheet, a card without a limit (its helper line has no list), or an account with no
     * alert. Opening a list, building it and saving a pick all go through this guard.
     */
    fun listKind(account: Account?, editable: Boolean): BalanceAlertKind? {
        if (account == null || !editable) return null
        return (sheetItem(account) as? BalanceAlertSheetItem.Row)?.kind
    }

    /** True when a pick of [kind] may save for [account] (the owner's open row is of that kind). */
    fun canPick(account: Account?, kind: BalanceAlertKind, editable: Boolean): Boolean = listKind(account, editable) == kind

    /** The open account's Near-limit list while it's open, or null (another kind, no row, or not the owner). */
    fun nearLimitListFor(account: Account?, settings: NotificationSettings?, editable: Boolean): BalanceAlertList<Int>? =
        if (account != null && canPick(account, BalanceAlertKind.NearLimit, editable)) nearLimitList(account, settings) else null

    /** The open account's Low balance list while it's open, or null (another kind, no row, or not the owner). */
    fun lowBalanceListFor(account: Account?, settings: NotificationSettings?, editable: Boolean): BalanceAlertList<Long>? =
        if (account != null && canPick(account, BalanceAlertKind.LowBalance, editable)) lowBalanceList(account, settings) else null

    /**
     * A tap on the level already saved ([value]: percent for Near-limit, cents for Low balance; null = Off): nothing to
     * send, though the list still goes back to the sheet.
     */
    fun isNoChange(account: Account, kind: BalanceAlertKind, value: Long?): Boolean = when (kind) {
        BalanceAlertKind.NearLimit -> account.creditAlertPercent?.toLong() == value
        BalanceAlertKind.LowBalance -> account.lowBalanceCents == value
    }

    /** The note when [settings] have loaded and the viewer's own switch for [kind] is off; null otherwise. */
    fun offNote(kind: BalanceAlertKind, settings: NotificationSettings?): BalanceAlertOffNote? {
        if (settings == null || kind.switch.read(settings) != false) return null
        return BalanceAlertOffNote(if (kind == BalanceAlertKind.NearLimit) NEAR_LIMIT_OFF_FOR_YOU else LOW_BALANCE_OFF_FOR_YOU, TURN_ON, kind.switch)
    }

    /** "Back to BCU Visa Signature ending in 4417 settings". */
    fun backLabel(account: Account): String = "Back to ${spokenName(account)} settings"

    /**
     * The Near-limit list: Off, 50 … 95% of the limit, the current level checked. A level saved elsewhere that isn't a
     * choice (85%) shows as an extra checked row in its place by value.
     */
    fun nearLimitList(account: Account, settings: NotificationSettings?): BalanceAlertList<Int> {
        val current = account.creditAlertPercent
        val choices = BalanceAlertLevels.creditChoices.let { c -> if (current != null && current !in c) (c + current).sortedBy { it ?: -1 } else c }
        val options = choices.map { p -> PickerOption(p, p?.let(::percentOption) ?: OFF, selected = p == current) }
        return BalanceAlertList(
            BalanceAlertKind.NearLimit, NEAR_LIMIT_TITLE, account.displayName, backLabel(account), offNote(BalanceAlertKind.NearLimit, settings),
            options, options.indexOfFirst { it.selected }.coerceAtLeast(0), listOf(NEAR_LIMIT_HELP, VISIBILITY_HELP),
        )
    }

    /** The Low balance list: Off, Below $50 … Below $2,500; a level saved elsewhere ($300) is an extra checked row. */
    fun lowBalanceList(account: Account, settings: NotificationSettings?): BalanceAlertList<Long> {
        val current = account.lowBalanceCents
        val choices = BalanceAlertLevels.lowChoices.let { c -> if (current != null && current !in c) (c + current).sortedBy { it ?: -1L } else c }
        val options = choices.map { c -> PickerOption(c, lowText(c), selected = c == current) }
        return BalanceAlertList(
            BalanceAlertKind.LowBalance, LOW_BALANCE_TITLE, account.displayName, backLabel(account), offNote(BalanceAlertKind.LowBalance, settings),
            options, options.indexOfFirst { it.selected }.coerceAtLeast(0), listOf(LOW_BALANCE_HELP, VISIBILITY_HELP),
        )
    }
}
