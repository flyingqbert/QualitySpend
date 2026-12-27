package com.qualityspend.app.feature.accounts

import com.qualityspend.shared.display.AccountsPeek
import com.qualityspend.shared.display.accountSettingsModel
import com.qualityspend.shared.display.shownDeviceGroups

import com.qualityspend.shared.display.shownAccountCount
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.app.core.auth.DeleteAccount
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.R
import com.qualityspend.shared.model.Money
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.qualityspend.shared.core.getOrNull
import com.qualityspend.shared.repo.FixConnectionOutcome
import com.qualityspend.shared.repo.NotificationOpening
import com.qualityspend.shared.repo.AccountOpenOutcome
import com.qualityspend.shared.repo.NotificationSettingsRepository
import com.qualityspend.shared.display.BalanceAlertDisplay
import com.qualityspend.shared.display.BalanceAlertSheetItem
import com.qualityspend.shared.display.withAlertSettings
import com.qualityspend.shared.display.AccountSettingsFields
import com.qualityspend.shared.display.FieldCommit
import com.qualityspend.shared.display.creditLimitText
import com.qualityspend.shared.display.manualLimitText
import com.qualityspend.shared.display.setCreditLimitCents
import com.qualityspend.shared.display.saveClosingFields
import com.qualityspend.shared.display.accountWithManualLimit
import com.qualityspend.shared.display.BalanceAlertKind
import kotlinx.coroutines.flow.first
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.FamilyRepository
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.display.RetirementBalanceDisplay
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.app.core.settings.AccountGroupsStore
import com.qualityspend.app.core.settings.HideBalancesStore
import com.qualityspend.app.feature.common.AmountPeekController
import com.qualityspend.shared.model.SavingsGoal
import kotlinx.coroutines.flow.MutableStateFlow
import com.qualityspend.shared.display.BulkSignOut
import com.qualityspend.shared.display.bulkSignOutDone
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.group
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Plan529Input
import com.qualityspend.shared.model.Plan529Math
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.qualityspend.shared.model.SyncResult
import com.qualityspend.shared.prefs.BanksExpandedStore
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.prefs.MemoryBanksExpandedStore

/**
 * Accounts & connections: linked banks (Sync now / Fix connection / Link another account via
 * Plaid Link), entry points to Rules and Categories, signed-in devices, sign out.
 *
 * Pattern (copy it): repositories own data as StateFlows; this VM keeps only screen-local state
 * in [local] and `combine`s both into one immutable [AccountsUiState] via the pure
 * [accountsUiState] mapper.
 */
