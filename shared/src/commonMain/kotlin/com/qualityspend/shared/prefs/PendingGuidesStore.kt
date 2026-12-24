package com.qualityspend.shared.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Per device, per person (design/onboarding/plan.md §1.3, §7.1): the walkthroughs this person closed whose "seen" the
 * server hasn't confirmed yet. `SessionRepository.markGuideSeen` writes a guide here **before** the `PUT`, so a crash,
 * process death or failed save never reopens it; it's cleared on a 2xx or 400 and retried after every `me` load.
 * Sign-out keeps it (a 401 retries after this person's next sign-in); entries are keyed by person id, so the next
 * person never sends someone else's. Android: `AppPreferences` (a DataStore string set per person, key
 * [PREF_KEY_PREFIX] + person id); iOS: `UserDefaults`, same key; web: `localStorage`. [MemoryPendingGuidesStore] for
 * tests, previews, and until a platform provides one.
 */
interface PendingGuidesStore {
    /** The pending guides for [personId] (empty when none). */
    fun pending(personId: String): Flow<Set<String>>
    suspend fun add(personId: String, guide: String)
    suspend fun remove(personId: String, guide: String)

    companion object {
        const val PREF_KEY_PREFIX = "pending_guides_"
    }
}

/** In-memory [PendingGuidesStore] (tests, previews). Pass the same instance to a new repository to "restart" the app. */
class MemoryPendingGuidesStore(initial: Map<String, Set<String>> = emptyMap()) : PendingGuidesStore {
    val all = MutableStateFlow(initial)
    override fun pending(personId: String): Flow<Set<String>> = all.map { it[personId].orEmpty() }
    override suspend fun add(personId: String, guide: String) = all.update { it + (personId to (it[personId].orEmpty() + guide)) }
    override suspend fun remove(personId: String, guide: String) = all.update { m ->
        val left = m[personId].orEmpty() - guide
        if (left.isEmpty()) m - personId else m + (personId to left)
    }
}
