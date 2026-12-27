package com.qualityspend.shared.display

import kotlinx.coroutines.async
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.ConnectionsRepository
import kotlin.time.Instant
import kotlinx.datetime.YearMonth

/**
 * Accounts screen mappers (Android `AccountsUiState` and iOS `AccountsModel`): the bank cards, the "Accounts in
 * QualitySpend" rows and groups, one account's settings sheet with its 529 projection, and Hide balances peek groups.
 */

/**
 * Hide balances: one peek group's model. The mapper builds [value] with [AmountVisibility.Hidden] unless this group is
 * peeking, so a masked group never holds its real text. [hidden] picks the Eye (masked) vs EyeOff (peeked);
 * [peekable] is false when Hide balances is off (no Eye at all).
 */
data class Hideable<out T>(val value: T, val hidden: Boolean, val peekable: Boolean = hidden) {
    companion object {
        /** Maps one group: [map] runs once, with the mask unless the pref is known off or [peeking] (shared rules). */
        inline fun <T> of(hideBalances: Boolean?, peeking: Boolean, map: (AmountVisibility) -> T): Hideable<T> {
            val v = HiddenAmounts.visibility(hideBalances, peeking)
            return Hideable(map(v), hidden = v.isHidden, peekable = hideBalances != false)
        }
    }
}

/** Hide balances peek groups on Accounts: one per balance row, and the settings sheet's breakdown. */
sealed interface AccountsPeek {
    data class Row(val accountId: String) : AccountsPeek
    data class Breakdown(val accountId: String) : AccountsPeek
    /** A 529 sheet's projection: the chart, its summary and table (and a member's monthly amount) share one Eye. */
    data class Projection(val accountId: String) : AccountsPeek
}

/** One bank login's card on Accounts. */
data class ConnectionCardModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    /** "Baxter Credit Union · via Plaid" */
    val subtitle: String,
    /** Group heading in the Manage Plaid accounts sheet: "Baxter Credit Union". */
    val name: String = title,
    val status: ConnectionStatus,
    /** Connected: "Last synced 2 min ago · updates arrive automatically". Needs re-auth: what Fix does. */
    val detail: String,
    /** Accessible name of "Sync now": "Sync now: check BCU Visa Signature ••4417 for new transactions". */
    val syncLabel: String,
    /** One switch row per account for the Manage Plaid accounts sheet, even when there's only one. */
    val accounts: List<AccountRowModel> = emptyList(),
    /** The bank's logo tile when Connected (re-auth keeps the warning tile); null: the generic bank tile. */
    val logo: BankLogoModel? = null,
) {
    val needsReauth: Boolean get() = status == ConnectionStatus.NeedsReauth
}

/** A switch row for one account in the Manage Plaid accounts sheet. */
data class AccountRowModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    /** "Credit card" */
    val typeLabel: String,
    val shown: Boolean,
    /** False for the last shown account: at least one has to stay in QualitySpend. */
    val canToggle: Boolean,
    /** Screen-reader name: "Show BCU Visa Signature ••4417 in QualitySpend" (the switch adds on/off). */
    val accessibilityLabel: String,
    /** Replaces "on" for the locked last account, saying why it can't be turned off. */
    val stateDescription: String?,
)

fun Account.toRowModel(shownCount: Int): AccountRowModel {
    val locked = shown && shownCount <= 1
    return AccountRowModel(
        id = id,
        title = displayName,
        typeLabel = typeLabel,
        shown = shown,
        canToggle = !locked,
        accessibilityLabel = AccountsDisplay.showLabel(displayName),
        stateDescription = if (locked) AccountsDisplay.LAST_ACCOUNT_LOCKED else null,
    )
}

/** The card is the connection (one bank login): see [connectionTitle] / [connectionSourceText]. */
fun Connection.toCardModel(now: Instant, shownCount: Int = accounts.count { it.shown }): ConnectionCardModel {
    val title = connectionTitle(this)
    return ConnectionCardModel(
        id = id,
        title = title,
        subtitle = connectionSourceText(this),
        name = institutionName ?: "Bank",
        status = status,
        detail = connectionDetail(this, now),
        syncLabel = AccountsDisplay.syncLabel(title),
        accounts = accounts.map { it.toRowModel(shownCount) },
        logo = if (status == ConnectionStatus.Connected) AccountsDisplay.bankLogo(this) else null,
    )
}

/** One "Accounts in QualitySpend" group: heading, count ("2 accounts"), open or closed, and its rows. */
data class AccountRowGroup(
    val key: String,
    val title: String,
    val countText: String,
    val expanded: Boolean,
    val rows: List<Hideable<AccountBalanceDisplay>>,
)

