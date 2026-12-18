package com.qualityspend.shared.display

import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementAccount
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementLinkChange
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.shared.model.RetirementLinkStep
import com.qualityspend.shared.model.RetirementPick
import com.qualityspend.shared.model.RetirementUndo
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPauseReason
import com.qualityspend.shared.model.RetirementPaused
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementReleaseKind
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

// ---------------------------------------------------------------------------------------------
// Retirement balances from Plaid (design/retirement-balances/plan.md §3, §5, §6): every word the Balance sheet, the
// person card's caption, person settings, the wizard, the snackbars and Accounts' "Counts toward retirement" show.
// The server decides eligibility, labels, the overlay and the sum; this only words them. Shared by Android, iOS and web.
// ---------------------------------------------------------------------------------------------

/** Which comes first in the Balance sheet: the typed field (keyboard up) or the accounts (keyboard down). */
enum class RetirementBalanceOrder { FieldFirst, AccountsFirst }

/** The Balance sheet, per state (plan §3.2). The editor always shows real amounts (Hide balances doesn't mask it). */
data class RetirementBalanceSheet(
    /** "Matt's balance". */
    val title: String,
    /** "Updated Nov 3, 2026" · "Synced 3 hours ago" · "Balance as of Dec 16" · "Last synced Dec 9". */
    val subtitle: String,
    val source: RetirementBalanceSource,
    val order: RetirementBalanceOrder,
    /** Open with the field focused and the keyboard up (Typed people who've typed before). */
    val focusField: Boolean,
    /** The one-time release note, first in the sheet. */
    val note: String?,
    /** Paused: why, first in the sheet (after any note). */
    val paused: RetirementPausedView?,
    /** The typed field's label; null when the balance syncs (no field). */
    val fieldLabel: String?,
    /** Under the field: "A newer sync replaces this." (paused) or the no-accounts hint (owner). */
    val fieldHelper: String?,
    /** Linked: the read-only total row instead of the field. */
    val total: RetirementBalanceTotal?,
    val sections: List<RetirementAccountSection>,
    /** The last line: what ticking does, or who can change links. */
    val helper: String?,
    /** The Save footer (whenever there's a field). */
    val showSave: Boolean,
)

/** Linked: "Balance today" / "From 2 accounts", and the amount. */
data class RetirementBalanceTotal(val label: String, val detail: String, val amount: String, val spoken: String)

/**
 * Why the person isn't syncing. [isReauth]: draw [title] with `ConnectionStatusText(NeedsReauth)` (warning icon +
 * words), [body] muted under it, and [fixLabel] as the button (null for members). Otherwise an InfoNote of [title]
 * ([hiddenIcon]: the EyeOff icon, else Info).
 */
data class RetirementPausedView(
    val reason: RetirementPauseReason,
    val isReauth: Boolean,
    val hiddenIcon: Boolean,
    val title: String,
    val body: String?,
    val fixLabel: String?,
    /** The bank to fix (Plaid update mode). */
    val itemId: String,
)

data class RetirementAccountSection(val header: String, val rows: List<RetirementAccountRow>)

/**
 * One account row: a checkbox row with an amount ([checkable] false: a plain row, for members). [spoken] is the
 * TalkBack label without the checkbox state; [moveAction] the custom action on another person's account.
 */
data class RetirementAccountRow(
    val accountId: String,
    val title: String,
    val subtitle: String,
    val amount: String?,
    val checked: Boolean,
    val checkable: Boolean,
    val spoken: String,
    val moveAction: String?,
)

/** The person card's caption under "Balance today" (plan §3.1). [isReauth]: draw with `ConnectionStatusText`. */
data class RetirementBalanceCaption(val text: String, val isReauth: Boolean)

