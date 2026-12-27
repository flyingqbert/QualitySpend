package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.qualityspend.app.feature.accounts.AccountSettingsForm
import com.qualityspend.app.feature.accounts.AccountSettingsSheet
import com.qualityspend.app.ui.designsystem.components.QsSnackbarContent
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BalanceAlertDisplay
import com.qualityspend.shared.display.accountSettingsModel
import com.qualityspend.shared.display.withAlertSettings
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_BCU
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSettingsRules
import org.junit.Rule
import org.junit.Test

/**
 * Accounts › account settings with a balance alert (design/balance-alerts/custom-amounts.md §3, phase C1: the switch;
 * the amount field comes in C2): the card on at $500 (150%: description wraps), off, Paused under a lowered limit, its
 * no-limit helper; checking off, and on with the "off for you" note (150%: Turn on under its text); a failed save rolled
 * back with its snackbar. A member has no sheet for these accounts, so there's no member state here.
 */
class AccountsBalanceAlertsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-11")
    private val visa = data.connections.flatMap { it.accounts }.first { it.id == ACCOUNT_BCU }
    private val checking = data.connections.flatMap { it.accounts }.first { it.id == ACCOUNT_SAMPLE }

    /** [account] in place of its fake, through the real mapper. */
    private fun model(account: Account, settings: NotificationSettings = owner) = accountSettingsModel(
        AccountSettingsForm(account.id, account.manualCreditLimit?.toPlainString().orEmpty()),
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
}