/** What Accounts shows for a list of connections (cards, balance rows and groups, counts). */
data class AccountsRows(
    /** The card that needs action first, then server order (oldest link first). */
    val connections: List<ConnectionCardModel>,
    /** Accounts shown in QualitySpend, across every connection, and all of them ("4 of 9 accounts active"). */
    val activeAccountCount: Int,
    val totalAccountCount: Int,
    /** Shown accounts with their balances, in card order; each row is its own Hide balances peek group. */
    val activeAccounts: List<Hideable<AccountBalanceDisplay>>,
    /** [activeAccounts] by type, each opened or closed in place; null when they're all one type (no headings). */
    val accountGroups: List<AccountRowGroup>?,
    /** Any connection needs re-auth: the Accounts tab shows an attention dot. */
    val needsAttention: Boolean,
    /** Shown accounts in the 529 group: a member can open these rows (read-only projection), and only these. */
    val plan529AccountIds: Set<String>,
)

fun accountsRows(
    connections: List<Connection>,
    now: Instant,
    /** Savings goals, for each account's "set aside" line; null = not loaded (the server's numbers are used). */
    goals: List<SavingsGoal>?,
    /** Hide balances: null = not read yet (every row masked; real text is never built). */
    hideBalances: Boolean?,
    /** The account groups closed on this device (`AccountGroup.key`s). */
    collapsedGroups: Set<String> = emptySet(),
    /** The group showing its real amounts for a few seconds; ignored unless [hideBalances] is true. */
    peeking: AccountsPeek? = null,
): AccountsRows {
    val shownCount = connections.shownAccountCount()
    val sorted = AccountsDisplay.sortConnections(connections)
    val cards = sorted.map { it.toCardModel(now, shownCount) }
    val active = sorted.flatMap { it.accounts }.filter { it.shown }.map { a ->
        a to Hideable.of(hideBalances, peeking == AccountsPeek.Row(a.id)) { a.balanceDisplay(a.setAsideIn(goals), it) }
    }
    return AccountsRows(
        connections = cards,
        activeAccountCount = shownCount,
        totalAccountCount = cards.sumOf { it.accounts.size },
        activeAccounts = active.map { it.second },
        accountGroups = accountGroups(active) { it.first }?.map { g ->
            AccountRowGroup(g.group.key, g.group.title, g.countText, expanded = g.group.key !in collapsedGroups, rows = g.items.map { it.second })
        },
        needsAttention = connections.any { it.status == ConnectionStatus.NeedsReauth },
        plan529AccountIds = active.map { it.first }.filter { it.group == AccountGroup.Plans529 }.mapTo(mutableSetOf()) { it.id },
    )
}

/** [expanded] limited to the groups [devices] shows (a group gone, or down to one plain row, drops out). */
fun shownDeviceGroups(expanded: Set<DevicePlatform>, devices: DeviceListDisplay?): Set<DevicePlatform> {
    if (expanded.isEmpty() || devices == null) return emptySet()
    return devices.entries.filterIsInstance<DeviceEntry.Group>().map { it.platform }.filterTo(mutableSetOf()) { it in expanded }
}

/**
 * What's typed in the account settings sheet, and the 529 projection's screen-local bits. Every field saves on keyboard
 * Done, blur and the sheet closing (balance-alerts custom-amounts.md §3.3; [AccountSettingsFields]): no Save button.
 */
data class AccountSettingsForm(
    val accountId: String,
    /** The credit limit field's text (the saved limit when the sheet opens; "" for none). */
    val limitText: String,
    /** Its error: text that doesn't parse, or a failed save's `AppError.message` (until edited). */
    val limitError: String? = null,
    /** The balance alert amount as typed; null = showing the saved amount. */
    val alertText: String? = null,
    /** Its error: shared `BalanceAlertInput` on Done / blur, or a failed save's `AppError.message` (until edited). */
    val alertError: String? = null,
    /** The amount the alert held when it was turned off in this sheet: turning it back on pre-fills it (§3.3). */
    val rememberedAlertCents: Long? = null,
    /** A family member's view of a 529 account: the projection only, nothing to change. */
    val readOnly: Boolean = false,
    /** "Added each month" as typed; null = showing the saved amount. */
    val contributionText: String? = null,
    /** The field's error: a bad amount on Done / blur, or a failed save's `AppError.message` (until edited). */
    val contributionError: String? = null,
    /** The Growth slider while it's being dragged (basis points); the chart follows it, it saves on release. */
    val growthDragBp: Int? = null,
    /** The draw start month grid replaces the sheet. */
    val drawStartOpen: Boolean = false,
    /** The projection's "Table" is open. */
    val showPlanTable: Boolean = false,
)