/** Accounts › account settings: the "Counts toward retirement" row and its picker (plan §3.5). */
data class RetirementCountsToward(
    val title: String,
    /** "Matt" / "Kelly" / "No". */
    val subtitle: String,
    val sheetTitle: String,
    val sheetSubtitle: String,
    /** The people by position, then "Not counted" ([RetirementCountsOption.personId] null). Plain names, no person squares. */
    val options: List<RetirementCountsOption>,
    /** Members see the row but can't open the picker. */
    val canChange: Boolean,
)

data class RetirementCountsOption(val personId: String?, val label: String, val selected: Boolean)

object RetirementBalanceDisplay {
    const val TYPED_FIELD_LABEL = "All retirement accounts, today"
    const val PAUSED_FIELD_LABEL = "Balance until it syncs again"
    /** The field under the accounts (a released person: accounts first; mockups G and S). */
    const val OR_TYPE_LABEL = "Or type it in"
    const val SYNC_HEADER = "Sync from your accounts"
    const val SYNCED_HEADER = "Synced accounts"
    const val UNMARKED_HEADER = "Not marked as retirement"
    const val TICK_HELPER = "Ticked accounts sync this balance. Contributions stay as you typed them."
    const val LINKED_HELPER = "Banks can report investment balances up to a day late. Contributions stay as you typed them."
    const val PAUSED_HELPER = "A newer sync replaces this."
    const val NO_ACCOUNTS_HELPER = "Link the bank that holds your 401(k) or IRA in Accounts, and this fills in by itself."
    const val TOTAL_LABEL = "Balance today"
    const val WIZARD_BODY = "Tick the accounts to sync, or type the total."
    const val COUNTS_TITLE = "Counts toward retirement"
    const val COUNTS_SUBTITLE = "Its balance syncs into that person's retirement balance."
    const val NOT_COUNTED = "Not counted"
    private const val BANK = "The bank"

    // ---------- Dates (plan §2.4): "Balance as of" only when the date is Plaid's; never colored ----------

    private fun date(at: Instant, zone: TimeZone) = at.toLocalDateTime(zone).date

    /** "just now", "3 hours ago", "yesterday", then "Dec 2". */
    fun relative(at: Instant, now: Instant, zone: TimeZone): String = Formatters.ago(at, now, thenDate = date(at, zone))

    /** "synced 3 hours ago" or "balance as of Dec 16" (lower case, for joining after "·"). */
    fun syncedPhrase(at: Instant, asOf: Boolean, now: Instant, zone: TimeZone): String =
        if (asOf) "balance as of ${Formatters.shortDate(date(at, zone))}" else "synced ${relative(at, now, zone)}"

    /** "Synced 3 hours ago" / "Balance as of Dec 16". */
    fun syncedText(at: Instant, asOf: Boolean, now: Instant, zone: TimeZone): String =
        syncedPhrase(at, asOf, now, zone).replaceFirstChar { it.uppercase() }

    /** When the person's accounts last synced: the oldest listed snapshot, else the person's own date. */
    fun lastSynced(r: Retirement, p: RetirementPerson): Instant =
        r.eligibleAccounts.filter { it.accountId in p.accountIds }.mapNotNull { it.balanceDate }.minOrNull() ?: p.balanceUpdatedAt

    /** "Last synced Dec 9". */
    fun lastSyncedText(r: Retirement, p: RetirementPerson, zone: TimeZone): String =
        "Last synced ${Formatters.shortDate(date(lastSynced(r, p), zone))}"

    // ---------- Accounts ----------

    /** An account's amount as reported, a negative one with a real minus: "−$120.00". */
    fun amount(m: Money): String = m.format().let { if (m.cents < 0) "−" + it.removePrefix("-") else it }

    /** The ticked accounts' total as the server computes it: never below $0 (the wizard's create sends this). */
    fun tickedTotal(accounts: List<RetirementAccount>, ids: Collection<String>): Money =
        Money(accounts.filter { it.accountId in ids }.sumOf { it.balance?.cents ?: 0L }.coerceIn(0L, RetirementMath.MAX_CENTS))

