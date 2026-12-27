package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.repo.withSettings
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.repo.LatestWinsSaves
import com.qualityspend.shared.model.SyncResult
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.DevResetOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeConnectionsRepository(private val b: FakeBackend) : ConnectionsRepository {
    private val flow = MutableStateFlow(Loadable(b.connections.value))
    override val connections: StateFlow<Loadable<List<Connection>>> = flow.asStateFlow()
    private fun publish() { flow.update { Loadable(b.connections.value) } }

    override suspend fun refresh() = ok(b.connections.value).also { publish() }
    override suspend fun createLinkToken(fixItemId: String?, androidPackageName: String?) = ok("link-sandbox-fake")
    override suspend fun exchange(
        publicToken: String,
        institutionId: String?,
        institutionName: String?,
        accounts: List<com.qualityspend.shared.api.LinkedAccountDto>,
    ): ApiResult<Connection> {
        val c = Connection(b.newId("item"), institutionName, ConnectionStatus.Connected, b.data.now, true, emptyList())
        b.connections.update { it + c }
        publish()
        return ok(c)
    }
    override suspend fun syncNow(itemId: String): ApiResult<SyncResult> {
        val c = b.connections.value.firstOrNull { it.id == itemId } ?: return ApiResult.Err(AppError.NotFound())
        if (c.status == ConnectionStatus.NeedsReauth) return ApiResult.Err(AppError.NeedsReauth(itemId))
        return ok(SyncResult(0, 0, 0))
    }
    override suspend fun syncAll(): ApiResult<SyncResult> = b.takeFailure()?.let { ApiResult.Err(it) } ?: ok(SyncResult(0, 0, 0))
    override suspend fun reauthComplete(itemId: String): ApiResult<Connection> {
        b.connections.update { l -> l.map { if (it.id == itemId) it.copy(status = ConnectionStatus.Connected, lastSyncedAt = b.data.now) else it } }
        publish()
        return ok(b.connections.value.first { it.id == itemId })
    }
    override suspend fun remove(itemId: String): ApiResult<Unit> {
        val gone = b.connections.value.filter { it.id == itemId }.flatMap { c -> c.accounts.map { it.id } }.toSet()
        b.connections.update { l -> l.filterNot { it.id == itemId } }
        // Like the server (ON DELETE SET NULL): goals in those accounts keep their history but lose the account.
        b.goalList.update { l -> l.map { if (it.accountId in gone) it.copy(accountId = null) else it } }
        publish()
        return ok(Unit)
    }
    override suspend fun devResetAndResync(removeRules: Boolean, removeLabels: Boolean): ApiResult<DevResetOutcome> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        // The fake "re-syncs" the same sample rows; only rules and labels actually go.
        if (removeRules) b.rules.value = emptyList()
        if (removeLabels) b.labels.value = emptyList()
        val n = b.visibleTxns().size
        return ok(DevResetOutcome(removed = n, added = n, failedConnections = 0))
    }
    override suspend fun setAccountShown(accountId: String, shown: Boolean) = editAccount(accountId) { it.copy(shown = shown) }
    override suspend fun setAccountInOverview(accountId: String, inOverview: Boolean) = editAccount(accountId) { it.copy(inOverview = inOverview) }
    override suspend fun setPendingReversed(accountId: String, reversed: Boolean) = editAccount(accountId) { it.copy(pendingReversed = reversed) }

    private val planSaves = LatestWinsSaves<Plan529?>()

    /** Like the real repository: optimistic, serialized and latest-wins; [FakeBackend.planSaveGate] holds the "request". */
    override suspend fun setPlan529(accountId: String, plan: Plan529?): ApiResult<Unit> {
        val account = flow.value.value?.flatMap { it.accounts }?.firstOrNull { it.id == accountId } ?: return ApiResult.Err(AppError.NotFound())
        return planSaves.save(
            key = accountId,
            value = plan,
            shown = account.plan529,
            show = { p -> flow.update { l -> l.copy(value = l.value?.map { c -> c.copy(accounts = c.accounts.map { if (it.id == accountId) it.copy(plan529 = p) else it }) }) } },
            send = { p ->
                b.planSaveGate?.await()
                b.takeFailure()?.let { ApiResult.Err(it) } ?: run {
                    b.connections.update { l -> l.map { c -> c.copy(accounts = c.accounts.map { if (it.id == accountId) it.copy(plan529 = p) else it }) } }
                    ok(p)
                }
            },
            confirmedFrom = { it },
            onConfirmed = { publish() },
        )
    }

    /** Like the real repository: the account's settings save queue; [FakeBackend.failNext] fails a save (rolled back). */
    private val settingsSaves = com.qualityspend.shared.repo.AccountSettingsQueue(
        send = { id, u ->
            b.settingsSaveGate?.await()
            b.takeFailure()?.let { ApiResult.Err(it) } ?: run {
                b.settingsSent += u
                b.connections.update { l ->
                    l.map { c ->
                        c.copy(
                            accounts = c.accounts.map { a ->
                                if (a.id != id) a else a.copy(
                                    creditAlertLeftCents = if (u.clearCreditAlert) null else u.creditAlertLeftCents ?: a.creditAlertLeftCents,
                                    lowBalanceCents = if (u.clearLowBalance) null else u.lowBalanceCents ?: a.lowBalanceCents,
                                    manualCreditLimit = if (u.clearCreditLimit) null else u.creditLimitCents?.let(::Money) ?: a.manualCreditLimit,
                                )
                            },
                        )
                    }
                }
                ok(b.connections.value.flatMap { it.accounts }.first { it.id == id })
            }
        },
        show = { id, v ->
            flow.update { l -> l.copy(value = l.value?.map { c -> c.copy(accounts = c.accounts.map { if (it.id == id) it.withSettings(v) else it }) }) }
        },
        current = { true },
    )

    private suspend fun queueSetting(accountId: String, save: com.qualityspend.shared.repo.AccountSettingSave): ApiResult<Unit> {
        val account = flow.value.value?.flatMap { it.accounts }?.firstOrNull { it.id == accountId } ?: return ApiResult.Err(AppError.NotFound())
        return settingsSaves.save(accountId, 0, com.qualityspend.shared.repo.AccountSettingValues.of(account), save)
    }

    override suspend fun setCreditLimit(accountId: String, limit: Money?): ApiResult<Unit> =
        queueSetting(accountId, com.qualityspend.shared.repo.AccountSettingSave.Limit(limit?.cents))

    override suspend fun setBalanceAlert(accountId: String, kind: BalanceAlertKind, cents: Long?): ApiResult<Unit> = queueSetting(
        accountId,
        if (cents == null) com.qualityspend.shared.repo.AccountSettingSave.AlertOff(kind) else com.qualityspend.shared.repo.AccountSettingSave.AlertOn(kind, cents),
    )

    override suspend fun saveBalanceAlertAmount(accountId: String, kind: BalanceAlertKind, cents: Long): ApiResult<Unit> =
        queueSetting(accountId, com.qualityspend.shared.repo.AccountSettingSave.AlertAmount(kind, cents))

    private fun editAccount(accountId: String, f: (Account) -> Account): ApiResult<Account> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (b.connections.value.none { c -> c.accounts.any { it.id == accountId } }) return ApiResult.Err(AppError.NotFound())
        b.connections.update { l -> l.map { c -> c.copy(accounts = c.accounts.map { if (it.id == accountId) f(it) else it }) } }
        publish()
        b.txnsChanged()
        return ok(b.connections.value.flatMap { it.accounts }.first { it.id == accountId })
    }
}
