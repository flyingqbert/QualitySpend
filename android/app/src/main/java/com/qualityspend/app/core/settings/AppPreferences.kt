package com.qualityspend.app.core.settings

import com.qualityspend.app.feature.budgets.BudgetsView
import com.qualityspend.app.feature.budgets.BudgetsViewMemory
import androidx.datastore.preferences.core.booleanPreferencesKey
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.qualityspend.shared.display.AccountsDisplay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import com.qualityspend.shared.display.HiddenAmounts
import java.util.UUID
import com.qualityspend.shared.prefs.AppLockStore
import com.qualityspend.shared.prefs.BanksExpandedStore
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.shared.prefs.SpendingGraphStore
import com.qualityspend.shared.prefs.PushTokenRegistration
import com.qualityspend.shared.prefs.PushTokenStore
import com.qualityspend.shared.prefs.NotificationPermissionStore
import com.qualityspend.shared.prefs.PendingGuidesStore
import androidx.datastore.preferences.core.longPreferencesKey
import kotlin.time.Instant
import kotlinx.coroutines.flow.distinctUntilChanged

private val Context.qsDataStore: DataStore<Preferences> by preferencesDataStore(name = "qualityspend")

/**
 * Small per-install settings in DataStore (excluded from backup; see data_extraction_rules.xml).
 *
 * - **Device id**: a random UUID made on first launch and kept for the life of the install. The
 *   backend keys sessions on it (`X-Device-Id`), so "Sign out" on another device can target this one.
 * - **Dev user** (debug only): the `<name>` in `Bearer dev-<name>`.
 * - **Server URL override** (dev sign-in builds only): replaces `BuildConfig.API_BASE_URL` (e.g. a LAN machine).
 * - **Pending email**: the address an email sign-in link was sent to, needed to finish the sign-in.
 * - **Budgets view**: Spending, Saving or Bills, whichever was shown last.
 * - **Budgeted only**: Budgets' spending bar shows only categories with budgets (default off).
 * - **Hide balances**: mask bank balances and retirement amounts on this device ([HiddenAmounts]).
 * - **Collapsed account groups**: the "Accounts in QualitySpend" groups closed on this device ([AccountGroupsStore]).
 * - **Banks summary open**: the connected banks summary expanded on Overview / Accounts ([BanksExpandedStore], shared contract).
 * - **Spending graph**: which graph Overview's Spent card shows ([SpendingGraphStore], shared contract).
 * - **Push token registration**: the token, time and device row last registered ([PushTokenStore], shared contract;
 *   cleared at sign-out).
 * - **Notification permission asked**: this install has asked the OS once ([NotificationPermissionStore], shared contract;
 *   kept at sign-out; nothing here is backed up, see `data_extraction_rules.xml`).
 * - **Pending guides**: walkthroughs a person left whose "seen" the server hasn't confirmed ([PendingGuidesStore], shared
 *   contract; a string set per person id, kept at sign-out).
 * - **App lock**: whether opening the app asks for the phone's screen lock ([AppLockStore], shared contract; default off,
 *   kept at sign-out).
 * - **Developer options on**: Accounts › Developer options turned on with 7 taps on the version line ([DevOptionsStore];
 *   per device, kept at sign-out).
 */