    private fun bank(name: String?) = name?.takeIf { it.isNotBlank() } ?: BANK

    private fun otherName(r: Retirement, personId: String?): String? = personId?.let { r.person(it)?.name }

    /** "From 2 accounts" / "From 401(k) ••3318". */
    fun fromText(r: Retirement, p: RetirementPerson): String =
        if (p.accountIds.size == 1) {
            "From " + (r.eligibleAccounts.firstOrNull { it.accountId == p.accountIds.single() }?.title ?: p.paused?.accountLabel ?: "1 account")
        } else {
            "From ${p.accountIds.size} accounts"
        }

    private fun row(
        r: Retirement,
        p: RetirementPerson,
        a: RetirementAccount,
        checkable: Boolean,
        now: Instant,
        zone: TimeZone,
    ): RetirementAccountRow {
        val mine = a.accountId in p.accountIds
        val other = otherName(r, a.personId.takeIf { !mine })
        val name = bank(a.institutionName)
        val detail = when {
            other != null -> "counted for $other"
            !mine -> null
            a.itemStatus == ConnectionStatus.NeedsReauth -> "needs re-auth"
            p.paused?.accountId == a.accountId && p.paused.reason != RetirementPauseReason.Reauth -> "not syncing"
            a.balance == null -> "not syncing"
            p.balanceSource == RetirementBalanceSource.Typed -> null
            a.balanceDate != null -> syncedPhrase(a.balanceDate, a.balanceAsOf, now, zone)
            else -> null
        }
        val amount = a.balance?.let(::amount)
        return RetirementAccountRow(
            accountId = a.accountId,
            title = a.title,
            subtitle = listOfNotNull(name, detail).joinToString(" · "),
            amount = amount,
            checked = mine,
            checkable = checkable,
            spoken = listOfNotNull(a.title, name, amount, other?.let { "counted for $it" }).joinToString(", "),
            moveAction = if (checkable && other != null) "Move to ${p.name}" else null,
        )
    }

    /** A linked account hidden in Accounts isn't offered; its person's row still shows, checked, with no amount. */
    private fun hiddenRow(p: RetirementPerson, paused: RetirementPaused, checkable: Boolean) = RetirementAccountRow(
        accountId = paused.accountId,
        title = paused.accountLabel,
        subtitle = "${bank(paused.institutionName)} · hidden in Accounts",
        amount = null,
        checked = true,
        checkable = checkable,
        spoken = "${paused.accountLabel}, ${bank(paused.institutionName)}, hidden in Accounts",
        moveAction = null,
    )

    private fun sections(
        r: Retirement,
        p: RetirementPerson,
        firstHeader: String,
        checkable: Boolean,
        onlyMine: Boolean,
        now: Instant,
        zone: TimeZone,
    ): List<RetirementAccountSection> {
        val shown = r.eligibleAccounts.filter { !onlyMine || it.accountId in p.accountIds }
        val hidden = p.paused?.takeIf { it.reason == RetirementPauseReason.Hidden && r.eligibleAccounts.none { a -> a.accountId == it.accountId } }
        val marked = shown.filter { !it.unmarked }.map { row(r, p, it, checkable, now, zone) } +
            listOfNotNull(hidden?.let { hiddenRow(p, it, checkable) })
        val unmarked = shown.filter { it.unmarked }.map { row(r, p, it, checkable, now, zone) }
        return listOfNotNull(
            RetirementAccountSection(firstHeader, marked).takeIf { marked.isNotEmpty() },
            RetirementAccountSection(UNMARKED_HEADER, unmarked).takeIf { unmarked.isNotEmpty() },
        )
    }

    // ---------- Notes and the paused block ----------

