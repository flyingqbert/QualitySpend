package com.qualityspend.shared.di

import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.prefs.PendingGuidesStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.koin.core.component.KoinComponent
import platform.Foundation.NSUserDefaults

/**
 * iOS's [PendingGuidesStore] (design/onboarding/plan.md §1.3): `UserDefaults`, one string array per person under
 * [PendingGuidesStore.PREF_KEY_PREFIX] + person id, as Android's DataStore. Written synchronously, so the entry is on
 * disk before the `PUT` starts. Kept at sign-out.
 */
class UserDefaultsPendingGuidesStore(private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults) : PendingGuidesStore {
    private val changes = MutableStateFlow(0)

    override fun pending(personId: String): Flow<Set<String>> = changes.map { pendingNow(personId) }.distinctUntilChanged()

    override suspend fun add(personId: String, guide: String) = write(personId, pendingNow(personId) + guide)

    override suspend fun remove(personId: String, guide: String) = write(personId, pendingNow(personId) - guide)

    /** [personId]'s pending guides, read now (the shell's `welcomeDue` check). */
    fun pendingNow(personId: String): Set<String> =
        defaults.stringArrayForKey(key(personId))?.filterIsInstance<String>()?.toSet().orEmpty()

    private fun write(personId: String, guides: Set<String>) {
        if (guides.isEmpty()) defaults.removeObjectForKey(key(personId)) else defaults.setObject(guides.sorted(), key(personId))
        changes.update { it + 1 }
    }

    private fun key(personId: String) = PendingGuidesStore.PREF_KEY_PREFIX + personId
}

/**
 * The walkthrough pieces Swift reads synchronously: this device's pending guides for a person, from whichever graph
 * runs ([startQualitySpend]'s `UserDefaults` store, or the fake graph's [FakeBackend.pendingGuides]).
 */
class IosGuides : KoinComponent {
    fun pendingNow(personId: String): Set<String> {
        val koin = getKoin()
        koin.getOrNull<UserDefaultsPendingGuidesStore>()?.let { return it.pendingNow(personId) }
        return koin.getOrNull<FakeBackend>()?.pendingGuides?.all?.value?.get(personId).orEmpty()
    }
}
