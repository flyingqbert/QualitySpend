package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertInput
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSwitch

/** Which balance alert a control is about. */
enum class BalanceAlertKind(val switch: NotificationSwitch) {
    /** E5 Near credit limit: dollars left before the limit. */
    NearLimit(NotificationSwitch.CreditLimit),
    /** E6 Low balance: an amount in cents. */
    LowBalance(NotificationSwitch.LowBalance),
}

/**
 * What the account settings sheet shows for one balance alert (design/balance-alerts/custom-amounts.md §3): under the
 * credit limit for cards, after the switches for checking and savings.
 */
sealed interface BalanceAlertSheetItem {
    val kind: BalanceAlertKind

    /**
     * A `QsLabeledSwitch` ([title], [description], [on]) in a list card; when [on], the amount field ([fieldLabel], its
     * saved [fieldText], [placeholder] the default), then [offNote] (the viewer's own switch is off) and the [help]
     * lines. Off: just the switch card. [paused]: the amount isn't less than a lowered limit; [description] says so
     * (the field keeps a plain border). [fieldText] / [fieldError]: what's typed and its error, once the account settings
     * form is applied (`accountSettingsModel`); [sheetItem] alone gives the saved amount and no error.
     */
    data class Control(
        override val kind: BalanceAlertKind,
        val title: String,
        val description: String,
        val on: Boolean,
        val fieldLabel: String,
        val fieldText: String,
        val placeholder: String,
        val paused: Boolean,
        val offNote: BalanceAlertOffNote?,
        val help: List<String>,
        val fieldError: String? = null,
    ) : BalanceAlertSheetItem

    /** A card with no effective limit: one `HelperText` line instead of the switch. */
    data class Helper(override val kind: BalanceAlertKind, val text: String) : BalanceAlertSheetItem
}

/** "Near credit limit alerts are off for you." + **Turn on**: shown under the field when the viewer's own switch is off. */
data class BalanceAlertOffNote(val text: String, val actionLabel: String, val switch: NotificationSwitch)

/** Every word of the balance alert controls (custom-amounts.md §3, §6), shared by Android, iOS and web. */
object BalanceAlertDisplay {
    const val NEAR_LIMIT_TITLE = "Near-limit alert"
    const val LOW_BALANCE_TITLE = "Low balance alert"
    const val TURN_ON = "Turn on"
    const val NO_LIMIT = "Add a credit limit to get a near-limit alert."
    const val NEAR_LIMIT_OFF_SUBTITLE = "Get an alert before this card reaches its limit."
    const val LOW_BALANCE_OFF_SUBTITLE = "Get an alert when this account runs low."
    const val NEAR_LIMIT_FIELD = "Credit left at or below"
    const val LOW_BALANCE_FIELD = "Balance below"
    const val NEAR_LIMIT_HELP = "Everyone in the family with Near credit limit on gets it."
    const val LOW_BALANCE_HELP = "Everyone in the family with Low balance on gets it."
    const val VISIBILITY_HELP = "Count in Overview doesn't change this; hidden accounts get no alerts."
    const val NEAR_LIMIT_OFF_FOR_YOU = "Near credit limit alerts are off for you."
    const val LOW_BALANCE_OFF_FOR_YOU = "Low balance alerts are off for you."

    /** Snackbar titles; the body is `AppError.message` (a save). */
    const val SAVE_FAILED = "Couldn't save the alert"
    const val TURN_ON_FAILED = "Couldn't turn on alerts"
    /** The sheet closed with text that doesn't parse (§3.3): the snackbar's title; its body is the field's error. */
    const val AMOUNT_NOT_SAVED = "Alert amount not saved."
    const val LIMIT_NOT_SAVED = "Credit limit not saved."
    /** Tapped a balance alert whose account is gone or hidden (Accounts opens without scrolling). */
    const val ACCOUNT_GONE = NotificationCopy.ACCOUNT_GONE

    /** Closed with bad text: "Alert amount not saved. Enter an amount like 500 or 500.50." */
    fun amountNotSaved(error: String): String = "$AMOUNT_NOT_SAVED $error"

    /** Closed with a bad credit limit: "Credit limit not saved. Enter a limit like 5,000" */
    fun limitNotSaved(error: String): String = "$LIMIT_NOT_SAVED $error"

    /** A switch or amount that didn't save (rolled back): "Couldn't save the alert. {AppError.message}". */
    fun saveFailed(message: String): String = "$SAVE_FAILED. $message"

    /** The note's Turn on that didn't save: "Couldn't turn on alerts. {AppError.message}". */
    fun turnOnFailed(message: String): String = "$TURN_ON_FAILED. $message"

    /** "When $500 or less of credit is left." */
    fun nearLimitOn(cents: Long): String = "When ${Money(cents).formatShort()} or less of credit is left."

    /** "When a sync brings it below $500." */
    fun lowBalanceOn(cents: Long): String = "When a sync brings it below ${Money(cents).formatShort()}."

    /** "Paused: the amount isn't less than the $3,000.00 limit." */
    fun paused(limitCents: Long): String = "Paused: the amount isn't less than the ${Money(limitCents).format()} limit."

    /** "BCU Visa Signature ending in 4417": the account as spoken (no "••"). */
    fun spokenName(account: Account): String = if (account.mask.isNullOrEmpty()) account.name else "${account.name} ending in ${account.mask}"