    /**
     * The release note, from kind, name and date: "Fidelity was unlinked, so this balance is typed in again. It's the
     * last synced balance, from Dec 14." / "Roth IRA ••0912 moved to Matt, so …". Null when there's none.
     */
    fun releasedNote(r: Retirement, p: RetirementPerson, zone: TimeZone): String? {
        val released = p.released ?: return null
        val from = Formatters.shortDate(date(p.balanceUpdatedAt, zone))
        val what = when (released.kind) {
            RetirementReleaseKind.Unlinked -> "${bank(released.name)} was unlinked"
            RetirementReleaseKind.Moved -> {
                val to = r.people.firstOrNull { it.id != p.id }?.name ?: "the other person"
                "${released.name ?: "Its account"} moved to $to"
            }
        }
        return "$what, so this balance is typed in again. It's the last synced balance, from $from."
    }

    /**
     * Paused (plan §3.2): re-auth gets the status line, a body and Fix (owner; members are told to ask [ownerName]);
     * the others get one InfoNote sentence.
     */
    fun pausedView(p: RetirementPerson, canEdit: Boolean, ownerName: String, zone: TimeZone): RetirementPausedView? {
        val paused = p.paused?.takeIf { p.balanceSource == RetirementBalanceSource.Paused } ?: return null
        val bank = bank(paused.institutionName)
        val label = paused.accountLabel
        return when (paused.reason) {
            RetirementPauseReason.Reauth -> {
                val from = Formatters.shortDate(date(p.balanceUpdatedAt, zone))
                val body = "Showing the balance from $from. It syncs again once $bank is fixed." +
                    if (canEdit) "" else " Ask $ownerName to fix it in Accounts."
                RetirementPausedView(paused.reason, true, false, "$bank needs re-auth", body, if (canEdit) "Fix $bank" else null, paused.itemId)
            }
            RetirementPauseReason.Hidden ->
                RetirementPausedView(paused.reason, false, true, "$label is hidden in Accounts. Show it there to sync again.", null, null, paused.itemId)
            RetirementPauseReason.Missing ->
                RetirementPausedView(paused.reason, false, false, "$bank stopped sending $label. It syncs again if it comes back.", null, null, paused.itemId)
            RetirementPauseReason.NoBalance ->
                RetirementPausedView(paused.reason, false, false, "$bank didn't send a balance for $label. It syncs again when it does.", null, null, paused.itemId)
        }
    }

    // ---------- The Balance sheet ----------

    /**
     * The Balance sheet for [personId] (null when unknown). [canEdit]: the family's owner (members can still type a
     * balance, but not change links); [ownerName] for the members' lines.
     */
    fun sheet(r: Retirement, personId: String, canEdit: Boolean, ownerName: String, now: Instant, zone: TimeZone): RetirementBalanceSheet? {
        val p = r.person(personId) ?: return null
        val title = "${p.name}'s balance"
        val offers = r.eligibleAccounts.isNotEmpty()
        return when (p.balanceSource) {
            RetirementBalanceSource.Typed -> {
                val released = p.released != null
                val showAccounts = canEdit && offers
                val accountsFirst = released && showAccounts
                RetirementBalanceSheet(
                    title = title,
                    subtitle = "Updated ${RetirementDisplay.balanceUpdatedText(p, zone)}",
                    source = p.balanceSource,
                    order = if (accountsFirst) RetirementBalanceOrder.AccountsFirst else RetirementBalanceOrder.FieldFirst,
                    focusField = !accountsFirst,
                    note = releasedNote(r, p, zone),
                    paused = null,
                    fieldLabel = if (accountsFirst) OR_TYPE_LABEL else TYPED_FIELD_LABEL,
                    fieldHelper = NO_ACCOUNTS_HELPER.takeIf { canEdit && !offers },
                    total = null,
                    sections = if (showAccounts) sections(r, p, SYNC_HEADER, checkable = true, onlyMine = false, now, zone) else emptyList(),
                    helper = TICK_HELPER.takeIf { showAccounts },
                    showSave = true,
                )
            }
            RetirementBalanceSource.Linked -> RetirementBalanceSheet(
                title = title,
                subtitle = syncedText(p.balanceUpdatedAt, p.balanceAsOf, now, zone),
                source = p.balanceSource,
                order = RetirementBalanceOrder.AccountsFirst,
                focusField = false,
                note = null,
                paused = null,
                fieldLabel = null,
                fieldHelper = null,
                total = total(r, p),
                sections = sections(r, p, SYNCED_HEADER, checkable = canEdit, onlyMine = !canEdit, now, zone),
                helper = if (canEdit) LINKED_HELPER else "Only $ownerName can change synced accounts.",
                showSave = false,
            )
            RetirementBalanceSource.Paused -> RetirementBalanceSheet(
                title = title,
                subtitle = lastSyncedText(r, p, zone),
                source = p.balanceSource,
                order = RetirementBalanceOrder.FieldFirst,
                focusField = false,
                note = null,
                paused = pausedView(p, canEdit, ownerName, zone),
                fieldLabel = PAUSED_FIELD_LABEL,
                fieldHelper = PAUSED_HELPER,
                total = null,
                sections = sections(r, p, SYNCED_HEADER, checkable = canEdit, onlyMine = !canEdit, now, zone),
                helper = if (canEdit) null else "Only $ownerName can change synced accounts.",
                showSave = true,
            )
        }
    }

