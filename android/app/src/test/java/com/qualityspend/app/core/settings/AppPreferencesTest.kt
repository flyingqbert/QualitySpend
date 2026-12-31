package com.qualityspend.app.core.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

/** Hide balances pref: null before the first read, off when unset, and kept across a new AppPreferences on the same file. */
class AppPreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun <T> withPrefs(block: suspend (AppPreferences) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("qualityspend.preferences_pb") }
        // Cancel and wait, so the next store on this file doesn't overlap this one.
        return runBlocking { try { block(AppPreferences(store)) } finally { scope.coroutineContext[Job]!!.cancelAndJoin() } }
    }

    @Test fun `null until read, then off when unset`() = withPrefs { prefs ->
        assertEquals(listOf(null, false), prefs.hideBalances.take(2).toList())
    }

    @Test fun `setHideBalances persists across a new AppPreferences`() {
        withPrefs { it.setHideBalances(true) }
        assertEquals(true, withPrefs { prefs -> prefs.hideBalances.first { it != null } })
        withPrefs { it.setHideBalances(false) }
        assertEquals(false, withPrefs { prefs -> prefs.hideBalances.first { it != null } })
    }

    @Test fun `App lock is null until read, off when unset, and persists`() {
        assertEquals(listOf(null, false), withPrefs { it.appLock.take(2).toList() })
        withPrefs { it.setAppLock(true) }
        assertEquals(listOf(null, true), withPrefs { it.appLock.take(2).toList() })
    }

    @Test fun `banks summary open is per screen, collapsed by default, and persists`() {
        val overview = com.qualityspend.shared.prefs.BanksScreen.Overview
        val accounts = com.qualityspend.shared.prefs.BanksScreen.Accounts
        assertEquals(false, withPrefs { it.isExpanded(overview).first() })
        withPrefs { it.setExpanded(accounts, true) }
        assertEquals(listOf(false, true), withPrefs { p -> listOf(p.isExpanded(overview).first(), p.isExpanded(accounts).first()) })
        withPrefs { it.setExpanded(accounts, false) }
        assertEquals(false, withPrefs { it.isExpanded(accounts).first() })
    }

    @Test fun `push token registration persists, keeps its time to the millisecond, and clears without touching the device id`() {
        val reg = com.qualityspend.shared.prefs.PushTokenRegistration("tok", kotlin.time.Instant.fromEpochMilliseconds(1_797_000_000_123), "row-1")
        val deviceId = withPrefs { it.deviceId() }
        assertEquals(null, withPrefs { it.registration() })
        withPrefs { it.setRegistration(reg) }
        assertEquals(reg, withPrefs { it.registration() })
        withPrefs { it.clearRegistration() }
        assertEquals(null, withPrefs { it.registration() })
        assertEquals(deviceId, withPrefs { it.deviceId() })
    }

    @Test fun `pending guides are per person, survive a new AppPreferences, and clear one at a time`() {
        withPrefs { it.add("matt", "welcome"); it.add("matt", "bills"); it.add("kelly", "welcome") }
        assertEquals(setOf("welcome", "bills"), withPrefs { it.pending("matt").first() })
        withPrefs { it.remove("matt", "welcome") }
        assertEquals(setOf("bills"), withPrefs { it.pending("matt").first() })
        assertEquals(setOf("welcome"), withPrefs { it.pending("kelly").first() })
        withPrefs { it.remove("matt", "bills") }
        assertEquals(emptySet(), withPrefs { it.pending("matt").first() })
    }

    @Test fun `budgeted-only spending bar is off by default and persists`() {
        assertEquals(false, withPrefs { it.budgetedOnly() })
        withPrefs { it.setBudgetedOnly(true) }
        assertEquals(true, withPrefs { it.budgetedOnly() })
        withPrefs { it.setBudgetedOnly(false) }
        assertEquals(false, withPrefs { it.budgetedOnly() })
    }

    @Test fun `developer options stay on until switched off`() {
        assertEquals(false, withPrefs { it.devOptionsOn.first() })
        withPrefs { it.setDevOptionsOn(true) }
        assertEquals(true, withPrefs { it.devOptionsOn.first() })
        withPrefs { it.setDevOptionsOn(false) }
        assertEquals(false, withPrefs { it.devOptionsOn.first() })
    }
}
