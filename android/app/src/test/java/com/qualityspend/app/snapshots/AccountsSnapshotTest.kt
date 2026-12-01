package com.qualityspend.app.snapshots

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.qualityspend.app.feature.accounts.DevResetForm
import com.qualityspend.app.feature.accounts.DevResetSheet
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.AccountsInQualitySpendCard
import androidx.compose.ui.Modifier
import com.qualityspend.shared.model.Money
import com.qualityspend.app.feature.accounts.AccountsUiState
import com.qualityspend.app.feature.accounts.ManageAccountsSheet
import com.qualityspend.app.feature.accounts.accountsUiState
import com.qualityspend.app.feature.accounts.previewAccountsState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.junit.Rule
import org.junit.Test

/** m-accounts, rendered from the shared November 2026 fake data. */
class AccountsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun accounts() {
        for (look in Look.entries) {
            paparazzi.snap("accounts", look) { AccountsScreen(previewAccountsState(), {}, {}, {}) }
        }
    }

    /** Balance rows, one of each kind; every row is the same height at every text size. */
    @Test fun balances() {
        val data = FakeQualitySpendData(includeBcuChecking = true)
        val extra = listOf(
            data.bcuVisa.copy(id = "over", name = "Travel Visa", mask = "7710", balance = Money(201_200), available = Money(-1_200), creditLimit = Money(200_000)),
            data.bcuVisa.copy(id = "none", name = "BCU Savings", mask = "3301", type = "depository", subtype = "savings", balance = null, available = null, creditLimit = null),
        )
        val state = accountsUiState(
            Loadable(data.connections.map { if (it.id == data.bcu.id) it.copy(accounts = it.accounts + extra) else it }),
            Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
        )
        for (look in Look.entries) {
            paparazzi.snap("accounts_balances", look) {
                AccountsInQualitySpendCard(state, onManage = {}, modifier = Modifier.padding(16.dp))
            }
        }
    }

    @Test fun devicesExpanded() = paparazzi.snap("accounts_devices") {
        AccountsScreen(previewAccountsState(devicesExpanded = true), {}, {}, {})
    }

    @Test fun onlyBcuSyncing() = paparazzi.snap("accounts_syncing") {
        val s = previewAccountsState(FakeQualitySpendData(includeReauthExample = false))
        AccountsScreen(s.copy(syncingItemId = s.connections.first().id), {}, {}, {})
    }

    @Test fun empty() {
        for (look in listOf(Look.Light, Look.Dark)) {
            paparazzi.snap("accounts_empty", look) {
                val data = FakeQualitySpendData()
                AccountsScreen(
                    accountsUiState(
                        Loadable(emptyList()), Loadable(data.devices), Loadable(emptyList()), Loadable(data.categories), data.now,
                    ),
                    {}, {}, {},
                )
            }
        }
    }

    @Test fun syncingLargeFont() = paparazzi.snap("accounts_syncing", Look.LargeFont) {
        val s = previewAccountsState(FakeQualitySpendData(includeReauthExample = false))
        AccountsScreen(s.copy(syncingItemId = s.connections.first().id), {}, {}, {})
    }

    /** With the tab bar, as in the app: last card clears the bar; Accounts tab shows the re-auth dot. */
    @Test fun inShell() = paparazzi.snap("accounts_in_shell") {
        androidx.compose.foundation.layout.Column {
            AccountsScreen(previewAccountsState(), {}, {}, {}, androidx.compose.ui.Modifier.weight(1f))
            com.qualityspend.app.ui.designsystem.components.QsBottomBar(
                items = com.qualityspend.app.navigation.TopLevelDestination.entries.map {
                    when (it) {
                        com.qualityspend.app.navigation.TopLevelDestination.Transactions ->
                            com.qualityspend.app.ui.designsystem.components.BottomBarItem(it.label, it.icon, 6, "6 need review")
                        com.qualityspend.app.navigation.TopLevelDestination.Accounts ->
                            com.qualityspend.app.ui.designsystem.components.BottomBarItem(it.label, it.icon, attention = true)
                        else -> com.qualityspend.app.ui.designsystem.components.BottomBarItem(it.label, it.icon)
                    }
                },
                selectedIndex = 3,
                onSelect = {},
            )
        }
    }

    /** Manage Plaid accounts sheet: two connections, BCU Checking hidden. */
    @Test fun manageAccountsSheet() {
        val data = FakeQualitySpendData(includeBcuChecking = true)
        val bcu = data.bcu.copy(
            accounts = data.bcu.accounts.map { if (it.id == FakeQualitySpendData.ACCOUNT_BCU_CHECKING) it.copy(shown = false) else it },
        )
        val state = accountsUiState(
            Loadable(listOf(bcu, data.sampleBank)), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
            local = AccountsUiState(manageAccountsOpen = true),
        )
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("manage_accounts_sheet", look) { SheetFrame { ManageAccountsSheet(state, {}, asSheet = false) } }
        }
    }

    /** Debug builds: "Remove all transactions" at the bottom, and its sheet. */
    @Test fun deleteAccount() {
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("accounts_delete_card", look) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                    com.qualityspend.app.feature.accounts.DeleteAccountCard {}
                }
            }
        }
        for (look in Look.entries) {
            paparazzi.snap("delete_account_sheet", look) {
                SheetFrame { com.qualityspend.app.feature.accounts.DeleteAccountSheet(com.qualityspend.app.feature.accounts.DeleteAccountForm(), {}, asSheet = false) }
            }
        }
    }

    @Test fun devTools() {
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("accounts_dev_tools", look) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                    com.qualityspend.app.feature.accounts.DevToolsSection {}
                }
            }
        }
        for (look in Look.entries) {
            paparazzi.snap("dev_reset_sheet", look) { SheetFrame { DevResetSheet(DevResetForm(removeRules = true), {}, asSheet = false) } }
        }
    }

    /** Tap an account row: Overview switch and a typed-in credit limit (the bank doesn't report one). */
    @Test fun accountSettingsSheet() {
        val model = com.qualityspend.app.feature.accounts.AccountSettingsModel(
            accountId = "a", title = "Cash Rewards Visa Signature ••8072", typeLabel = "Credit card",
            shown = true, inOverview = false, canSetLimit = true, bankLimit = null, savedLimit = null,
            form = com.qualityspend.app.feature.accounts.AccountSettingsForm("a", "30000"),
        )
        for (look in Look.entries) {
            paparazzi.snap("account_settings_sheet", look) {
                SheetFrame { com.qualityspend.app.feature.accounts.AccountSettingsSheet(model, {}, asSheet = false) }
            }
        }
    }

    @Test fun loading() = paparazzi.snap("accounts_loading") { AccountsScreen(AccountsUiState(loading = true), {}, {}, {}) }

    @Test fun error() = paparazzi.snap("accounts_error") {
        AccountsScreen(AccountsUiState(error = com.qualityspend.shared.core.AppError.Offline.readMessage), {}, {}, {})
    }
}