    private fun total(r: Retirement, p: RetirementPerson): RetirementBalanceTotal {
        val detail = fromText(r, p)
        val amount = p.balance.format()
        return RetirementBalanceTotal(TOTAL_LABEL, detail, amount, "$TOTAL_LABEL, $amount, ${detail.replaceFirstChar { it.lowercase() }}")
    }

    // ---------- Person card, settings row ----------

    /** "Synced 3 hours ago · 2 accounts" / "Balance as of Dec 16 · 401(k) ••3318" / "Fidelity needs re-auth" / "Not syncing · last synced Dec 9"; null when typed. */
    fun caption(r: Retirement, p: RetirementPerson, now: Instant, zone: TimeZone): RetirementBalanceCaption? = when (p.balanceSource) {
        RetirementBalanceSource.Typed -> null
        RetirementBalanceSource.Linked -> {
            val what = if (p.accountIds.size == 1) fromText(r, p).removePrefix("From ") else "${p.accountIds.size} accounts"
            RetirementBalanceCaption("${syncedText(p.balanceUpdatedAt, p.balanceAsOf, now, zone)} · $what", false)
        }
        RetirementBalanceSource.Paused ->
            if (p.paused?.reason == RetirementPauseReason.Reauth) {
                RetirementBalanceCaption("${bank(p.paused.institutionName)} needs re-auth", true)
            } else {
                RetirementBalanceCaption("Not syncing · ${lastSyncedText(r, p, zone).replaceFirstChar { it.lowercase() }}", false)
            }
    }

    /** Person settings' "Balance today" suffix: "synced 3 hours ago" / "Fidelity needs re-auth" / "not syncing"; null when typed. */
    fun settingsSuffix(p: RetirementPerson, now: Instant, zone: TimeZone): String? = when (p.balanceSource) {
        RetirementBalanceSource.Typed -> null
        RetirementBalanceSource.Linked -> syncedPhrase(p.balanceUpdatedAt, p.balanceAsOf, now, zone)
        RetirementBalanceSource.Paused ->
            if (p.paused?.reason == RetirementPauseReason.Reauth) "${bank(p.paused.institutionName)} needs re-auth" else "not syncing"
    }

    /**
     * Person settings with the Balance today row's suffix (plan §3.4): "$1,007,700.58 · synced 3 hours ago". The amount
     * keeps the card's mask; the suffix has no amount, so it's never masked. Typed people: [settings] as is.
     */
    fun settingsWithSuffix(settings: RetirementSheetUi.Settings, p: RetirementPerson, now: Instant, zone: TimeZone): RetirementSheetUi.Settings {
        val suffix = settingsSuffix(p, now, zone) ?: return settings
        return settings.copy(
            rows = settings.rows.map { row ->
                if (row.field != RetirementField.Balance) {
                    row
                } else {
                    row.copy(value = "${row.value} · $suffix", spokenValue = "${row.spokenValue ?: row.value}, $suffix")
                }
            },
        )
    }

