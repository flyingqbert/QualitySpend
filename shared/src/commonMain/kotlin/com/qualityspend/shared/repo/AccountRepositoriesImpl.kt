package com.qualityspend.shared.repo

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.api.DevResetRequest
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.SyncResult
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.prefs.MemoryPendingGuidesStore
import com.qualityspend.shared.prefs.PendingGuidesStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Receives Unauthorized / DeviceSignedOut / AccountDeleted / NotInvited from the API client. */
internal class SessionEvents {
    val flow = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)
    fun signedOut(reason: AppError) { flow.tryEmit(SessionEvent.SignedOut(reason)) }
}

internal class SessionRepositoryImpl(
    private val api: QualitySpendApi,
    private val coordinator: CacheCoordinator,
    sessionEvents: SessionEvents,
    private val guides: SeenGuides = SeenGuides(coordinator),
    private val pendingGuides: PendingGuidesStore = MemoryPendingGuidesStore(),
    /** Where pending guides are re-sent after a `me` load; null (tests) sends them before [refreshMe] returns. */
    private val scope: CoroutineScope? = null,
) : SessionRepository {
    private val _me = MutableStateFlow(Loadable<Me>())
    private val _devices = MutableStateFlow(Loadable<List<Device>>())
    override val me: StateFlow<Loadable<Me>> = _me.asStateFlow()
    override val devices: StateFlow<Loadable<List<Device>>> = _devices.asStateFlow()
    override val events: SharedFlow<SessionEvent> = sessionEvents.flow.asSharedFlow()

    init {
        coordinator.onClear {
            _me.value = Loadable()
            _devices.value = Loadable()
        }
        guides.onSeen(::applyGuides)
    }

    private fun applyGuides() = _me.update { l -> l.copy(value = l.value?.let(guides::applyTo)) }

    override suspend fun refreshMe(): ApiResult<Me> {
        val r = _me.loadFrom(coordinator) { api.me().map { guides.applyTo(it.toDomain()) } }
        if (r !is ApiResult.Ok) return r.also { applyGuides() }
        // Guides closed on an earlier run whose save never landed: seen here at once, and sent again (§7.1).
        val person = r.value.userId
        val pending = pendingGuides.pending(person).first()
        pending.forEach(guides::add)
        applyGuides()
        if (pending.isNotEmpty()) {
            val resend: suspend () -> Unit = { pending.forEach { send(person, it) } }
            if (scope != null) scope.launch { resend() } else resend()
        }
        return ApiResult.Ok(guides.applyTo(r.value))
    }

    override suspend fun markGuideSeen(guide: String): ApiResult<Unit> {
        val person = _me.value.value?.userId
        // On disk first, so nothing after this (a crash, a failed save) can open it again.
        if (person != null) pendingGuides.add(person, guide)
        guides.add(guide)
        return send(person, guide)
    }

    /**
     * One `PUT /v1/me/guides/{guide}` under design/onboarding/plan.md §7.1: 2xx clears [person]'s pending entry; 400 (an
     * older server that doesn't know the guide) clears it too and counts as saved; 401, offline and 5xx keep it for the
     * next `me` load.
     */
    private suspend fun send(person: String?, guide: String): ApiResult<Unit> {
        val r = api.markGuideSeen(guide)
        val settled = r is ApiResult.Ok || (r is ApiResult.Err && r.error is AppError.Validation)
        if (settled && person != null) pendingGuides.remove(person, guide)
        return if (settled) ApiResult.Ok(Unit) else r
    }

    override suspend fun refreshDevices(): ApiResult<List<Device>> =
        _devices.loadFrom(coordinator) { api.devices().map { list -> list.map { it.toDomain() } } }

    override suspend fun signOutDevice(id: String): ApiResult<Unit> {
        val generation = coordinator.generation
        val before = _devices.value.value
        _devices.update { it.copy(value = before?.filterNot { d -> d.id == id }) }
        val r = api.signOutDevice(id)
        // Already signed out (by another device, or idle expiry): that's what was asked for, so the row stays gone.
        if (r is ApiResult.Err && r.error is AppError.NotFound) return ApiResult.Ok(Unit)
        if (r is ApiResult.Err && before != null && coordinator.generation == generation) _devices.update { it.copy(value = before) }
        return r
    }

    override suspend fun signOutOtherDevices(platform: DevicePlatform?): ApiResult<Int> {
        val generation = coordinator.generation
        val before = _devices.value.value
        _devices.update {
            it.copy(value = before?.filter { d -> d.current || (platform != null && DevicePlatform.fromWire(d.platform) != platform) })
        }
        val r = api.signOutOtherDevices(platform).map { it.signedOut }
        if (coordinator.generation != generation) return r
        when (r) {
            is ApiResult.Err -> if (before != null) _devices.update { it.copy(value = before) }
            // The server's count is the truth (some may have been signed out already); the refresh reconciles the list.
            is ApiResult.Ok -> refreshDevices()
        }
        return r
    }

    override suspend fun deleteAccount(): ApiResult<Unit> = api.deleteAccount()

    override fun clear() = coordinator.clearAll()
}

