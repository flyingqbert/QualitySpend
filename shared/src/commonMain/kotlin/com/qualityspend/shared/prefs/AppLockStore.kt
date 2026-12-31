package com.qualityspend.shared.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Per device (design/app-lock/mobile.md): whether App lock is on. [appLock] is null until storage has been read (show
 * plain ground, never content); nothing stored = off. **Kept at sign-out**: otherwise signing out and in again would
 * open the app. Android: `AppPreferences` (DataStore boolean under [PREF_KEY]); iOS: `UserDefaults`, same key.
 * No web version. [MemoryAppLockStore] for tests and previews.
 */
interface AppLockStore {
    val appLock: Flow<Boolean?>
    suspend fun setAppLock(on: Boolean)

    companion object {
        const val PREF_KEY = "app_lock"
    }
}

/** In-memory [AppLockStore] (tests, previews). [initial] null: not read yet, until [load] or a write. */
class MemoryAppLockStore(initial: Boolean? = false) : AppLockStore {
    override val appLock = MutableStateFlow(initial)
    override suspend fun setAppLock(on: Boolean) { appLock.value = on }

    /** The storage read finishes with [stored]; a value already there wins. */
    fun load(stored: Boolean) { appLock.update { it ?: stored } }
}