/** One account's settings sheet (tap a row in "Accounts in QualitySpend"). */
data class AccountSettingsModel(
    val accountId: String,
    /** "Cash Rewards Visa Signature ••8072" */
    val title: String,
    /** "Credit card" */
    val typeLabel: String,
    /** Only shown accounts have rows to tap, but a hide elsewhere can land while the sheet is open. */
    val shown: Boolean,
    val inOverview: Boolean,
    /** Cards only: "Pending charges come in reversed" (BCU reports them negative). */
    val canReversePending: Boolean = false,
    val pendingReversed: Boolean = false,
    /** Cards and credit lines: show the credit limit field. */
    val canSetLimit: Boolean,
    /** What the bank reports ("$5,000.00"), or null when it doesn't. */
    val bankLimit: String?,
    /** The saved typed-in limit as plain text ("5000.00"), or null. */
    val savedLimit: String?,
    val form: AccountSettingsForm,
    /**
     * Money set aside in savings goals here: Balance, each goal, Free to spend (one peek group). Null when nothing is
     * set aside. The credit limit field and its helper are an editor: always real.
     */
    val breakdown: Hideable<SetAsideBreakdown>? = null,
    /** A family member's 529 sheet: no switches, no limit, the projection read-only. */
    val readOnly: Boolean = false,
    /** 529 accounts (`Account.group == Plans529`): the Projection section; null for every other account. */
    val plan529: Plan529SectionModel? = null,
    /**
     * The Near-limit / Low balance alert switch and amount, or a card's no-limit helper (balance-alerts
     * custom-amounts.md §3): under the credit limit for cards, after the switches for checking and savings. Owner only
     * (null for a member's read-only sheet). Its off-for-you note needs the viewer's settings: see
     * `BalanceAlertDisplay.offNote`.
     */
    val balanceAlert: BalanceAlertSheetItem? = null,
)

fun accountSettingsModel(
    form: AccountSettingsForm,
    connections: List<Connection>,
    goals: List<SavingsGoal>? = null,
    /** Hide balances: null = not read yet (masked). */
    hideBalances: Boolean?,
    peeking: AccountsPeek? = null,
    /** This month on the device: the projection starts here. */
    today: YearMonth,
    /** The owner (`canEditAccountSettings`); a member only ever gets a 529 account, read-only. */
    editable: Boolean = true,
    /** The family owner's name, for a member's "Only Matt can change this plan." */
    ownerName: String? = null,
): AccountSettingsModel? {
    val account = connections.flatMap { it.accounts }.firstOrNull { it.id == form.accountId } ?: return null
    val plan = plan529Section(account, form, today, editable, ownerName, hideBalances, peeking)
    if (!editable && plan == null) return null
    return AccountSettingsModel(
        accountId = account.id,
        title = account.displayName,
        typeLabel = account.typeLabel,
        shown = account.shown,
        inOverview = account.inOverview,
        canReversePending = account.type == "credit",
        pendingReversed = account.pendingReversed,
        canSetLimit = account.canSetCreditLimit,
        bankLimit = account.creditLimit?.format(),
        savedLimit = account.manualCreditLimit?.toPlainString(),
        form = form,
        // Never missing while the row says "set aside": without goals, one line with the server's total.
        breakdown = Hideable.of(hideBalances, peeking == AccountsPeek.Breakdown(account.id)) { account.setAsideBreakdown(goals, it) }
            .let { h -> h.value?.let { Hideable(it, h.hidden, h.peekable) } },
        readOnly = !editable,
        plan529 = plan,
        balanceAlert = if (editable) BalanceAlertDisplay.sheetItem(account)?.withTyped(form) else null,
    )
}

/** The field shows what's typed ([AccountSettingsForm.alertText]) and its error, while the alert is on. */
private fun BalanceAlertSheetItem.withTyped(form: AccountSettingsForm): BalanceAlertSheetItem {
    if (this !is BalanceAlertSheetItem.Control || !on) return this
    return copy(fieldText = form.alertText ?: fieldText, fieldError = form.alertError)
}

/**
 * The sheet's balance alert with the viewer's own "off for you" note (custom-amounts.md §3.1): only on an alert that's
 * on, once [settings] have loaded and the viewer's switch for it is off.
 */
fun AccountSettingsModel.withAlertSettings(settings: com.qualityspend.shared.model.NotificationSettings?): AccountSettingsModel {
    val c = balanceAlert as? BalanceAlertSheetItem.Control ?: return this
    return copy(balanceAlert = c.copy(offNote = if (c.on) BalanceAlertDisplay.offNote(c.kind, settings) else null))
}

