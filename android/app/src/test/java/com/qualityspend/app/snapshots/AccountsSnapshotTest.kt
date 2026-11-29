package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.AccountsUiState
import com.qualityspend.app.feature.accounts.previewAccountsState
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

    @Test fun devicesExpanded() = paparazzi.snap("accounts_devices") {
        AccountsScreen(previewAccountsState(devicesExpanded = true), {}, {}, {})
    }

    @Test fun onlyBcuSyncing() = paparazzi.snap("accounts_syncing") {
        val s = previewAccountsState(FakeQualitySpendData(includeReauthExample = false))
        AccountsScreen(s.copy(syncingItemId = s.connections.first().id), {}, {}, {})
    }

    @Test fun loading() = paparazzi.snap("accounts_loading") { AccountsScreen(AccountsUiState(loading = true), {}, {}, {}) }

    @Test fun error() = paparazzi.snap("accounts_error") {
        AccountsScreen(AccountsUiState(error = "You're offline. Changes weren't saved."), {}, {}, {})
    }
}
