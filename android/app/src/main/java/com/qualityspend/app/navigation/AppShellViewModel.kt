package com.qualityspend.app.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** State the shell needs across tabs: the Transactions badge (needs-review count). */
class AppShellViewModel(private val transactions: TransactionsRepository) : ViewModel() {

    /** Updates instantly when a transaction is categorized/reviewed anywhere (optimistic queue). */
    val needsReviewCount: StateFlow<Int> = transactions.reviewQueue
        .map { it.count }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), transactions.reviewQueue.value.count)

    init {
        viewModelScope.launch { transactions.refreshReviewQueue() }
    }
}