internal class ConnectionsRepositoryImpl(
    private val api: QualitySpendApi,
    private val store: TransactionStore,
    private val coordinator: CacheCoordinator,
    private val scope: CoroutineScope,
    /** Waits between checks on a bank just linked; see [watchFirstSync]. */
    private val firstSyncChecks: List<Duration> = FIRST_SYNC_CHECKS,
) : ConnectionsRepository {
    private val _connections = MutableStateFlow(Loadable<List<Connection>>())
    override val connections: StateFlow<Loadable<List<Connection>>> = _connections.asStateFlow()

    init {
        coordinator.onClear { _connections.value = Loadable() }
    }

    /**
     * Like `loadFrom`, but the commit goes through [accountSaves]: a 529 plan or alert level with a save pending, or one that changed on
     * screen after the fetch started, keeps what's on screen rather than the server's possibly older copy.
     */
    override suspend fun refresh(): ApiResult<List<Connection>> {
        val generation = coordinator.generation
        val since = accountSaves.stamp()
        _connections.startLoading()
        val r = api.connections().map { l -> l.map { it.toDomain() } }
        if (coordinator.generation != generation) return r
        return when (r) {
            is ApiResult.Ok -> accountSaves.commit(since) { keep ->
                if (coordinator.generation != generation) return@commit r
                val accounts = _connections.value.value.orEmpty().flatMap { it.accounts }.associateBy { it.id }
                val merged = r.value.map { c ->
                    c.copy(
                        accounts = c.accounts.map { a ->
                            val shown = accounts[a.id] ?: return@map a
                            var m = a
                            if (a.id in keep) m = m.copy(plan529 = shown.plan529)
                            if (AlertField.Credit.key(a.id) in keep) m = m.copy(creditAlertPercent = shown.creditAlertPercent)
                            if (AlertField.Low.key(a.id) in keep) m = m.copy(lowBalanceCents = shown.lowBalanceCents)
                            m
                        },
                    )
                }
                _connections.loaded(merged)
                ApiResult.Ok(merged)
            }
            is ApiResult.Err -> r.also { _connections.failed(it.error) }
        }
    }

    /** The two balance alert levels, each its own latest-wins key per account (the percent is held as a Long). */
    private enum class AlertField {
        Credit, Low;

        fun key(accountId: String) = "$accountId/${name.lowercase()}"
        fun read(a: Account): Long? = if (this == Credit) a.creditAlertPercent?.toLong() else a.lowBalanceCents
        fun write(a: Account, v: Long?): Account = if (this == Credit) a.copy(creditAlertPercent = v?.toInt()) else a.copy(lowBalanceCents = v)
        fun update(v: Long?): AccountUpdate = if (this == Credit) {
            if (v == null) AccountUpdate(clearCreditAlert = true) else AccountUpdate(creditAlertPercent = v.toInt())
        } else {
            if (v == null) AccountUpdate(clearLowBalance = true) else AccountUpdate(lowBalanceCents = v)
        }
    }


    override suspend fun setCreditAlert(accountId: String, percent: Int?): ApiResult<Unit> = saveAlert(accountId, AlertField.Credit, percent?.toLong())

    override suspend fun setLowBalanceAlert(accountId: String, cents: Long?): ApiResult<Unit> = saveAlert(accountId, AlertField.Low, cents)

    // Only the account's level changes; nothing counted moves, so no reload.
    private suspend fun saveAlert(accountId: String, field: AlertField, value: Long?): ApiResult<Unit> {
        val account = _connections.value.value?.flatMap { it.accounts }?.firstOrNull { it.id == accountId }
            ?: return ApiResult.Err(AppError.NotFound())
        val shown = field.read(account)
        if (value == shown) return ApiResult.Ok(Unit)
        val generation = coordinator.generation
        return accountSaves.save(
            key = field.key(accountId),
            value = value,
            shown = shown,
            show = { v -> if (coordinator.generation == generation) setAccount(accountId) { field.write(it, v as Long?) } },
            send = { v -> api.updateAccount(accountId, field.update(v as Long?)).map { it.toDomain() } },
            confirmedFrom = { field.read(it) },
            // Only this field: the response's other fields may be older than another pending save's.
            onConfirmed = { a -> if (coordinator.generation == generation) setAccount(accountId) { field.write(it, field.read(a)) } },
        )
    }

    /**
     * Every per-account save that's latest-wins: the 529 plan (keyed by the account id) and the two alert levels
     * ([AlertField.key]). One book, so a refresh keeps every pending or newer on-screen value in one atomic commit.
     */
    private val accountSaves = LatestWinsSaves<Any?>()

    // Only the account's plan changes; nothing counted moves, so no reload.
    override suspend fun setPlan529(accountId: String, plan: Plan529?): ApiResult<Unit> {
        val account = _connections.value.value?.flatMap { it.accounts }?.firstOrNull { it.id == accountId }
            ?: return ApiResult.Err(AppError.NotFound())
        // A sign-out (or joining a family) in between drops the cache: nothing from this save may write into the next one.
        val generation = coordinator.generation
        return accountSaves.save(
            key = accountId,
            value = plan,
            shown = account.plan529,
            show = { p -> if (coordinator.generation == generation) setAccount(accountId) { it.copy(plan529 = p as Plan529?) } },
            send = { v ->
                val p = v as Plan529?
                api.updateAccount(accountId, if (p == null) AccountUpdate(clearPlan529 = true) else AccountUpdate(plan529 = p.toDto()))
                    .map { it.toDomain() }
            },
            confirmedFrom = { it.plan529 },
            onConfirmed = { a -> if (coordinator.generation == generation) setAccount(accountId) { a } },
        )
    }

    override suspend fun createLinkToken(fixItemId: String?, androidPackageName: String?): ApiResult<String> =
        api.linkToken(LinkTokenRequest(fixItemId, androidPackageName)).map { it.linkToken }

    override suspend fun exchange(
        publicToken: String,
        institutionId: String?,
        institutionName: String?,
        accounts: List<com.qualityspend.shared.api.LinkedAccountDto>,
    ): ApiResult<Connection> =
        api.exchange(ExchangeRequest(publicToken, institutionId, institutionName, accounts)).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) {
                upsert(r.value)
                dataArrived()
                watchFirstSync(r.value)
            }
        }

    /**
     * The server answers an exchange before its first sync of the new bank finishes (in the background, about a
     * second for Sandbox, longer for a real bank), so the reload [exchange] starts finds nothing yet and no screen
     * would learn when the transactions land. Until the bank has synced with its history ready, check it on
     * [firstSyncChecks]: each time its `lastSyncedAt` moves, refresh the banks and reload what counts transactions.
     * After the last check, foreground refreshes and Sync now take over.
     */
    private fun watchFirstSync(linked: Connection) {
        if (linked.lastSyncedAt != null && !linked.historyPending) return
        val generation = coordinator.generation
        scope.launch {
            var seen = linked.lastSyncedAt
            for (wait in firstSyncChecks) {
                delay(wait)
                if (coordinator.generation != generation) return@launch
                val now = (api.connections() as? ApiResult.Ok)?.value?.firstOrNull { it.id == linked.id }?.toDomain() ?: continue
                if (coordinator.generation != generation) return@launch
                if (now.lastSyncedAt != seen) {
                    seen = now.lastSyncedAt
                    refresh()
                    dataArrived()
                }
                if (now.lastSyncedAt != null && !now.historyPending) return@launch
            }
        }
    }

    override suspend fun syncNow(itemId: String): ApiResult<SyncResult> {
        val r = api.syncConnection(itemId).map { it.toDomain() }
        when (r) {
            is ApiResult.Ok -> {
                refresh()
                dataArrived()
            }
            is ApiResult.Err -> if (r.error is AppError.NeedsReauth) setStatus(itemId, ConnectionStatus.NeedsReauth)
        }
        return r
    }

    override suspend fun syncAll(): ApiResult<SyncResult> {
        val items = (_connections.value.value ?: (refresh() as? ApiResult.Ok)?.value).orEmpty()
        var total = SyncResult(0, 0, 0)
        var firstError: AppError? = null
        items.filter { it.status == ConnectionStatus.Connected }.forEach { item ->
            when (val r = api.syncConnection(item.id).map { it.toDomain() }) {
                is ApiResult.Ok -> total = SyncResult(
                    total.added + r.value.added, total.modified + r.value.modified, total.removed + r.value.removed,
                    refreshing = total.refreshing || r.value.refreshing,
                )
                is ApiResult.Err -> {
                    if (r.error is AppError.NeedsReauth) setStatus(item.id, ConnectionStatus.NeedsReauth)
                    if (firstError == null) firstError = r.error
                }
            }
        }
        refresh()
        dataArrived()
        // Offline or signed out: report it. A bank needing re-auth shows on its row instead.
        val err = firstError
        return if (err != null && err !is AppError.NeedsReauth) ApiResult.Err(err) else ApiResult.Ok(total)
    }

    override suspend fun reauthComplete(itemId: String): ApiResult<Connection> =
        api.reauthComplete(itemId).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) {
                upsert(r.value)
                dataArrived()
            }
        }

    override suspend fun remove(itemId: String): ApiResult<Unit> {
        val before = _connections.value.value
        _connections.update { it.copy(value = before?.filterNot { c -> c.id == itemId }) }
        return api.removeConnection(itemId).also { r ->
            when (r) {
                is ApiResult.Ok -> dataArrived()
                is ApiResult.Err -> if (before != null) _connections.update { it.copy(value = before) }
            }
        }
    }

    override suspend fun setAccountShown(accountId: String, shown: Boolean): ApiResult<Account> {
        return updateAccount(accountId, AccountUpdate(shown = shown)) { it.copy(shown = shown) }
    }

    override suspend fun setAccountInOverview(accountId: String, inOverview: Boolean): ApiResult<Account> =
        updateAccount(accountId, AccountUpdate(inOverview = inOverview)) { it.copy(inOverview = inOverview) }

    override suspend fun setPendingReversed(accountId: String, reversed: Boolean): ApiResult<Account> =
        updateAccount(accountId, AccountUpdate(pendingReversed = reversed)) { it.copy(pendingReversed = reversed) }

    // Only the account card changes; nothing counted moves, so no reload.
    override suspend fun setCreditLimit(accountId: String, limit: Money?): ApiResult<Account> =
        updateAccount(accountId, AccountUpdate(creditLimitCents = limit?.cents, clearCreditLimit = limit == null), reload = false) {
            it.copy(manualCreditLimit = limit)
        }

    /** Optimistic: [optimistic] applies at once, the server's copy replaces it, a failure rolls back. */
    private suspend fun updateAccount(accountId: String, update: AccountUpdate, reload: Boolean = true, optimistic: (Account) -> Account): ApiResult<Account> {
        val before = _connections.value.value
        setAccount(accountId, optimistic)
        return api.updateAccount(accountId, update).map { it.toDomain() }.also { r ->
            when (r) {
                is ApiResult.Ok -> {
                    setAccount(accountId) { r.value }
                    if (reload) dataArrived()
                }
                is ApiResult.Err -> if (before != null) _connections.update { it.copy(value = before) }
            }
        }
    }

    private fun setAccount(id: String, f: (Account) -> Account) = _connections.update { l ->
        l.copy(value = l.value?.map { c -> c.copy(accounts = c.accounts.map { if (it.id == id) f(it) else it }) })
    }

    override suspend fun devResetAndResync(removeRules: Boolean, removeLabels: Boolean): ApiResult<DevResetOutcome> =
        api.devReset(DevResetRequest(removeRules, removeLabels))
            .map { DevResetOutcome(it.removed, it.added, it.failedConnections) }
            .also { r ->
                if (r is ApiResult.Ok) {
                    // Every cached row is gone on the server: drop them all, then let lists and budgets reload.
                    store.clear()
                    coordinator.dataChanged()
                    refresh()
                }
            }

    private fun dataArrived() {
        store.markStale()
        coordinator.dataChanged()
    }

    private fun upsert(c: Connection) = _connections.update { l ->
        val list = l.value.orEmpty()
        l.copy(value = if (list.any { it.id == c.id }) list.map { if (it.id == c.id) c else it } else list + c)
    }

    private fun setStatus(id: String, status: ConnectionStatus) = _connections.update { l ->
        l.copy(value = l.value?.map { if (it.id == id) it.copy(status = status) else it })
    }
}

/** About four minutes of checks on a bank just linked: often at first, then every 30 seconds. */
internal val FIRST_SYNC_CHECKS: List<Duration> =
    listOf(2, 3, 5, 8, 12, 20).map { it.seconds } + List(6) { 30.seconds }
