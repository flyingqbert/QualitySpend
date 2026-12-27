package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account

/**
 * What keyboard Done, blur or the sheet closing does with one of the account settings sheet's typed fields
 * (design/balance-alerts/custom-amounts.md §3.3): every field saves the same way, only when its text parses and differs
 * from what's saved. No Save button.
 */
sealed interface FieldCommit {
    /** Nothing to send: the field shows the saved value, or its text means the same. */
    data object Unchanged : FieldCommit

    /** Send [cents]. For the credit limit, null removes it (the field cleared = Remove limit). */
    data class Save(val cents: Long?) : FieldCommit

    /**
     * The text doesn't parse: [error] under the field, nothing sent. Closing the sheet with it drops the text, and Accounts
     * shows [closedMessage] ("Alert amount not saved. …"): the sheet never refuses to close.
     */
    data class Invalid(val error: String, val closedMessage: String) : FieldCommit
}

/** The commit rules for the account settings sheet's fields, shared by Android, iOS and web. */
object AccountSettingsFields {
    /**
     * The balance alert amount [text] for [account] (null = the field shows the saved amount). An alert that's off (or a
     * card without a limit) has no field, so nothing is sent: a typed amount never turns an alert on.
     */
    fun alert(account: Account, text: String?): FieldCommit {
        if (text == null) return FieldCommit.Unchanged
        val control = BalanceAlertDisplay.sheetItem(account) as? BalanceAlertSheetItem.Control ?: return FieldCommit.Unchanged
        val saved = BalanceAlertDisplay.savedCents(account, control.kind) ?: return FieldCommit.Unchanged
        return when (val r = BalanceAlertDisplay.parse(account, control.kind, text)) {
            is com.qualityspend.shared.model.BalanceAlertInput.Result.Error ->
                FieldCommit.Invalid(r.message, BalanceAlertDisplay.amountNotSaved(r.message))
            is com.qualityspend.shared.model.BalanceAlertInput.Result.Ok ->
                if (r.cents == saved) FieldCommit.Unchanged else FieldCommit.Save(r.cents)
        }
    }

    /** The credit limit field's [text] for [account]: cleared removes a saved limit; else more than $0. */
    fun limit(account: Account, text: String): FieldCommit {
        val saved = account.manualCreditLimit?.cents
        if (text.isBlank()) return if (saved == null) FieldCommit.Unchanged else FieldCommit.Save(null)
        val cents = parseCreditLimitCents(text)
            ?: return FieldCommit.Invalid(AccountsDisplay.LIMIT_INVALID, BalanceAlertDisplay.limitNotSaved(AccountsDisplay.LIMIT_INVALID))
        return if (cents == saved) FieldCommit.Unchanged else FieldCommit.Save(cents)
    }
}
