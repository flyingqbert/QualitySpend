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
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_BCU
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.NotificationSettingsRules
import org.junit.Rule
import org.junit.Test

/**
 * Accounts › account settings with a balance alert (design/balance-alerts/plan.md §3, §4, mockups A–F, L–N): the card's
 * Near-limit row (150%: value stacked) and its no-limit helper, checking Off and Below $500, both level lists, the list
 * with the "off for you" note (150%: Turn on under its text) and a failed save rolled back with its snackbar.
 * A member has no sheet for these accounts, so there's no member state here.
 */
class AccountsBalanceAlertsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-11")
    private val visa = data.connections.flatMap { it.accounts }.first { it.id == ACCOUNT_BCU }
    private val checking = data.connections.flatMap { it.accounts }.first { it.id == ACCOUNT_SAMPLE }

    /** [account] in place of its fake, through the real mapper. */
    private fun model(account: Account) = accountSettingsModel(
        AccountSettingsForm(account.id, account.manualCreditLimit?.toPlainString().orEmpty()),
        data.connections.map { c: Connection -> c.copy(accounts = c.accounts.map { if (it.id == account.id) account else it }) },
        hideBalances = false, today = data.month,
    )!!

    @Test fun cardRow() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_card", look) { SheetFrame { AccountSettingsSheet(model(visa), {}, asSheet = false) } }
    }

    /** 150% on a taller phone, so the stacked value ("90%" under the subtitle) is in the picture. */
    @Test fun cardRowLargeFontWhole() = paparazzi.snap("balance_alert_card_whole", Look.LargeFont, Phone.copy(screenHeight = 3200)) {
        SheetFrame { AccountSettingsSheet(model(visa), {}, asSheet = false) }
    }

    @Test fun cardNoLimit() = Look.entries.forEach { look ->
        val noLimit = visa.copy(creditLimit = null, available = null)
        paparazzi.snap("balance_alert_card_no_limit", look) { SheetFrame { AccountSettingsSheet(model(noLimit), {}, asSheet = false) } }
    }

    @Test fun checkingOff() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_checking_off", look) { SheetFrame { AccountSettingsSheet(model(checking), {}, asSheet = false) } }
    }

    @Test fun checkingBelow500() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_checking_500", look) {
            SheetFrame { AccountSettingsSheet(model(checking.copy(lowBalanceCents = 50_000)), {}, asSheet = false) }
        }
    }

    /** The longest value, Below $2,500, stacked at 150% (taller phone). */
    @Test fun checkingBelow2500LargeFontWhole() = paparazzi.snap("balance_alert_checking_2500_whole", Look.LargeFont, Phone.copy(screenHeight = 3200)) {
        SheetFrame { AccountSettingsSheet(model(checking.copy(lowBalanceCents = 250_000)), {}, asSheet = false) }
    }

    @Test fun nearLimitList() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_near_limit_list", look) {
            SheetFrame { AccountSettingsSheet(model(visa), {}, asSheet = false, nearLimitList = BalanceAlertDisplay.nearLimitList(visa, owner), alertListScroll = 0) }
        }
    }

    @Test fun lowBalanceList() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_low_list", look) {
            SheetFrame { AccountSettingsSheet(model(checking), {}, asSheet = false, lowBalanceList = BalanceAlertDisplay.lowBalanceList(checking, owner), alertListScroll = 0) }
        }
    }

    /** The viewer's own Low balance switch is off: the note above the options (at 1.5× Turn on goes under it; every row still fits). */
    @Test fun lowBalanceListOffForYou() {
        val account = checking.copy(lowBalanceCents = 50_000)
        val list = BalanceAlertDisplay.lowBalanceList(account, owner.copy(lowBalanceEnabled = false))
        Look.entries.forEach { look ->
            paparazzi.snap("balance_alert_low_list_off_for_you", look) {
                SheetFrame { AccountSettingsSheet(model(account), {}, asSheet = false, lowBalanceList = list, alertListScroll = 0) }
            }
        }
    }

    /** Below $500 didn't save (offline): the row is back to Off, and the sheet's snackbar says why. */
    @Test fun saveFailed() = Look.entries.forEach { look ->
        paparazzi.snap("balance_alert_save_failed", look) {
            Box(Modifier.fillMaxSize()) {
                SheetFrame { AccountSettingsSheet(model(checking), {}, asSheet = false) }
                Box(Modifier.align(Alignment.BottomCenter)) { QsSnackbarContent(BalanceAlertDisplay.saveFailed(AppError.Offline.message)) }
            }
        }
    }
}
