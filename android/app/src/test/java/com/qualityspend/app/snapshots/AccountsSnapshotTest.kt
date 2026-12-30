package com.qualityspend.app.snapshots
import com.qualityspend.shared.display.accountSettingsModel

import com.qualityspend.shared.display.AmountVisibility
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.AccountsInQualitySpendSection
import androidx.compose.ui.Modifier
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.display.setAsideBreakdown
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

    /** Balance rows, one of each kind; each row is as tall as its own lines. */
    @Test fun balances() {
        val data = FakeQualitySpendData(includeBcuChecking = true)
        val extra = listOf(
            data.bcuVisa.copy(id = "over", name = "Travel Visa", mask = "7710", balance = Money(201_200), available = Money(-1_200), creditLimit = Money(200_000)),
            data.bcuVisa.copy(id = "none", name = "BCU Savings", mask = "3301", type = "depository", subtype = "savings", balance = null, available = null, creditLimit = null),
        )
        val state = accountsUiState(
            Loadable(data.connections.map { if (it.id == data.bcu.id) it.copy(accounts = it.accounts + extra) else it }),
            Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now, hideBalances = false,
        )
        for (look in Look.entries) {
            paparazzi.snap("accounts_balances", look) {
                AccountsInQualitySpendSection(state, onManage = {}, modifier = Modifier.padding(16.dp))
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
                        Loadable(emptyList()), Loadable(data.devices), Loadable(emptyList()), Loadable(data.categories), data.now, hideBalances = false,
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

    /** The whole screen, down to its last line: the version and build under Delete account. */
    @Test fun wholeScreen() {
        val tall = Phone.copy(screenHeight = 6400)
        for (look in Look.entries) {
            paparazzi.snap("accounts_whole", look, tall) { AccountsScreen(previewAccountsState(), {}, {}, {}, versionText = "Version 0.1.0 (292)") }
        }
    }

    /** The settings card while this phone can't show notifications: the Notifications row's muted "Off". */
    @Test fun notificationsOff() {
        for (look in Look.entries) {
            paparazzi.snap("accounts_notifications_off", look) {
                androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
                    com.qualityspend.app.feature.accounts.SettingsCard(previewAccountsState(), {}, {}, {}, {}, notificationsTrailing = "Off")
                }
            }
        }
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
            local = AccountsUiState(manageAccountsOpen = true), hideBalances = false,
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

    /** Tap an account row: Overview switch and a typed-in credit limit (the bank doesn't report one). */
    @Test fun accountSettingsSheet() {
        val model = com.qualityspend.app.feature.accounts.AccountSettingsModel(
            accountId = "a", title = "Cash Rewards Visa Signature ••8072", typeLabel = "Credit card",
            shown = true, inOverview = false, canReversePending = true, pendingReversed = true, canSetLimit = true, bankLimit = null, savedLimit = null,
            form = com.qualityspend.app.feature.accounts.AccountSettingsForm("a", "30000"),
        )
        for (look in Look.entries) {
            paparazzi.snap("account_settings_sheet", look) {
                SheetFrame { com.qualityspend.app.feature.accounts.AccountSettingsSheet(model, {}, asSheet = false) }
            }
        }
    }

    /** Savings goals in "Checking ••0000": the row's set-aside line and Free to spend (both sample goals: $2,434.07 left). */
    @Test fun setAside() {
        val data = FakeQualitySpendData()
        val state = accountsUiState(
            Loadable(data.connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
            goals = data.goals, hideBalances = false,
        )
        for (look in Look.entries) {
            paparazzi.snap("accounts_set_aside", look) {
                AccountsInQualitySpendSection(state, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {})
            }
        }
    }

    /** Cards and loans, checking and savings, 529 plans; [collapsed] are the group keys closed on this device. */
    private fun groupsState(collapsed: Set<String>): AccountsUiState {
        val data = FakeQualitySpendData()
        val extra = listOf(
            com.qualityspend.shared.model.Account("acc-auto", "Auto loan", "2210", "loan", "auto", balance = Money(894_000)),
            com.qualityspend.shared.model.Account("acc-sav", "Savings", "1234", "depository", "savings", balance = Money(243_433)),
            com.qualityspend.shared.model.Account("acc-529", "Emma's 529", "8801", "investment", "529", balance = Money(1_825_000)),
        )
        val connections = data.connections.mapIndexed { i, c -> if (i == data.connections.lastIndex) c.copy(accounts = c.accounts + extra) else c }
        return accountsUiState(
            Loadable(connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
            goals = data.goals, hideBalances = false, collapsedGroups = collapsed,
        )
    }

    /** Account groups, a card each: cards and loans, checking and savings open; 529 plans closed on this device. */
    @Test fun groups() {
        val state = groupsState(setOf("529_plans"))
        for (look in Look.entries) {
            // Taller at 150%, so the closed last card and Manage are in the picture.
            paparazzi.snap("accounts_groups", look, if (look == Look.LargeFont) Phone.copy(screenHeight = 3200) else Phone) {
                AccountsInQualitySpendSection(state, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {})
            }
        }
    }

    /** Every group closed: one card per heading, no lines, then Manage. */
    @Test fun groupsCollapsed() {
        val all = groupsState(emptySet()).accountGroups!!.map { it.key }.toSet()
        val state = groupsState(all)
        check(state.accountGroups!!.none { it.expanded })
        for (look in Look.entries) {
            paparazzi.snap("accounts_groups_collapsed", look) {
                AccountsInQualitySpendSection(state, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {})
            }
        }
    }

    /** A family member: no Manage, no chevrons on rows they can't open; the last group is closed. */
    @Test fun groupsMember() {
        val state = groupsState(setOf("529_plans"))
        for (look in listOf(Look.Light, Look.Dark)) {
            paparazzi.snap("accounts_groups_member", look) {
                AccountsInQualitySpendSection(state, onManage = null, modifier = Modifier.padding(16.dp), onOpenAccount = {}, canOpen = { it == "acc-529" })
            }
        }
    }

    /** Every account in one group (two cards): no headings, the flat list as before. */
    @Test fun singleGroup() {
        val data = FakeQualitySpendData()
        val card2 = data.bcuVisa.copy(id = "acc-travel", name = "Travel Visa", mask = "7710", balance = Money(12_000))
        val state = accountsUiState(
            Loadable(listOf(data.bcu.copy(accounts = listOf(data.bcuVisa, card2)))), Loadable(data.devices), Loadable(data.rules),
            Loadable(data.categories), data.now, hideBalances = false,
        )
        check(state.accountGroups == null)
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("accounts_single_group", look) {
                AccountsInQualitySpendSection(state, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {})
            }
        }
    }

    /** A row with goals that isn't counted in Overview: "Checking · Not in Overview" on its own line. */
    @Test fun setAsideNotInOverview() {
        val data = FakeQualitySpendData()
        val connections = data.connections.map { c ->
            c.copy(accounts = c.accounts.map { if (it.id == FakeQualitySpendData.ACCOUNT_SAMPLE) it.copy(inOverview = false) else it })
        }
        val state = accountsUiState(
            Loadable(connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
            goals = data.goals, hideBalances = false,
        )
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("accounts_set_aside_not_in_overview", look) {
                AccountsInQualitySpendSection(state, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {})
            }
        }
    }

    /** The settings sheet's breakdown: both sample goals (free to spend), and a goal holding more than the account has. */
    @Test fun setAsideSheet() {
        val data = FakeQualitySpendData()
        fun model(goals: List<com.qualityspend.shared.model.SavingsGoal>) = com.qualityspend.shared.display.accountSettingsModel(
            com.qualityspend.app.feature.accounts.AccountSettingsForm(FakeQualitySpendData.ACCOUNT_SAMPLE, ""), data.connections, goals, hideBalances = false, today = data.month,
        )!!
        for (look in Look.entries) {
            paparazzi.snap("account_settings_set_aside", look) {
                SheetFrame { com.qualityspend.app.feature.accounts.AccountSettingsSheet(model(data.goals), {}, asSheet = false) }
            }
        }
        for (look in Look.entries) {
            paparazzi.snap("account_settings_set_aside_over", look) {
                SheetFrame { com.qualityspend.app.feature.accounts.AccountSettingsSheet(model(listOf(data.couch.copy(saved = Money(900_000)))), {}, asSheet = false) }
            }
        }
        // The row in that state: warning icon + words.
        val over = accountsUiState(
            Loadable(data.connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
            goals = listOf(data.couch.copy(saved = Money(900_000))), hideBalances = false,
        )
        for (look in Look.entries) {
            paparazzi.snap("accounts_set_aside_over", look) { AccountsInQualitySpendSection(over, onManage = {}, modifier = Modifier.padding(16.dp), onOpenAccount = {}) }
        }
    }

    /** The breakdown's fallbacks: goals not loaded (one "Set aside" line, the server's total) and no balance reported yet. */
    @Test fun setAsideFallbacks() {
        val data = FakeQualitySpendData()
        val checking = data.sampleBank.accounts.single()
        val serverTotal = checking.copy(setAside = Money(470_000)).setAsideBreakdown(null, AmountVisibility.Shown)!!
        val noBalance = checking.copy(balance = null, available = null).setAsideBreakdown(listOf(data.couch), AmountVisibility.Shown)!!
        paparazzi.snap("account_set_aside_fallbacks") {
            androidx.compose.foundation.layout.Column(Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                com.qualityspend.app.feature.accounts.SetAsideBreakdownCard(serverTotal)
                com.qualityspend.app.feature.accounts.SetAsideBreakdownCard(noBalance)
            }
        }
    }

    @Test fun loading() = paparazzi.snap("accounts_loading") { AccountsScreen(AccountsUiState(loading = true), {}, {}, {}) }

    @Test fun error() {
        for (look in Look.entries) paparazzi.snap("accounts_error", look) {
            AccountsScreen(AccountsUiState(error = com.qualityspend.shared.core.AppError.Offline.readMessage), {}, {}, {})
        }
    }
}
