package com.qualityspend.shared.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The screens that show the connected banks summary (2+ connections); [id] is what's stored. */
enum class BanksScreen(val id: String) { Overview("overview"), Accounts("accounts") }

/**
 * Whether the connected banks summary is open, per device and per screen (Overview and Accounts apart). Nothing
 * stored = collapsed. The flag is the only truth: it's kept when the bank count drops to 1, so 2 → 1 → 2 comes back
 * as it was. Android: `AppPreferences` (DataStore string set under [PREF_KEY]); web: `expandedBanks.ts` (localStorage,
 * same key and ids, a port); iOS later: `UserDefaults`. [MemoryBanksExpandedStore] for tests and previews.
 */
interface BanksExpandedStore {
    /** False when nothing is stored for [screen]. */
    fun isExpanded(screen: BanksScreen): Flow<Boolean>
    suspend fun setExpanded(screen: BanksScreen, expanded: Boolean)

    companion object {
        /** A string set of the [BanksScreen.id]s that are open. */
        const val PREF_KEY = "banks_expanded"
    }
}

/** In-memory [BanksExpandedStore] (tests, previews). */
class MemoryBanksExpandedStore(initial: Set<BanksScreen> = emptySet()) : BanksExpandedStore {
    val value = MutableStateFlow(initial)
    override fun isExpanded(screen: BanksScreen): Flow<Boolean> = value.map { screen in it }.distinctUntilChanged()
    override suspend fun setExpanded(screen: BanksScreen, expanded: Boolean) =
        value.update { if (expanded) it + screen else it - screen }
}
