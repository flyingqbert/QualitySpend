package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.previewAccountsState
import com.qualityspend.app.feature.overview.OverviewUiState
import com.qualityspend.app.feature.overview.ReauthCard
import com.qualityspend.app.feature.overview.SyncCard
import com.qualityspend.app.feature.overview.overviewUiState
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.hours

/**
 * The connected banks summary (design/connected-banks/plan.md §8) with 3 banks: BCU, Sample bank (re-auth) and the
 * 529 plans. Overview: the account card on its own (plus the top re-auth card where there is one), so it's fully
 * visible at 150%. Accounts: the whole screen (the Banks card is first).
 */
class ConnectedBanksSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val data = FakeQualitySpendData(include529Example = true)

    /** All 3 fine; the 529 bank synced an hour ago (the header shows the oldest). */
    private val allFine: List<Connection> = data.connections.map {
        if (it.status == ConnectionStatus.NeedsReauth) it.copy(status = ConnectionStatus.Connected, lastSyncedAt = data.now - 1.hours) else it
    }

    /** All 3 fine, and the server knows when Plaid last checked each bank (13 hours for the oldest): "updated … ago". */
    private val bankChecked: List<Connection> = allFine.mapIndexed { i, c -> c.copy(bankCheckedAt = data.now - (13 - i * 5).hours) }

    /** Sample bank and BCU need re-auth. */
    private val twoReauth: List<Connection> = data.connections.map {
        if (it.id == FakeQualitySpendData.ITEM_BCU) it.copy(status = ConnectionStatus.NeedsReauth) else it
    }

    private fun overview(connections: List<Connection>, local: OverviewUiState = OverviewUiState()): OverviewUiState {
        val b = FakeBackend(data)
        val o = b.overview.overview(data.month).value.value!!.copy(connections = connections)
        return overviewUiState(Loadable(o), data.month, data.today, data.now, b.categories::nameOf, local = local)
    }

    @Composable
    private fun OverviewCards(state: OverviewUiState, topCards: Boolean = true) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (topCards) {
                state.connections.filter { it.state == ConnectionState.NeedsReauth }.forEach {
                    ReauthCard(it, fixing = false, onFix = if (state.canManageBanks) ({}) else null, ownerName = "Matt")
                }
            }
            SyncCard(state, onOpenAccounts = {}, onFix = if (state.canManageBanks) ({}) else null, ownerName = "Matt")
        }
    }

    private fun overviewSnap(name: String, state: OverviewUiState) {
        for (look in Look.entries) paparazzi.snap(name, look) { OverviewCards(state) }
    }

    @Test fun overviewCollapsed() = overviewSnap("overview_banks_collapsed", overview(allFine))
    @Test fun overviewExpanded() = overviewSnap("overview_banks_expanded", overview(allFine, OverviewUiState(banksExpanded = true)))
    @Test fun overviewReauth() = overviewSnap("overview_banks_reauth", overview(data.connections))
    @Test fun overviewReauthTwo() = overviewSnap("overview_banks_reauth_two", overview(twoReauth))
    @Test fun overviewMemberReauth() = overviewSnap(
        "overview_banks_member_reauth",
        overview(data.connections, OverviewUiState(canManageBanks = false, isMember = true, familyOwnerName = "Matt")),
    )

    private fun accountsSnap(name: String, looks: List<Look> = Look.entries, state: () -> com.qualityspend.app.feature.accounts.AccountsUiState) {
        val s = state()
        for (look in looks) paparazzi.snap(name, look) { AccountsScreen(s, {}, {}, {}) }
    }

    @Test fun accountsCollapsed() = accountsSnap("accounts_banks_collapsed") { previewAccountsState(data, connections = allFine) }
    @Test fun accountsExpanded() = accountsSnap("accounts_banks_expanded") { previewAccountsState(data, banksExpanded = true) }
    @Test fun accountsReauth() = accountsSnap("accounts_banks_reauth") { previewAccountsState(data) }
    @Test fun accountsMemberReauth() = accountsSnap("accounts_banks_member_reauth") { previewAccountsState(data, member = true, connections = twoReauth) }
    @Test fun accountsBankChecked() = accountsSnap("accounts_banks_bank_checked") {
        previewAccountsState(data, banksExpanded = true, connections = bankChecked)
    }
    @Test fun accountsSyncing() = accountsSnap("accounts_banks_syncing") { previewAccountsState(data, syncingAll = true) }
}