    /** True when this account gets the Near-limit alert or its no-limit helper (cards; credit lines with a limit). */
    fun hasNearLimit(account: Account): Boolean = BalanceAlertLevels.canHaveCreditAlert(account.type, account.effectiveCreditLimit?.cents)

    /** True when this account gets the Low balance alert (checking, savings, money market, cash management). */
    fun hasLowBalance(account: Account): Boolean = BalanceAlertLevels.canHaveLowBalanceAlert(account.type, account.subtype)

    /** The account's saved amount for [kind] (null = off). */
    fun savedCents(account: Account, kind: BalanceAlertKind): Long? = when (kind) {
        BalanceAlertKind.NearLimit -> account.creditAlertLeftCents
        BalanceAlertKind.LowBalance -> account.lowBalanceCents
    }

    /** The amount a card's field must stay under: its effective limit (null for Low balance, or a card without one). */
    fun limitCents(account: Account, kind: BalanceAlertKind): Long? =
        if (kind == BalanceAlertKind.NearLimit) account.effectiveCreditLimit?.cents?.takeIf { it > 0 } else null

    /** The default the switch turns on with: 10% of a card's limit (rounded to $10), $500 for Low balance. */
    fun defaultCents(account: Account, kind: BalanceAlertKind): Long? = when (kind) {
        BalanceAlertKind.NearLimit -> limitCents(account, kind)?.let(BalanceAlertLevels::defaultLeftCents)
        BalanceAlertKind.LowBalance -> BalanceAlertLevels.LOW_DEFAULT_CENTS
    }

    /**
     * What turning the switch on sends (§3.3): the amount this sheet last held ([remembered], if it was turned off in
     * this session and still fits under the limit), else the default. Null when nothing fits (a card without a limit).
     */
    fun prefillCents(account: Account, kind: BalanceAlertKind, remembered: Long?): Long? {
        val limit = limitCents(account, kind)
        val fits = remembered?.takeIf { BalanceAlertLevels.amountAllowed(it) && (limit == null || it < limit) }
        if (kind == BalanceAlertKind.NearLimit && limit == null) return null
        return fits ?: defaultCents(account, kind)
    }

    /** The field's text for [account]'s amount: shared [BalanceAlertInput.parse] checks it against [limitCents]. */
    fun parse(account: Account, kind: BalanceAlertKind, text: String): BalanceAlertInput.Result =
        BalanceAlertInput.parse(text, limitCents(account, kind))

    /**
     * The sheet's balance alert item for [account], or null when it has none (loans without a limit, CDs, 529s…).
     * [settings]: the viewer's notification switches (the off-for-you note waits for them).
     */
    fun sheetItem(account: Account, settings: NotificationSettings? = null): BalanceAlertSheetItem? = when {
        hasNearLimit(account) -> {
            val limit = limitCents(account, BalanceAlertKind.NearLimit)
            if (limit == null) {
                BalanceAlertSheetItem.Helper(BalanceAlertKind.NearLimit, NO_LIMIT)
            } else {
                val c = account.creditAlertLeftCents
                val paused = c != null && BalanceAlertLevels.isPaused(c, limit)
                control(
                    BalanceAlertKind.NearLimit, NEAR_LIMIT_TITLE,
                    when {
                        c == null -> NEAR_LIMIT_OFF_SUBTITLE
                        paused -> paused(limit)
                        else -> nearLimitOn(c)
                    },
                    c, NEAR_LIMIT_FIELD, defaultCents(account, BalanceAlertKind.NearLimit), paused, settings, NEAR_LIMIT_HELP,
                )
            }
        }
        hasLowBalance(account) -> {
            val c = account.lowBalanceCents
            control(
                BalanceAlertKind.LowBalance, LOW_BALANCE_TITLE, if (c != null) lowBalanceOn(c) else LOW_BALANCE_OFF_SUBTITLE,
                c, LOW_BALANCE_FIELD, BalanceAlertLevels.LOW_DEFAULT_CENTS, paused = false, settings, LOW_BALANCE_HELP,
            )
        }
        else -> null
    }

    private fun control(
        kind: BalanceAlertKind,
        title: String,
        description: String,
        cents: Long?,
        fieldLabel: String,
        default: Long?,
        paused: Boolean,
        settings: NotificationSettings?,
        help: String,
    ): BalanceAlertSheetItem.Control {
        val on = cents != null
        return BalanceAlertSheetItem.Control(
            kind = kind,
            title = title,
            description = description,
            on = on,
            fieldLabel = fieldLabel,
            fieldText = cents?.let(BalanceAlertInput::text).orEmpty(),
            placeholder = default?.let(BalanceAlertInput::text).orEmpty(),
            paused = paused,
            offNote = if (on) offNote(kind, settings) else null,
            help = if (on) listOf(help, VISIBILITY_HELP) else emptyList(),
        )
    }

    /** The note when [settings] have loaded and the viewer's own switch for [kind] is off; null otherwise. */
    fun offNote(kind: BalanceAlertKind, settings: NotificationSettings?): BalanceAlertOffNote? {
        if (settings == null || kind.switch.read(settings) != false) return null
        return BalanceAlertOffNote(if (kind == BalanceAlertKind.NearLimit) NEAR_LIMIT_OFF_FOR_YOU else LOW_BALANCE_OFF_FOR_YOU, TURN_ON, kind.switch)
    }
}
