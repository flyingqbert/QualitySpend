package com.qualityspend.app.snapshots

import com.qualityspend.shared.display.AccountsPeek

import com.qualityspend.app.feature.accounts.AccountSettingsForm
import com.qualityspend.app.feature.accounts.AccountSettingsSheet
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.AccountsInQualitySpendSection
import com.qualityspend.app.feature.accounts.SettingsCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.accounts.AccountsUiState
import com.qualityspend.shared.display.accountSettingsModel
import com.qualityspend.app.feature.accounts.accountsUiState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import org.junit.Rule
import org.junit.Test

/** Hide balances on Accounts: masked rows (incl. over limit and free to spend below $0), one row peeked, stale data, the sheet. */
class AccountsHiddenSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val data = FakeQualitySpendData()
    /** The BCU card plus an over-limit card; Checking holds more in goals than it has (free to spend below $0). */
    private val connections = data.connections.map {
        if (it.id == data.bcu.id) {
            it.copy(accounts = it.accounts + data.bcuVisa.copy(id = "over", name = "Travel Visa", mask = "7710", balance = Money(201_200), available = Money(-1_200), creditLimit = Money(200_000)))
        } else it
    }
    private val goals = listOf(data.couch.copy(saved = Money(900_000)))

    private fun state(peeking: AccountsPeek? = null, local: AccountsUiState = AccountsUiState()) = accountsUiState(
        Loadable(connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
        local = local, goals = goals, hideBalances = true, peeking = peeking,
    )

    @Test fun hidden() {
        for (look in Look.entries) paparazzi.snap("accounts_hidden", look) { AccountsScreen(state(), {}, {}, {}) }
        // Further down the same screen: every masked row kind and the Settings card's switch (on).
        for (look in Look.entries) {
            paparazzi.snap("accounts_hidden_rows", look) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AccountsInQualitySpendSection(state(), onManage = {}, onOpenAccount = {})
                    SettingsCard(state(), {}, {}, {}, {})
                }
            }
        }
    }

    /** The BCU card peeked: its real balance and EyeOff; the others stay masked. */
    @Test fun hiddenPeek() {
        val peek = state(AccountsPeek.Row(FakeQualitySpendData.ACCOUNT_BCU))
        for (look in Look.entries) {
            // Taller at 150%, so Checking's last line and Manage are in the picture.
            paparazzi.snap("accounts_hidden_peek", look, if (look == Look.LargeFont) Phone.copy(screenHeight = 3200) else Phone) { AccountsInQualitySpendSection(peek, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {}) }
        }
    }

    /** A failed refresh over cached data: the cached balances are masked like fresh ones. */
    @Test fun hiddenStale() {
        val stale = state().copy(staleError = AppError.Offline.readMessage)
        for (look in Look.entries) paparazzi.snap("accounts_hidden_stale", look) { AccountsScreen(stale, {}, {}, {}) }
    }

    /** The sheet's breakdown masked with its Eye; the credit limit editor isn't masked (Checking has none). */
    @Test fun accountSettingsHidden() {
        val model = accountSettingsModel(AccountSettingsForm(FakeQualitySpendData.ACCOUNT_SAMPLE, ""), connections, goals, hideBalances = true, today = data.month)!!
        for (look in Look.entries) {
            paparazzi.snap("account_settings_hidden", look) { SheetFrame { AccountSettingsSheet(model, {}, asSheet = false) } }
        }
    }

    /**
     * The 529 sheet masked (readout, y labels, summary; the contribution field stays real), then peeked (one Eye for the
     * chart and summary), and a member's sheet masked (its monthly amount too).
     */
    @Test fun plan529Hidden() {
        val d = FakeQualitySpendData(include529Example = true)
        fun model(peeking: AccountsPeek?, editable: Boolean = true) = accountSettingsModel(
            AccountSettingsForm(FakeQualitySpendData.ACCOUNT_KIDS_529, "", readOnly = !editable), d.connections, null, hideBalances = true,
            peeking = peeking, today = d.month, editable = editable, ownerName = "Matt",
        )!!
        fun tall(look: Look) = Phone.copy(screenHeight = if (look == Look.LargeFont) 4000 else 2900)
        val peek = AccountsPeek.Projection(FakeQualitySpendData.ACCOUNT_KIDS_529)
        for (look in Look.entries) paparazzi.snap("plan529_hidden", look, tall(look)) { SheetFrame { AccountSettingsSheet(model(null), {}, asSheet = false) } }
        for (look in Look.entries) paparazzi.snap("plan529_hidden_peek", look, tall(look)) { SheetFrame { AccountSettingsSheet(model(peek), {}, asSheet = false) } }
        for (look in Look.entries) paparazzi.snap("plan529_hidden_member", look, tall(look)) { SheetFrame { AccountSettingsSheet(model(null, editable = false), {}, asSheet = false) } }
    }
}