class AccountsViewModel(
    private val connections: ConnectionsRepository,
    private val session: SessionRepository,
    private val rules: RulesRepository,
    private val categories: CategoriesRepository,
    private val signOut: SignOutThisDevice,
    private val deleteAccount: DeleteAccount,
    private val plaid: PlaidLinkController,
    private val clock: AppClock,
    /** Savings goals: each account's "set aside" line and the settings sheet's Free to spend. */
    private val goals: GoalsRepository,
    /** The Family row's count and Delete account's family wording. Owner-only controls gate on `session.me`. */
    private val family: FamilyRepository,
    /** Hide balances (this device): the Settings switch and the masked balance rows. */
    private val prefs: HideBalancesStore,
    /** The account groups closed on this device. */
    private val groupsStore: AccountGroupsStore,
    /** Account settings' "Counts toward retirement" (design/retirement-balances §3.5). */
    private val retirement: RetirementRepository,
    /**
     * This person's notification switches: a balance alert level list's "off for you" note and its Turn on
     * (balance-alerts §3.2). The same repository the Notifications sheet uses.
     */
    private val notificationSettings: NotificationSettingsRepository,
    /** Whether the connected banks summary (2+ banks) is open on Accounts, on this device. */
    private val banksStore: BanksExpandedStore = MemoryBanksExpandedStore(),
    /**
     * `AccountsRoute.fixConnectionId` (a re-auth notification's Fix connection) and `.accountId` (a balance alert's
     * account), each read once.
     */
    savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    private val local = MutableStateFlow(AccountsUiState())

    /** Device groups' "last active today / yesterday" go by this phone's calendar. */
    private val zone: TimeZone = TimeZone.currentSystemDefault()

    /** Hide balances peeks: each balance row and the settings sheet's breakdown; cleared on stop and on a switch flip. */
    private val peek = AmountPeekController<AccountsPeek>(viewModelScope, prefs.hideBalances)

    private class Mapped(val base: AccountsUiState, val goals: List<SavingsGoal>?, val hide: Boolean?, val peeking: AccountsPeek?, val connections: List<com.qualityspend.shared.model.Connection>?)

    /** The mapped screen, plus what it was built from (the settings sheet's breakdown uses the same goals and peek). */
    private val sources = combine(
        combine(connections.connections, session.devices, rules.rules, categories.categories, goals.goals) { conns, devices, ruleList, cats, g ->
            { hide: Boolean?, peeking: AccountsPeek?, collapsed: Set<String> ->
                Mapped(
                    accountsUiState(conns, devices, ruleList, cats, clock.now(), goals = g.value, hideBalances = hide, collapsedGroups = collapsed, peeking = peeking, zone = zone, today = clock.today()),
                    g.value, hide, peeking, conns.value,
                )
            }
        },
        peek.hideBalances,
        peek.peeking,
        groupsStore.collapsedAccountGroups,
    ) { map, hide, peeking, collapsed -> map(hide, peeking, collapsed) }

    val state: StateFlow<AccountsUiState> = combine(
        sources,
        combine(local, banksStore.isExpanded(BanksScreen.Accounts)) { l, open -> l.copy(banksExpanded = open) },
        plaid.state, combine(session.me, retirement.retirement, notificationSettings.settings, ::Triple), family.family,
    ) { m, l, p, meAndPlan, fam ->
        val base = m.base
        val me = meAndPlan.first.value
        val plan = meAndPlan.second.value
        val settings = meAndPlan.third.value
        val caps = FamilyCapabilities.of(me)
        val member = me?.role == FamilyRole.Member
        // `local` carries only screen-local bits; the mapped lists come from the repositories.
        base.copy(
            canManageBanks = caps.canManageBanks,
            canEditAccountSettings = caps.canEditAccountSettings,
            isMember = member,
            familyOwnerName = if (member) me?.familyOwnerName ?: fam.value?.owner?.displayName else null,
            familyPeople = fam.value?.let { 1 + it.members.size },
            syncingAll = l.syncingAll,
            syncingItemId = l.syncingItemId,
            banksExpanded = l.banksExpanded,
            preparingLinkFor = p.preparing,
            pendingPlaidLink = p.pending,
            devicesExpandedOverride = l.devicesExpandedOverride,
            expandedDeviceGroups = shownDeviceGroups(l.expandedDeviceGroups, base.devices),
            confirmSignOut = l.confirmSignOut,
            // Nothing to manage once every connection is gone.
            manageAccountsOpen = l.manageAccountsOpen && base.connections.isNotEmpty() && caps.canEditAccountSettings,
            deleteAccount = l.deleteAccount?.copy(
                deletesFamilyData = fam.value?.deleteAccountDeletesFamilyData == true,
                memberOf = if (member) me?.familyOwnerName ?: fam.value?.owner?.displayName.orEmpty() else null,
            ),
            accountSettingsForm = l.accountSettingsForm?.takeIf { caps.canEditAccountSettings || it.readOnly },
            // A member only ever gets a 529 account's read-only sheet (the model is null for anything else).
            accountSettings = l.accountSettingsForm?.takeIf { caps.canEditAccountSettings || it.readOnly }?.let {
                accountSettingsModel(
                    it, connections.connections.value.value.orEmpty(), m.goals, m.hide, m.peeking,
                    // Read on every emission, so a month rolling over while the sheet is open moves the projection.
                    today = clock.today().yearMonth,
                    editable = caps.canEditAccountSettings,
                    ownerName = me?.familyOwnerName ?: fam.value?.owner?.displayName,
                )?.withAlertSettings(settings)
            },
            countsToward = l.accountSettingsForm?.takeIf { caps.canEditAccountSettings && !it.readOnly }
                ?.let { f -> plan?.let { RetirementBalanceDisplay.countsToward(it, f.accountId, caps.canManageBanks) } },
            countsTowardOpen = l.countsTowardOpen && l.accountSettingsForm != null,
            revealAccountId = l.revealAccountId,
            message = l.message ?: p.message,
        ).withBanks(m.connections, clock.now())
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        accountsUiState(
            connections.connections.value, session.devices.value, rules.rules.value, categories.categories.value, clock.now(),
            goals = goals.goals.value.value,
            // Masked until the pref has been read.
            hideBalances = null,
            zone = zone,
            today = clock.today(),
        ).withBanks(connections.connections.value.value, clock.now()),
    )

    init {
        val fixId = savedStateHandle.get<String>(FIX_CONNECTION_KEY)
        val alertAccountId = savedStateHandle.get<String>(ACCOUNT_KEY)
        // Read once: a recreated screen (or Back to it) doesn't launch Link or scroll again.
        if (fixId != null) savedStateHandle[FIX_CONNECTION_KEY] = null
        if (alertAccountId != null) savedStateHandle[ACCOUNT_KEY] = null
        load(fixId, alertAccountId)
    }

    /**
     * [fixId]: after the connections load, launch that bank's update flow, or say it's fixed already (events.md §2.2).
     * [alertAccountId]: a balance alert's account: scroll to its row (opening its group), or say it's gone.
     */
    private fun load(fixId: String? = null, alertAccountId: String? = null) {
        viewModelScope.launch {
            val r = connections.refresh()
            val list = r.getOrNull() ?: connections.connections.value.value
            if (fixId != null) fixFromNotification(fixId, list)
            if (alertAccountId != null) revealFromNotification(alertAccountId, list)
        }
        viewModelScope.launch { session.refreshDevices() }
        viewModelScope.launch { rules.refresh() }
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { goals.refresh() }
        viewModelScope.launch { family.refresh() }
        // Owner-only controls stay off until `me` says who this is.
        if (session.me.value.value == null) viewModelScope.launch { session.refreshMe() }
    }

    private val capabilities: FamilyCapabilities get() = FamilyCapabilities.of(session.me.value.value)

    private suspend fun fixFromNotification(itemId: String, list: List<com.qualityspend.shared.model.Connection>?) {
        when (val o = NotificationOpening.fixConnection(itemId, list, session)) {
            is FixConnectionOutcome.Launch -> plaid.fix(o.itemId)
            is FixConnectionOutcome.AlreadyConnected -> local.update { it.copy(message = UiMessage(UiText.Plain(o.message))) }
            FixConnectionOutcome.Ignore -> Unit
        }
    }

    /** Owner and member alike: Accounts scrolled to the row, never its sheet (balance-alerts §4, §7). */
    private suspend fun revealFromNotification(accountId: String, list: List<com.qualityspend.shared.model.Connection>?) {
        when (val o = NotificationOpening.account(accountId, list)) {
            is AccountOpenOutcome.Reveal -> {
                if (o.groupKey in groupsStore.collapsedAccountGroups.first()) groupsStore.toggleAccountGroup(o.groupKey)
                local.update { it.copy(revealAccountId = o.accountId) }
            }
            is AccountOpenOutcome.Gone -> local.update { it.copy(message = UiMessage(UiText.Plain(o.message))) }
            AccountOpenOutcome.Ignore -> Unit
        }
    }

    /** The open account, while its owner has the sheet open. */
    private fun alertAccount(): Account? {
        val form = local.value.accountSettingsForm ?: return null
        if (form.readOnly) return null
        return connections.connections.value.value.orEmpty().flatMap { it.accounts }.firstOrNull { it.id == form.accountId }
    }

    /**
     * The alert's switch (custom-amounts.md §3.3): on sends the pre-fill (shared `prefillCents`: the amount it held when
     * it was turned off in this sheet, else the default), off its clear. The repository's per-account queue saves
     * optimistically and rolls back on failure (the sheet's snackbar says why).
     */
    private fun setBalanceAlert(on: Boolean) {
        if (!capabilities.canEditAccountSettings) return
        val account = alertAccount() ?: return
        val form = local.value.accountSettingsForm ?: return
        val kind = (BalanceAlertDisplay.sheetItem(account) as? BalanceAlertSheetItem.Control)?.kind ?: return
        val saved = BalanceAlertDisplay.savedCents(account, kind)
        val cents = if (on) BalanceAlertDisplay.prefillCents(account, kind, form.rememberedAlertCents) ?: return else null
        local.update { l ->
            l.copy(accountSettingsForm = l.accountSettingsForm?.copy(alertText = null, alertError = null, rememberedAlertCents = if (on) form.rememberedAlertCents else saved))
        }
        viewModelScope.launch {
            val r = connections.setBalanceAlert(account.id, kind, cents)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(BalanceAlertDisplay.saveFailed(r.error.message))) }
        }
    }

    private fun editSettingsForm(f: (AccountSettingsForm) -> AccountSettingsForm) {
        local.update { l -> l.copy(accountSettingsForm = l.accountSettingsForm?.let(f)) }
    }

    /**
     * Keyboard Done, blur or the sheet closing on the alert amount (custom-amounts.md §3.3, shared [AccountSettingsFields]).
     * Bad text shows its error, or [closing] the sheet, is dropped and its snackbar text returned. A save that fails
     * puts the typed text back with `AppError.message` as its error while the sheet is open. [closing]: the save is
     * returned for [saveClosingFields], not sent here. [account]: the open account, with a credit limit saved in the same
     * close applied.
     */
    private fun commitAlertAmount(closing: Boolean = false, account: Account? = alertAccount()): AlertCommit {
        if (!capabilities.canEditAccountSettings || account == null) return AlertCommit()
        val form = local.value.accountSettingsForm ?: return AlertCommit()
        val text = form.alertText ?: return AlertCommit()
        when (val c = AccountSettingsFields.alert(account, text)) {
            FieldCommit.Unchanged -> editSettingsForm { it.copy(alertText = null, alertError = null) }
            is FieldCommit.Invalid -> if (closing) return AlertCommit(closedMessage = c.closedMessage) else editSettingsForm { it.copy(alertError = c.error) }
            is FieldCommit.Save -> {
                val cents = c.cents ?: return AlertCommit()
                val kind = (BalanceAlertDisplay.sheetItem(account) as? BalanceAlertSheetItem.Control)?.kind ?: return AlertCommit()
                // Back to showing the saved amount: the queue already shows the new one.
                editSettingsForm { it.copy(alertText = null, alertError = null) }
                if (closing) return AlertCommit(kind = kind, cents = cents)
                viewModelScope.launch {
                    val r = connections.saveBalanceAlertAmount(account.id, kind, cents)
                    if (r is ApiResult.Err) local.update { l ->
                        val f = l.accountSettingsForm?.takeIf { it.accountId == account.id && it.alertText == null }
                        if (f != null) l.copy(accountSettingsForm = f.copy(alertText = text, alertError = r.error.message))
                        else l.copy(message = UiMessage.error(BalanceAlertDisplay.saveFailed(r.error.message)))
                    }
                }
            }
        }
        return AlertCommit()
    }

    /** What committing the alert amount did: the snackbar text for bad text on close, or (closing) the save to send. */
    private data class AlertCommit(val closedMessage: String? = null, val kind: BalanceAlertKind? = null, val cents: Long? = null)

    /**
     * The sheet closed with text to save in the limit and/or the amount: shared [saveClosingFields] (every platform's one
     * close path) queues the limit first, so the server checks the amount against it. The sheet is gone, so a failure
     * says so on Accounts.
     */
    private fun saveClosingFields(accountId: String, limit: FieldCommit.Save?, alert: AlertCommit) {
        viewModelScope.launch {
            val r = connections.saveClosingFields(accountId, limit != null, limit?.cents, alert.kind, alert.cents)
            (r.limit as? ApiResult.Err)?.let { e -> local.update { it.copy(message = UiMessage.error(e.error.message)) } }
            (r.alert as? ApiResult.Err)?.let { e -> local.update { it.copy(message = UiMessage.error(BalanceAlertDisplay.saveFailed(e.error.message))) } }
        }
    }

    fun onAction(action: AccountsAction) {
        when (action) {
            AccountsAction.Retry -> load()
            AccountsAction.SyncAll -> syncAll()
            is AccountsAction.SetHideBalances -> viewModelScope.launch { prefs.setHideBalances(action.hide) }
            is AccountsAction.TogglePeek -> peek.toggle(action.group, action.millis)
            AccountsAction.MaskAll -> peek.maskAll()
            is AccountsAction.SyncNow -> syncNow(action.itemId)
            is AccountsAction.FixConnection -> if (capabilities.canManageBanks) plaid.fix(action.itemId)
            AccountsAction.LinkAnother -> if (capabilities.canManageBanks) plaid.link()
            AccountsAction.PlaidLaunched -> plaid.launched()
            is AccountsAction.PlaidFinished -> plaid.finished(action.outcome)
            AccountsAction.ToggleDevices -> local.update { it.copy(devicesExpandedOverride = !state.value.devicesExpanded) }
            is AccountsAction.ToggleAccountGroup -> viewModelScope.launch { groupsStore.toggleAccountGroup(action.key) }
            AccountsAction.ToggleBanks -> {
                val open = !state.value.banksExpanded
                viewModelScope.launch { banksStore.setExpanded(BanksScreen.Accounts, open) }
            }
            is AccountsAction.ToggleDeviceGroup -> {
                // From what's on screen, so groups that have gone don't linger in the set.
                val open = state.value.expandedDeviceGroups
                local.update { it.copy(expandedDeviceGroups = if (action.platform in open) open - action.platform else open + action.platform) }
            }
            AccountsAction.RetryDevices -> viewModelScope.launch { session.refreshDevices() }
            is AccountsAction.RequestSignOut -> local.update { it.copy(confirmSignOut = action.target) }
            AccountsAction.DismissSignOut -> local.update { it.copy(confirmSignOut = null) }
            AccountsAction.ConfirmSignOut -> confirmSignOut()
            AccountsAction.OpenManageAccounts -> if (capabilities.canEditAccountSettings) local.update { it.copy(manageAccountsOpen = true) }
            AccountsAction.CloseManageAccounts -> local.update { it.copy(manageAccountsOpen = false) }
            is AccountsAction.SetAccountShown -> if (capabilities.canEditAccountSettings) setAccountShown(action.accountId, action.shown)
            AccountsAction.OpenDeleteAccount -> local.update { it.copy(deleteAccount = DeleteAccountForm()) }
            AccountsAction.CloseDeleteAccount -> local.update { if (it.deleteAccount?.deleting == true) it else it.copy(deleteAccount = null) }
            AccountsAction.ConfirmDeleteAccount -> confirmDeleteAccount()
            is AccountsAction.OpenAccountSettings -> {
                val account = connections.connections.value.value.orEmpty().flatMap { it.accounts }.firstOrNull { it.id == action.accountId } ?: return
                val owner = capabilities.canEditAccountSettings
                // Members open 529 rows only, read-only (projection.md §9.4).
                if (!owner && account.group != AccountGroup.Plans529) return
                local.update { it.copy(accountSettingsForm = AccountSettingsForm(account.id, account.manualCreditLimit?.toPlainString().orEmpty(), readOnly = !owner), countsTowardOpen = false) }
                // Usually cached for Overview; Accounts can be opened first.
                if (owner && retirement.retirement.value.value == null) viewModelScope.launch { retirement.refresh() }
                // The alert's "off for you" note shows once settings have loaded; nothing waits on them.
                if (owner && BalanceAlertDisplay.sheetItem(account) != null) viewModelScope.launch { notificationSettings.refreshIfStale() }
            }
            AccountsAction.OpenCountsToward -> if (state.value.countsToward?.canChange == true) local.update { it.copy(countsTowardOpen = true) }
            AccountsAction.CloseCountsToward -> local.update { it.copy(countsTowardOpen = false) }
            is AccountsAction.SetBalanceAlert -> setBalanceAlert(action.on)
            is AccountsAction.TurnOnBalanceAlerts -> viewModelScope.launch {
                // Optimistic in the repository: the note goes away at once and comes back if the save fails.
                val r = notificationSettings.setEnabled(action.switch, true)
                if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(BalanceAlertDisplay.turnOnFailed(r.error.message))) }
            }
            AccountsAction.AccountRevealed -> local.update { it.copy(revealAccountId = null) }
            is AccountsAction.PickCountsToward -> pickCountsToward(action.personId)
            is AccountsAction.Undo -> {
                val token = action.token as? com.qualityspend.shared.model.RetirementUndo ?: return
                if (retirement.person(token.personId) == null) return
                if (!capabilities.canManageBanks) return
                viewModelScope.launch {
                    val r = retirement.link(token.personId, token.accountId)
                    if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(r.error.message)) }
                }
            }
            AccountsAction.CloseAccountSettings -> {
                // Closing the sheet blurs every field: valid typed text saves (the limit first, so the alert amount is
                // checked against it); bad text is dropped and Accounts says what wasn't saved (custom-amounts.md §3.3).
                val accountId = local.value.accountSettingsForm?.accountId
                val limit = commitCreditLimit(closing = true)
                val account = alertAccount()?.let { a -> limit.saved?.let { accountWithManualLimit(a, it.cents) } ?: a }
                val alert = commitAlertAmount(closing = true, account = account)
                val notSaved = listOfNotNull(limit.closedMessage, alert.closedMessage)
                if (accountId != null && (limit.saved != null || alert.cents != null)) saveClosingFields(accountId, limit.saved, alert)
                commitContribution(closing = true)
                local.update {
                    it.copy(
                        accountSettingsForm = null,
                        countsTowardOpen = false,
                        message = if (notSaved.isEmpty()) it.message else UiMessage.error(notSaved.joinToString(" ")),
                    )
                }
                // A peeked breakdown or projection hides again with its sheet, so reopening the sheet starts masked.
                if (peek.peeking.value is AccountsPeek.Breakdown || peek.peeking.value is AccountsPeek.Projection) peek.maskAll()
            }
            is AccountsAction.SetAccountInOverview -> if (capabilities.canEditAccountSettings) viewModelScope.launch {
                val r = connections.setAccountInOverview(action.accountId, action.inOverview)
                if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(r.error.message)) }
            }
            is AccountsAction.SetPendingReversed -> if (capabilities.canEditAccountSettings) viewModelScope.launch {
                val r = connections.setPendingReversed(action.accountId, action.reversed)
                if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(r.error.message)) }
            }
            is AccountsAction.EditCreditLimit -> if (capabilities.canEditAccountSettings) {
                editSettingsForm { it.copy(limitText = action.text, limitError = null) }
            }
            AccountsAction.SaveCreditLimit -> commitCreditLimit()
            AccountsAction.ClearCreditLimit -> commitCreditLimit(clear = true)
            is AccountsAction.EditAlertAmount -> if (capabilities.canEditAccountSettings) {
                editSettingsForm { it.copy(alertText = action.text, alertError = null) }
            }
            AccountsAction.SaveAlertAmount -> commitAlertAmount()
            AccountsAction.TogglePlanTable -> local.update { it.copy(accountSettingsForm = it.accountSettingsForm?.let { f -> f.copy(showPlanTable = !f.showPlanTable) }) }
            AccountsAction.OpenDrawStart -> editPlanForm { it.copy(drawStartOpen = true) }
            AccountsAction.CloseDrawStart -> editPlanForm { it.copy(drawStartOpen = false) }
            is AccountsAction.PickDrawStart -> pickDrawStart(action.month)
            is AccountsAction.StepDrawYears -> {
                val plan = planAccount()?.plan529 ?: return
                val years = (plan.drawYears + action.delta).coerceIn(Plan529Math.DRAW_YEARS_MIN, Plan529Math.DRAW_YEARS_MAX)
                if (years != plan.drawYears) savePlan(plan.copy(drawYears = years))
            }
            is AccountsAction.DragGrowth -> editPlanForm { it.copy(growthDragBp = action.bp.coerceIn(0, Plan529Math.GROWTH_MAX_BP)) }
            AccountsAction.ReleaseGrowth -> {
                val bp = local.value.accountSettingsForm?.growthDragBp ?: return
                val plan = planAccount()?.plan529
                if (plan != null && bp != plan.growthBp) savePlan(plan.copy(growthBp = bp))
                editPlanForm { it.copy(growthDragBp = null) }
            }
            is AccountsAction.EditContribution -> editPlanForm { it.copy(contributionText = action.text, contributionError = null) }
            AccountsAction.CommitContribution -> commitContribution()
            AccountsAction.MessageShown -> {
                local.update { it.copy(message = null) }
                plaid.messageShown()
            }
        }
    }

    // ---- Counts toward retirement ----

    /**
     * A person links the open account to them (moving it from the other person); "Not counted" unlinks it. Optimistic in
     * the repository; the picker closes at once. A move, or a balance typed in again, says so with Undo (plan §2.5).
     */
    private fun pickCountsToward(personId: String?) {
        val accountId = local.value.accountSettingsForm?.accountId ?: return
        local.update { it.copy(countsTowardOpen = false) }
        if (!capabilities.canManageBanks) return
        val plan = retirement.retirement.value.value ?: return
        val pick = RetirementBalanceDisplay.pickTarget(plan, accountId, personId) ?: return
        viewModelScope.launch {
            val r = if (pick.linked) retirement.link(pick.personId, accountId) else retirement.unlink(pick.personId, accountId)
            when (r) {
                is ApiResult.Ok -> {
                    val after = retirement.retirement.value.value ?: return@launch
                    val outcome = RetirementBalanceDisplay.linkOutcome(after, pick.personId, accountId, linked = pick.linked, change = r.value) ?: return@launch
                    local.update { it.copy(message = UiMessage(UiText.Plain(outcome.text), undo = outcome.undo)) }
                }
                // The repository rolled back and refetched (409 `account_taken` shows who has it now).
                is ApiResult.Err -> local.update { it.copy(message = UiMessage.error(r.error.message)) }
            }
        }
    }

    // ---- 529 projection ----

    /** The open sheet's account, if the owner has it open and it's a 529 (members never edit). */
    private fun planAccount(): Account? {
        val form = local.value.accountSettingsForm ?: return null
        if (form.readOnly) return null
        return connections.connections.value.value.orEmpty().flatMap { it.accounts }
            .firstOrNull { it.id == form.accountId && it.group == AccountGroup.Plans529 }
    }

    private fun editPlanForm(f: (AccountSettingsForm) -> AccountSettingsForm) {
        if (planAccount() == null) return
        local.update { l -> l.copy(accountSettingsForm = l.accountSettingsForm?.let(f)) }
    }

    /** First setup saves the default plan with the picked month; later picks change only the month. Back to the sheet. */
    private fun pickDrawStart(month: YearMonth) {
        val account = planAccount() ?: return
        val today = clock.today().yearMonth
        if (month !in Plan529Math.drawStartRange(today)) return
        editPlanForm { it.copy(drawStartOpen = false) }
        val plan = account.plan529?.copy(drawStartMonth = month) ?: Plan529Math.defaultPlan(month)
        if (plan != account.plan529) savePlan(plan)
    }

    /**
     * Keyboard Done or blur: a valid amount that differs from the saved one saves; an invalid one shows its error (or,
     * [closing] the sheet, is dropped).
     */
    private fun commitContribution(closing: Boolean = false) {
        val form = local.value.accountSettingsForm ?: return
        val text = form.contributionText ?: return
        val plan = planAccount()?.plan529 ?: return
        if (form.contributionError != null && !closing) return
        val parsed = Plan529Input.parseContribution(text)
        val cents = parsed.cents
        when {
            cents == null -> if (!closing) editPlanForm { it.copy(contributionError = parsed.error) }
            cents == plan.monthlyContributionCents -> editPlanForm { it.copy(contributionText = null, contributionError = null) }
            else -> {
                // Back to showing the saved amount (the optimistic plan already holds the new one).
                editPlanForm { it.copy(contributionText = null, contributionError = null) }
                savePlan(plan.copy(monthlyContributionCents = cents), typed = text)
            }
        }
    }

    /**
     * Optimistic, serialized, latest-wins in the repository. A failure that rolled back says why (`.message`); a typed
     * amount that failed comes back into the field with the same words until it's edited.
     */
    private fun savePlan(plan: Plan529, typed: String? = null) {
        val accountId = local.value.accountSettingsForm?.accountId ?: return
        viewModelScope.launch {
            val r = connections.setPlan529(accountId, plan)
            if (r is ApiResult.Err) {
                local.update { l ->
                    val f = l.accountSettingsForm?.takeIf { it.accountId == accountId && typed != null && it.contributionText == null }
                    l.copy(
                        message = UiMessage.error(r.error.message),
                        accountSettingsForm = f?.copy(contributionText = typed, contributionError = r.error.message) ?: l.accountSettingsForm,
                    )
                }
            }
        }
    }

    /** What committing the credit limit did: the limit it [saved] (if any), or the snackbar text for bad text on close. */
    private data class LimitCommit(val saved: FieldCommit.Save? = null, val closedMessage: String? = null)

    /**
     * Keyboard Done, blur, the sheet closing or Remove limit ([clear]) on the credit limit (custom-amounts.md §3.3, shared
     * [AccountSettingsFields]): more than $0, or cleared to go back to what the bank reports. Through the account's
     * settings queue, so a limit and an alert amount reach the server in the order they were typed. A failed save puts
     * the typed text back with `AppError.message` as its error while the sheet is open. [closing]: the save is returned
     * for [saveClosingFields], not sent here.
     */
    private fun commitCreditLimit(closing: Boolean = false, clear: Boolean = false): LimitCommit {
        if (!capabilities.canEditAccountSettings) return LimitCommit()
        val account = alertAccount()?.takeIf { it.canSetCreditLimit } ?: return LimitCommit()
        val form = local.value.accountSettingsForm ?: return LimitCommit()
        val text = if (clear) "" else form.limitText
        val c = when (val commit = AccountSettingsFields.limit(account, text)) {
            is FieldCommit.Save -> commit
            is FieldCommit.Invalid -> {
                if (closing) return LimitCommit(closedMessage = commit.closedMessage)
                editSettingsForm { it.copy(limitError = commit.error) }
                return LimitCommit()
            }
            FieldCommit.Unchanged -> {
                editSettingsForm { it.copy(limitText = account.manualLimitText, limitError = null) }
                return LimitCommit()
            }
        }
        val shown = creditLimitText(c.cents)
        editSettingsForm { it.copy(limitText = shown, limitError = null) }
        if (closing) return LimitCommit(saved = c)
        viewModelScope.launch {
            val r = connections.setCreditLimitCents(account.id, c.cents)
            if (r is ApiResult.Err) local.update { l ->
                val f = l.accountSettingsForm?.takeIf { it.accountId == account.id && it.limitText == shown }
                if (f != null) l.copy(accountSettingsForm = f.copy(limitText = text, limitError = r.error.message))
                else l.copy(message = UiMessage.error(r.error.message))
            }
        }
        return LimitCommit(saved = c)
    }

    /** Debug builds only (the local backend 404s it anywhere else). */
    /** On success this device signs out (SessionController), so only a failure comes back here. */
    private fun confirmDeleteAccount() {
        if (local.value.deleteAccount?.deleting != false) return
        local.update { it.copy(deleteAccount = DeleteAccountForm(deleting = true)) }
        viewModelScope.launch {
            val r = deleteAccount.deleteAccount()
            if (r is ApiResult.Err) {
                local.update { it.copy(deleteAccount = DeleteAccountForm(), message = UiMessage.writeFailed(r.error)) }
            }
        }
    }

    private fun syncAll() {
        if (local.value.syncingAll) return
        local.update { it.copy(syncingAll = true) }
        viewModelScope.launch {
            val result = connections.syncAll()
            session.refreshDevices()
            local.update { it.copy(syncingAll = false, message = result.syncMessage()) }
        }
    }

    private fun syncNow(itemId: String) {
        if (local.value.syncingItemId != null) return
        local.update { it.copy(syncingItemId = itemId) }
        viewModelScope.launch {
            val result = connections.syncNow(itemId)
            local.update { it.copy(syncingItemId = null, message = result.syncMessage()) }
        }
    }

    /** Optimistic in the repository; a failure rolls the switch back and says why. */
    private fun setAccountShown(accountId: String, shown: Boolean) {
        val list = connections.connections.value.value ?: return
        val account = list.flatMap { it.accounts }.firstOrNull { it.id == accountId } ?: return
        if (account.shown == shown) return
        // At least one account has to stay in QualitySpend (the switch is disabled too).
        if (!shown && list.shownAccountCount() <= 1) return
        viewModelScope.launch {
            val r = connections.setAccountShown(accountId, shown)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(r.error.message)) }
        }
    }

    /**
     * A group's "Sign out all N". The repository removes the rows at once, rolls back
     * to the exact list on failure, and on success refreshes. The snackbar counts what the server signed out.
     */
    private suspend fun signOutSeveral(bulk: BulkSignOut) {
        val message = when (val r = session.signOutOtherDevices(bulk.platform)) {
            is ApiResult.Ok -> UiMessage(UiText.Plain(bulkSignOutDone(r.value, bulk.platform)))
            is ApiResult.Err -> UiMessage.error(r.error.message)
        }
        local.update { it.copy(message = message) }
    }

    private fun confirmSignOut() {
        val target = local.value.confirmSignOut ?: return
        local.update { it.copy(confirmSignOut = null) }
        viewModelScope.launch {
            when (target) {
                SignOutTarget.ThisDevice -> signOut.signOutThisDevice()
                is SignOutTarget.OtherDevice -> {
                    // Optimistic in the repository (rolls back on failure; a device already gone counts as done).
                    val r = session.signOutDevice(target.id)
                    local.update {
                        it.copy(message = if (r is ApiResult.Err) UiMessage.error(r.error.message) else UiMessage(UiText.res(R.string.accounts_device_signed_out, target.name)))
                    }
                    // The repository doesn't refresh after one device: replace the cache with the server's list.
                    if (r is ApiResult.Ok) session.refreshDevices()
                }
                is SignOutTarget.Platform -> signOutSeveral(target.bulk)
            }
        }
    }

    private companion object {
        const val FIX_CONNECTION_KEY = "fixConnectionId"
        const val ACCOUNT_KEY = "accountId"
    }
}
