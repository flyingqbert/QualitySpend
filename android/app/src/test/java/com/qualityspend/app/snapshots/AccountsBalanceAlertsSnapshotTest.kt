package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.qualityspend.app.feature.accounts.AccountSettingsForm
import com.qualityspend.app.feature.accounts.AccountSettingsSheet
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.previewAccountsState
import com.qualityspend.app.ui.designsystem.components.QsSnackbarContent
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BalanceAlertDisplay
import com.qualityspend.shared.display.accountSettingsModel
import com.qualityspend.shared.display.withAlertSettings
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_BCU
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSettingsRules
import org.junit.Rule
import org.junit.Test

/**
 * Accounts › account settings with a balance alert (design/balance-alerts/custom-amounts.md §3, §9): the card on at $500
 * with its amount field and the credit limit without Save (150%: description wraps), a typed limit with Remove limit
 * beside its helper (150%: under it), off, Paused under a lowered limit (plain field, the switch says why), its no-limit
 * helper; checking off, and on with its field and the "off for you" note (150%: Turn on under its text); field errors
 * (empty, above the limit); a failed save rolled back with its snackbar; bad text on close: the sheet closed and Accounts'
 * snackbar. A member has no sheet for these accounts, so there's no member state here.
 */
class AccountsBalanceAlertsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-11")
    private val visa = data.connections.flatMap { it.accounts }.first { it.id == ACCOUNT_BCU }
    private val checking = data.connections.flatMap { it.accounts }.first { it.id == ACCOUNT_SAMPLE }

    /** [account] in place of its fake, through the real mapper; [form] adds what's typed. */
    private fun model(
        account: Account,
        settings: NotificationSettings = owner,
        form: (AccountSettingsForm) -> AccountSettingsForm = { it },
    ) = accountSettingsModel(
        form(AccountSettingsForm(account.id, account.manualCreditLimit?.toPlainString().orEmpty())),
        data.connections.map { c: Connection -> c.copy(accounts = c.accounts.map { if (it.id == account.id) account else it }) },
        hideBalances = false, today = data.month,
    )!!.withAlertSettings(settings)

    @Test fun cardOn() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_card", look) { SheetFrame { AccountSettingsSheet(model(visa), {}, asSheet = false) } }
    }

    /** 150% on a taller phone, so the help lines under the switch are in the picture. */
    @Test fun cardOnLargeFontWhole() = paparazzi.snap("balance_alert_card_whole", Look.LargeFont, Phone.copy(screenHeight = 3200)) {
        SheetFrame { AccountSettingsSheet(model(visa), {}, asSheet = false) }
    }

    @Test fun cardOff() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_card_off", look) { SheetFrame { AccountSettingsSheet(model(visa.copy(creditAlertLeftCents = null)), {}, asSheet = false) } }
    }

    /** The bank lowered the limit to $3,000, under the $3,500 amount: kept, and the switch's description says it's paused. */
    @Test fun cardPaused() = Look.entries.forEach { look ->
        val paused = visa.copy(creditLimit = Money(300_000), available = Money(258_762), creditAlertLeftCents = 350_000)
        paparazzi.snap("balance_alert_card_paused", look) { SheetFrame { AccountSettingsSheet(model(paused), {}, asSheet = false) } }
    }

    @Test fun cardNoLimit() = Look.entries.forEach { look ->
        val noLimit = visa.copy(creditLimit = null, available = null)
        paparazzi.snap("balance_alert_card_no_limit", look) { SheetFrame { AccountSettingsSheet(model(noLimit), {}, asSheet = false) } }
    }

    @Test fun checkingOff() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_checking_off", look) { SheetFrame { AccountSettingsSheet(model(checking), {}, asSheet = false) } }
    }

    /** Below $500, and the viewer's own Low balance switch is off: the note under the switch. */
    @Test fun checkingOnOffForYou() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_checking_off_for_you", look) {
            SheetFrame { AccountSettingsSheet(model(checking.copy(lowBalanceCents = 50_000), owner.copy(lowBalanceEnabled = false)), {}, asSheet = false) }
        }
    }

    /** Turning it on didn't save (offline): the switch is back off, and the sheet's snackbar says why. */
    @Test fun saveFailed() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_save_failed", look) {
            Box(Modifier.fillMaxSize()) {
                SheetFrame { AccountSettingsSheet(model(checking), {}, asSheet = false) }
                Box(Modifier.align(Alignment.BottomCenter)) { QsSnackbarContent(BalanceAlertDisplay.saveFailed(AppError.Offline.message)) }
            }
        }
    }

    /** A typed-in $4,000 limit: Remove limit beside the bank's helper (under it at 150%). */
    @Test fun cardTypedLimit() = Look.entries.forEach { look ->
        val typed = visa.copy(manualCreditLimit = Money(400_000))
        paparazzi.snap("balance_alert_card_typed_limit", look) { SheetFrame { AccountSettingsSheet(model(typed), {}, asSheet = false) } }
    }

    /** Keyboard Done on an empty field: its error, ink border; the description still shows the saved $500. */
    @Test fun fieldErrorEmpty() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_field_error_empty", look) {
            SheetFrame {
                AccountSettingsSheet(model(visa) { it.copy(alertText = "", alertError = BalanceAlertLevels.Errors.EMPTY) }, {}, asSheet = false)
            }
        }
    }

    @Test fun fieldErrorAboveLimit() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_field_error_above_limit", look) {
            SheetFrame {
                AccountSettingsSheet(model(visa) { it.copy(alertText = "6000", alertError = BalanceAlertLevels.Errors.belowLimit(500_000)) }, {}, asSheet = false)
            }
        }
    }

    /** Checking on at $500, the viewer's own switch on: the field and the help lines. */
    @Test fun checkingOn() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_checking_on", look) { SheetFrame { AccountSettingsSheet(model(checking.copy(lowBalanceCents = 50_000)), {}, asSheet = false) } }
    }

    /** Closed with "abc" in the field: the sheet is gone, and Accounts' snackbar says the amount wasn't saved and why. */
    @Test fun notSavedOnClose() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_not_saved_on_close", look) {
            Box(Modifier.fillMaxSize()) {
                AccountsScreen(previewAccountsState(), {}, {}, {})
                Box(Modifier.align(Alignment.BottomCenter)) {
                    QsSnackbarContent(BalanceAlertDisplay.amountNotSaved(BalanceAlertLevels.Errors.NOT_A_NUMBER))
                }
            }
        }
    }

    // ---- 150% on a taller phone, so the amount field, its error and the lines under it are in the picture.

    private fun whole(name: String, model: com.qualityspend.app.feature.accounts.AccountSettingsModel) =
        paparazzi.snap(name, Look.LargeFont, Phone.copy(screenHeight = 3200)) { SheetFrame { AccountSettingsSheet(model, {}, asSheet = false) } }

    @Test fun fieldErrorEmptyLargeFontWhole() =
        whole("balance_alert_field_error_empty_whole", model(visa) { it.copy(alertText = "", alertError = BalanceAlertLevels.Errors.EMPTY) })

    @Test fun fieldErrorAboveLimitLargeFontWhole() = whole(
        "balance_alert_field_error_above_limit_whole",
        model(visa) { it.copy(alertText = "6000", alertError = BalanceAlertLevels.Errors.belowLimit(500_000)) },
    )

    @Test fun cardTypedLimitLargeFontWhole() = whole("balance_alert_card_typed_limit_whole", model(visa.copy(manualCreditLimit = Money(400_000))))

    @Test fun cardPausedLargeFontWhole() = whole(
        "balance_alert_card_paused_whole",
        model(visa.copy(creditLimit = Money(300_000), available = Money(258_762), creditAlertLeftCents = 350_000)),
    )

    @Test fun checkingOnOffForYouLargeFontWhole() = whole(
        "balance_alert_checking_off_for_you_whole",
        model(checking.copy(lowBalanceCents = 50_000), owner.copy(lowBalanceEnabled = false)),
    )
}