class AppPreferences(private val store: DataStore<Preferences>) :
    BudgetsViewMemory, HideBalancesStore, AccountGroupsStore, BanksExpandedStore, SpendingGraphStore, PushTokenStore,
    NotificationPermissionStore, PendingGuidesStore, DevOptionsStore, AppLockStore {
    constructor(context: Context) : this(context.applicationContext.qsDataStore)

    /** Returns the persisted device id, creating it on first call. */
    suspend fun deviceId(): String {
        store.data.first()[DEVICE_ID]?.let { return it }
        var id = ""
        store.edit { prefs ->
            id = prefs[DEVICE_ID] ?: UUID.randomUUID().toString().also { prefs[DEVICE_ID] = it }
        }
        return id
    }

    val devUser: Flow<String?> = store.data.map { it[DEV_USER] }
    suspend fun devUserNow(): String? = devUser.first()
    suspend fun setDevUser(name: String?) = store.edit { if (name == null) it.remove(DEV_USER) else it[DEV_USER] = name }

    suspend fun baseUrlOverride(): String? = store.data.first()[BASE_URL]
    suspend fun setBaseUrlOverride(url: String?) = store.edit { if (url.isNullOrBlank()) it.remove(BASE_URL) else it[BASE_URL] = url.trim() }

    suspend fun pendingEmail(): String? = store.data.first()[PENDING_EMAIL]
    suspend fun setPendingEmail(email: String?) = store.edit { if (email == null) it.remove(PENDING_EMAIL) else it[PENDING_EMAIL] = email }

    override suspend fun view(): BudgetsView {
        val prefs = store.data.first()
        return prefs[BUDGETS_VIEW]?.let { v -> BudgetsView.entries.firstOrNull { it.name == v } }
            // Before Bills: the Saving yes/no.
            ?: if (prefs[BUDGETS_SAVING] == true) BudgetsView.Saving else BudgetsView.Spending
    }
    override suspend fun setView(view: BudgetsView) { store.edit { it[BUDGETS_VIEW] = view.name } }

    override suspend fun budgetedOnly(): Boolean = store.data.first()[BUDGETED_ONLY] == true
    override suspend fun setBudgetedOnly(on: Boolean) { store.edit { if (on) it[BUDGETED_ONLY] = true else it.remove(BUDGETED_ONLY) } }

    /** Null until DataStore has been read (callers treat that as hidden), then the setting (default off). */
    override val hideBalances: Flow<Boolean?> =
        store.data.map<Preferences, Boolean?> { it[HIDE_BALANCES] ?: HiddenAmounts.PREF_DEFAULT }.onStart { emit(null) }
    override suspend fun setHideBalances(hide: Boolean) { store.edit { it[HIDE_BALANCES] = hide } }

    /** Null until DataStore has been read, then the setting (default off). */
    override val appLock: Flow<Boolean?> = store.data.map<Preferences, Boolean?> { it[APP_LOCK] == true }.onStart { emit(null) }.distinctUntilChanged()
    override suspend fun setAppLock(on: Boolean) { store.edit { it[APP_LOCK] = on } }

    override val collapsedAccountGroups: Flow<Set<String>> = store.data.map { it[COLLAPSED_GROUPS] ?: emptySet() }
    override suspend fun toggleAccountGroup(key: String) {
        store.edit { val now = it[COLLAPSED_GROUPS] ?: emptySet(); it[COLLAPSED_GROUPS] = if (key in now) now - key else now + key }
    }

    override fun isExpanded(screen: BanksScreen): Flow<Boolean> =
        store.data.map { screen.id in (it[BANKS_EXPANDED] ?: emptySet()) }.distinctUntilChanged()
    override suspend fun setExpanded(screen: BanksScreen, expanded: Boolean) {
        store.edit { val now = it[BANKS_EXPANDED] ?: emptySet(); it[BANKS_EXPANDED] = if (expanded) now + screen.id else now - screen.id }
    }

    override val spendingGraph: Flow<SpendingGraph> = store.data.map { SpendingGraph.of(it[SPENDING_GRAPH]) }.distinctUntilChanged()
    override suspend fun setSpendingGraph(graph: SpendingGraph) { store.edit { it[SPENDING_GRAPH] = graph.id } }

    override val requestedOnce: Flow<Boolean> = store.data.map { it[PERMISSION_REQUESTED] == true }.distinctUntilChanged()
    override suspend fun setRequestedOnce() { store.edit { it[PERMISSION_REQUESTED] = true } }

    override fun pending(personId: String): Flow<Set<String>> =
        store.data.map { it[pendingKey(personId)] ?: emptySet() }.distinctUntilChanged()
    override suspend fun add(personId: String, guide: String) {
        store.edit { val key = pendingKey(personId); it[key] = (it[key] ?: emptySet()) + guide }
    }
    override suspend fun remove(personId: String, guide: String) {
        store.edit {
            val key = pendingKey(personId)
            val left = (it[key] ?: emptySet()) - guide
            if (left.isEmpty()) it.remove(key) else it[key] = left
        }
    }
    private fun pendingKey(personId: String) = stringSetPreferencesKey(PendingGuidesStore.PREF_KEY_PREFIX + personId)

    override val devOptionsOn: Flow<Boolean> = store.data.map { it[DEV_OPTIONS] == true }.distinctUntilChanged()
    override suspend fun setDevOptionsOn(on: Boolean) { store.edit { if (on) it[DEV_OPTIONS] = true else it.remove(DEV_OPTIONS) } }

    override suspend fun registration(): PushTokenRegistration? {
        val prefs = store.data.first()
        val token = prefs[PUSH_TOKEN] ?: return null
        val at = prefs[PUSH_AT] ?: return null
        val device = prefs[PUSH_DEVICE] ?: return null
        return PushTokenRegistration(token, Instant.fromEpochMilliseconds(at), device)
    }
    override suspend fun setRegistration(registration: PushTokenRegistration) {
        store.edit {
            it[PUSH_TOKEN] = registration.token
            it[PUSH_AT] = registration.registeredAt.toEpochMilliseconds()
            it[PUSH_DEVICE] = registration.deviceId
        }
    }
    override suspend fun clearRegistration() { store.edit { it.remove(PUSH_TOKEN); it.remove(PUSH_AT); it.remove(PUSH_DEVICE) } }

    private companion object {
        val APP_LOCK = booleanPreferencesKey(AppLockStore.PREF_KEY)
        val DEV_OPTIONS = booleanPreferencesKey(DevOptionsStore.PREF_KEY)
        val PERMISSION_REQUESTED = booleanPreferencesKey(NotificationPermissionStore.PREF_KEY)
        val PUSH_TOKEN = stringPreferencesKey(PushTokenStore.TOKEN_KEY)
        val PUSH_AT = longPreferencesKey(PushTokenStore.AT_KEY)
        val PUSH_DEVICE = stringPreferencesKey(PushTokenStore.DEVICE_KEY)
        val SPENDING_GRAPH = stringPreferencesKey(SpendingGraphStore.PREF_KEY)
        val BANKS_EXPANDED = stringSetPreferencesKey(BanksExpandedStore.PREF_KEY)
        val HIDE_BALANCES = booleanPreferencesKey(HiddenAmounts.PREF_KEY)
        val COLLAPSED_GROUPS = stringSetPreferencesKey(AccountsDisplay.COLLAPSED_GROUPS_PREF_KEY)
        val BUDGETS_SAVING = booleanPreferencesKey("budgets_shows_saving")
        val BUDGETS_VIEW = stringPreferencesKey("budgets_view")
        val BUDGETED_ONLY = booleanPreferencesKey("budgets_bar_budgeted_only")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEV_USER = stringPreferencesKey("dev_user")
        val BASE_URL = stringPreferencesKey("base_url_override")
        val PENDING_EMAIL = stringPreferencesKey("pending_email_link_address")
    }
}