    /**
     * TalkBack for the card's Balance today row. Typed: [RetirementDisplay.balanceDescription]. Linked: "Matt's balance
     * today $1,007,700.58, synced 3 hours ago from 2 accounts. Open". Paused: "…, Fidelity needs re-auth, last synced
     * Dec 9. Update". Never an amount while masked.
     */
    fun cardDescription(r: Retirement, p: RetirementPerson, now: Instant, zone: TimeZone, visibility: AmountVisibility): String {
        val start = "${p.name}'s balance today ${visibility.spoken { p.balance.format() }}"
        return when (p.balanceSource) {
            RetirementBalanceSource.Typed -> RetirementDisplay.balanceDescription(p, zone, visibility)
            RetirementBalanceSource.Linked ->
                "$start, ${syncedPhrase(p.balanceUpdatedAt, p.balanceAsOf, now, zone)} ${fromText(r, p).replaceFirstChar { it.lowercase() }}. Open"
            RetirementBalanceSource.Paused -> {
                val why = if (p.paused?.reason == RetirementPauseReason.Reauth) "${bank(p.paused.institutionName)} needs re-auth" else "not syncing"
                "$start, $why, ${lastSyncedText(r, p, zone).replaceFirstChar { it.lowercase() }}. Update"
            }
        }
    }

    // ---------- Snackbars (with Undo) ----------

    /**
     * After a tick or untick of [accountId] for [personId], on the plan [after] it: "Roth IRA ••0912 moved to Matt."
     * (+ " Kelly's balance is typed in again." when that was Kelly's last), or "Matt's balance is typed in again." after
     * unticking someone's last account. Null when there's nothing to say.
     */
    fun snackbar(after: Retirement, personId: String, accountId: String, change: RetirementLinkChange): String? {
        val person = after.person(personId)
        val released = otherName(after, change.releasedPersonId)?.let { "$it's balance is typed in again." }
        if (change.movedFrom == null) return released.takeIf { change.releasedPersonId == personId }
        val title = after.eligibleAccounts.firstOrNull { it.accountId == accountId }?.title ?: "The account"
        val moved = "$title moved to ${person?.name ?: "them"}."
        return listOfNotNull(moved, released).joinToString(" ")
    }

    /**
     * The snackbar and Undo after [personId] ticked ([linked]) or unticked [accountId], on the plan [after] it (the
     * Balance sheet and Accounts' "Counts toward retirement" alike; "Not counted" is an untick by the person it counted
     * for). A move offers Undo back to the person it came from; an untick that typed [personId]'s balance in again offers
     * linking it back. Null when there's nothing to say.
     */
    fun linkOutcome(after: Retirement, personId: String, accountId: String, linked: Boolean, change: RetirementLinkChange): RetirementLinkOutcome? {
        val text = snackbar(after, personId, accountId, change) ?: return null
        val from = change.movedFrom
        val undo = when {
            linked && from != null -> RetirementUndo(from, accountId)
            !linked && change.releasedPersonId == personId -> RetirementUndo(personId, accountId)
            else -> null
        }
        return RetirementLinkOutcome(text, undo)
    }

    /**
     * Accounts' "Counts toward retirement" pick of [personId] (null: "Not counted") for [accountId]: what to send, or null
     * for nothing. The person it already counts for, or "Not counted" for an account nobody has, is no change; an account
     * that can't count, or a person not in the plan, is nothing. "Not counted" unlinks it from the person it counted for;
     * anyone else links it to them (the server moves it). An account still pointing at a deleted person counts for nobody.
     */
    fun pickTarget(r: Retirement, accountId: String, personId: String?): RetirementPick? {
        val account = r.eligibleAccounts.firstOrNull { it.accountId == accountId } ?: return null
        val current = account.personId?.takeIf { id -> r.people.any { it.id == id } }
        if (personId == current) return null
        if (personId == null) return current?.let { RetirementPick(it, linked = false) }
        if (r.people.none { it.id == personId }) return null
        return RetirementPick(personId, linked = true)
    }