/**
 * A 529 account's "Projection" section of the settings sheet (design/529-projection/projection.md §2–§3). What shows and
 * every word come from [Plan529Display.section] / [Plan529Display.view]; this adds Hide balances (one peek group) and
 * the table toggle.
 */
data class Plan529SectionModel(
    val accountId: String,
    val section: Plan529Section,
    /** The chart card and summary, plus a member's values: one Hide balances peek group. Null: a member before setup. */
    val shown: Hideable<Plan529Shown>?,
    val showTable: Boolean = false,
)

/** [view]: chart, readout, summary and table; [values]: a member's read-only rows (the monthly amount masks). */
data class Plan529Shown(val view: Plan529View?, val values: List<Plan529ValueRow>?)

/** Null unless [account] is a 529. */
fun plan529Section(
    account: Account,
    form: AccountSettingsForm,
    today: YearMonth,
    editable: Boolean,
    ownerName: String?,
    hideBalances: Boolean?,
    peeking: AccountsPeek?,
): Plan529SectionModel? {
    val edits = Plan529Edits(form.growthDragBp, form.contributionText, form.contributionError, form.drawStartOpen)
    val section = Plan529Display.section(account.group == AccountGroup.Plans529, account.plan529, editable, ownerName, today, edits) ?: return null
    val shown = if (!section.showView) null else Hideable.of(hideBalances, peeking == AccountsPeek.Projection(account.id)) { v ->
        Plan529Shown(
            view = Plan529Display.view(section.chartPlan, account.balance, today, v),
            values = if (section.showMemberValues) account.plan529?.let { Plan529Display.memberValues(it, v) } else null,
        )
    }
    // The Eye only where something is masked: a chart, or a member's monthly amount.
    val masksSomething = shown != null && (shown.value.view?.kind == Plan529ViewKind.Projection || shown.value.values != null)
    return Plan529SectionModel(account.id, section, shown?.copy(peekable = shown.peekable && masksSomething), form.showPlanTable)
}

// ---- Credit limit field (Swift never touches `Money`) ----

/** A typed-in credit limit in cents: more than $0, else null (the field says [AccountsDisplay.LIMIT_INVALID]). */
fun parseCreditLimitCents(text: String): Long? = Money.parse(text.trim())?.takeIf { it.cents > 0 }?.cents

/** The field's text for a saved limit ("5000.00"), or "" for none. */
fun creditLimitText(cents: Long?): String = cents?.let { Money(it).toPlainString() }.orEmpty()

/** The account's typed-in limit as the field shows it ("5000.00"), or "". */
val Account.manualLimitText: String get() = manualCreditLimit?.toPlainString().orEmpty()

/**
 * [account] with a typed-in limit of [cents] (null: none), for a sheet closing with both fields typed: the alert amount
 * is checked against the limit saved in the same close (custom-amounts.md §3.3).
 */
fun accountWithManualLimit(account: Account, cents: Long?): Account = account.copy(manualCreditLimit = cents?.let(::Money))

suspend fun ConnectionsRepository.setCreditLimitCents(accountId: String, cents: Long?): ApiResult<Unit> =
    setCreditLimit(accountId, cents?.let(::Money))

/** What each of [saveClosingFields]'s saves came to; null = that field had nothing to save. */
data class ClosingSaves(val limit: ApiResult<Unit>?, val alert: ApiResult<Unit>?)

/**
 * The account settings sheet closing with typed text in both fields (custom-amounts.md §3.3): the credit limit (when
 * [saveLimit]; [limitCents] null removes it) is queued **before** the alert amount ([kind] + [alertCents]), so the server
 * checks the amount against the new limit. Both are queued before either is sent, in this order on every platform (two
 * separate Swift tasks can reach the queue in either order); each settles on its own.
 */
suspend fun ConnectionsRepository.saveClosingFields(
    accountId: String,
    saveLimit: Boolean,
    limitCents: Long?,
    kind: BalanceAlertKind?,
    alertCents: Long?,
): ClosingSaves = kotlinx.coroutines.coroutineScope {
    val undispatched = kotlinx.coroutines.CoroutineStart.UNDISPATCHED
    val limit = if (saveLimit) async(start = undispatched) { setCreditLimitCents(accountId, limitCents) } else null
    val alert = if (kind != null && alertCents != null) async(start = undispatched) { saveBalanceAlertAmount(accountId, kind, alertCents) } else null
    ClosingSaves(limit?.await(), alert?.await())
}
