package com.qualityspend.shared.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The graph on Overview's Spent card, picked from its gear; [id] is what's stored. [title] and [subtitle]: its row in the sheet. */
enum class SpendingGraph(val id: String, val title: String, val subtitle: String) {
    Total("total", "Running total", "This month against last month"),
    Daily("daily", "Daily", "What you spent each day"),
    None("none", "No graph", "Just the total and your budget"),
    ;

    companion object {
        val Default = Total

        /** Nothing stored, or an id this version doesn't know: [Default]. */
        fun of(id: String?): SpendingGraph = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * Which graph the Spent card shows, per device. Android: `AppPreferences` (DataStore string under [PREF_KEY]); web:
 * `spendingGraph.ts` (localStorage, same key and ids, a port); iOS later: `UserDefaults`. [MemorySpendingGraphStore] for
 * tests and previews.
 */
interface SpendingGraphStore {
    val spendingGraph: Flow<SpendingGraph>
    suspend fun setSpendingGraph(graph: SpendingGraph)

    companion object {
        const val PREF_KEY = "spending_graph"
    }
}

/** In-memory [SpendingGraphStore] (tests, previews). */
class MemorySpendingGraphStore(initial: SpendingGraph = SpendingGraph.Default) : SpendingGraphStore {
    override val spendingGraph = MutableStateFlow(initial)
    override suspend fun setSpendingGraph(graph: SpendingGraph) { spendingGraph.value = graph }
}