    /**
     * The notice on Retirement after the wizard's Save linked each ticked account ([steps], in order): the first failure's
     * message (no Undo; the person stays typed at the ticked sum), else the last move's snackbar with its Undo, else null.
     */
    fun addedNotice(steps: List<RetirementLinkStep>): RetirementLinkOutcome? {
        steps.firstOrNull { it.error != null }?.let { return RetirementLinkOutcome(it.error!!, null) }
        return steps.lastOrNull { it.outcome != null }?.outcome
    }

    // ---------- Wizard step 3 ----------

    /** The review line: "$1,007,700.58 · synced from 2 accounts" (one: "· synced from 401(k) ••3318"). */
    fun wizardReview(r: Retirement, accountIds: List<String>): String {
        val total = tickedTotal(r.eligibleAccounts, accountIds).format()
        val from = if (accountIds.size == 1) {
            r.eligibleAccounts.firstOrNull { it.accountId == accountIds.single() }?.title ?: "1 account"
        } else {
            "${accountIds.size} accounts"
        }
        return "$total · synced from $from"
    }

    /** Wizard step 3 with accounts ticked: "Balance today" / "From 2 accounts" and their clamped sum (null: none ticked). */
    fun wizardTotal(r: Retirement, accountIds: List<String>): RetirementBalanceTotal? {
        if (accountIds.isEmpty()) return null
        val detail = if (accountIds.size == 1) {
            "From " + (r.eligibleAccounts.firstOrNull { it.accountId == accountIds.single() }?.title ?: "1 account")
        } else {
            "From ${accountIds.size} accounts"
        }
        val amount = tickedTotal(r.eligibleAccounts, accountIds).format()
        return RetirementBalanceTotal(TOTAL_LABEL, detail, amount, "$TOTAL_LABEL, $amount, ${detail.replaceFirstChar { it.lowercase() }}")
    }

    /** Wizard step 3's accounts (accounts first, nobody's yet): the rows for a person not added yet, ticked by [accountIds]. */
    fun wizardSections(r: Retirement, name: String, accountIds: List<String>, now: Instant, zone: TimeZone): List<RetirementAccountSection> {
        val draft = RetirementPerson(
            "", -1, name, kotlinx.datetime.YearMonth(2000, 1), Money.ZERO, 0, 0, 0, 0, Money.ZERO, now,
            kotlinx.datetime.YearMonth(2000, 1), 60, 30, accountIds = accountIds,
        )
        return sections(r, draft, SYNC_HEADER, checkable = true, onlyMine = false, now, zone)
    }

    // ---------- Accounts › account settings ----------

    /** The row and picker for [accountId]; null when the account can't count toward retirement or Retirement has nobody. */
    fun countsToward(r: Retirement, accountId: String, canEdit: Boolean): RetirementCountsToward? {
        val account = r.eligibleAccounts.firstOrNull { it.accountId == accountId } ?: return null
        if (r.people.isEmpty()) return null
        val owner = r.people.firstOrNull { it.id == account.personId }
        return RetirementCountsToward(
            title = COUNTS_TITLE,
            subtitle = owner?.name ?: "No",
            sheetTitle = COUNTS_TITLE,
            sheetSubtitle = COUNTS_SUBTITLE,
            options = r.people.sortedBy { it.position }.map { RetirementCountsOption(it.id, it.name, it.id == owner?.id) } +
                RetirementCountsOption(null, NOT_COUNTED, owner == null),
            canChange = canEdit,
        )
    }
}