/** The per-device Hide balances setting (AppPreferences in the app; a fake in tests). */
interface HideBalancesStore {
    /** Null until read, then on/off. */
    val hideBalances: Flow<Boolean?>
    suspend fun setHideBalances(hide: Boolean)
}

/**
 * The "Accounts in QualitySpend" groups closed on this device ([com.qualityspend.shared.display.AccountGroup.key]s;
 * none stored = every group open). AppPreferences in the app; [MemoryAccountGroupsStore] in tests and previews.
 */
interface AccountGroupsStore {
    val collapsedAccountGroups: Flow<Set<String>>
    suspend fun toggleAccountGroup(key: String)
}

class MemoryAccountGroupsStore(initial: Set<String> = emptySet()) : AccountGroupsStore {
    val value = MutableStateFlow(initial)
    override val collapsedAccountGroups: Flow<Set<String>> = value
    override suspend fun toggleAccountGroup(key: String) = value.update { if (key in it) it - key else it + key }
}

/**
 * Accounts › Developer options on a production build (design/onboarding/plan.md §9): on after 7 taps on Accounts' version
 * line, off with the screen's Show developer options switch. Per device; kept at sign-out. Debug builds always show it.
 */
interface DevOptionsStore {
    val devOptionsOn: Flow<Boolean>
    suspend fun setDevOptionsOn(on: Boolean)

    companion object {
        const val PREF_KEY = "dev_options_on"
    }
}

class MemoryDevOptionsStore(initial: Boolean = false) : DevOptionsStore {
    val value = MutableStateFlow(initial)
    override val devOptionsOn: Flow<Boolean> = value
    override suspend fun setDevOptionsOn(on: Boolean) { value.value = on }
}
