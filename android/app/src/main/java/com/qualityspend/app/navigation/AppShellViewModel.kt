package com.qualityspend.app.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** State the shell needs across tabs: the Transactions badge (needs-review count). */
class AppShellViewModel(
    private val transactions: TransactionsRepository,
    private val connections: ConnectionsRepository,
) : ViewModel() {

    /** Connections needing re-auth: the Accounts tab gets a warning dot ("Accounts, 1 needs attention"). */
    val needsReauthCount: StateFlow<Int> = connections.connections
        .map { l -> l.value.orEmpty().count { it.status == ConnectionStatus.NeedsReauth } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)


    /** Updates instantly when a transaction is categorized/reviewed anywhere (optimistic queue). */
    val needsReviewCount: StateFlow<Int> = transactions.reviewQueue
        .map { it.count }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), transactions.reviewQueue.value.count)

    init {
        refresh()
    }

    /** Reload the badges (after joining or leaving a family swapped the whole data set). */
    fun refresh() {
        viewModelScope.launch { transactions.refreshReviewQueue() }
        viewModelScope.launch { connections.refresh() }
    }
}
