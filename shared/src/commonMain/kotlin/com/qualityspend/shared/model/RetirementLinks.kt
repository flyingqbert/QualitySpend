package com.qualityspend.shared.model

import kotlin.time.Instant

// ---------- Retirement balances from Plaid (design/retirement-balances/plan.md) ----------
// The server owns eligibility, labels, the overlay and the sum; shared owns the words (display/RetirementBalanceDisplay.kt).

/** Where a person's balance comes from. Unknown wire values read as [Typed]. */
enum class RetirementBalanceSource(val wire: String) {
    /** Typed in by hand (including after a release). */
    Typed("typed"),
    /** The sum of the linked accounts' balances, every one syncing. */
    Linked("linked"),
    /** Linked, but one account isn't syncing ([RetirementPerson.paused] says why); the typed field is back. */
    Paused("paused");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: Typed
    }
}

/** Why a linked person is paused, in the order the server picks the first one. Unknown values read as [NoBalance]. */
enum class RetirementPauseReason(val wire: String) {
    Reauth("reauth"), Hidden("hidden"), Missing("missing"), NoBalance("no_balance");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: NoBalance
    }
}

/** Why a person's links were cleared. Unknown values read as [Unlinked]. */
enum class RetirementReleaseKind(val wire: String) {
    /** Their bank was unlinked; the name is the bank's. */
    Unlinked("unlinked"),
    /** Their last account now counts for the other person; the name is the account's title. */
    Moved("moved");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: Unlinked
    }
}

/** The first linked account that isn't syncing. [accountLabel] is its row title ("401(k) ••3318"). */
data class RetirementPaused(
    val reason: RetirementPauseReason,
    val accountId: String,
    val itemId: String,
    val institutionName: String?,
    val accountLabel: String,
)

/** A release note: shown once on the Balance sheet until a typed save or a new link clears it. */
data class RetirementReleased(val at: Instant, val kind: RetirementReleaseKind, val name: String?)

/**
 * One account that can count toward retirement (the server's list; shown accounts only). [label] is the server's
 * ("401(k)"); [balance] as Plaid reports it (may be negative or missing).
 */
data class RetirementAccount(
    val accountId: String,
    val label: String,
    val mask: String?,
    val institutionName: String?,
    /** Offered under "Not marked as retirement". */
    val unmarked: Boolean,
    val balance: Money?,
    /** Plaid's own as-of time when [balanceAsOf], else when it was synced. */
    val balanceDate: Instant?,
    val balanceAsOf: Boolean,
    /** Who it counts for, if anyone. */
    val personId: String?,
    val itemStatus: ConnectionStatus,
) {
    /** "401(k) ••3318". */
    val title: String get() = retirementAccountTitle(label, mask)
}

/** "401(k) ••3318", or just the label without a mask (the server builds paused and moved names the same way). */
fun retirementAccountTitle(label: String, mask: String?): String = if (mask.isNullOrBlank()) label else "$label ••$mask"

/** What a link or unlink changed besides the tick, for the snackbar and Undo. */
data class RetirementLinkChange(
    /** The person the account counted for before (a move). */
    val movedFrom: String? = null,
    /** A person whose balance is typed in again: their last account was moved away or unticked. */
    val releasedPersonId: String? = null,
)

/** Undo after a link change: count [accountId] for [personId] again (a link; never restores an older typed balance, plan Q7). */
data class RetirementUndo(val personId: String, val accountId: String)

/** What a tick, untick or "Counts toward retirement" pick says: the snackbar's [text] and its Undo (null: none). */
data class RetirementLinkOutcome(val text: String, val undo: RetirementUndo?)

/**
 * What a pick in Accounts' "Counts toward retirement" sends: link the account to [personId] ([linked], moving it from the
 * other person), or unlink it from [personId], the person it counted for ("Not counted"). `RetirementBalanceDisplay.pickTarget`.
 */
data class RetirementPick(val personId: String, val linked: Boolean)

/**
 * One link of the wizard's Save (`addPersonAndLink`): the failure's message ([error]), or on success what it says
 * ([outcome]; null: nothing). `RetirementBalanceDisplay.addedNotice` picks the notice from them.
 */
data class RetirementLinkStep(val error: String?, val outcome: RetirementLinkOutcome?)

/**
 * A person created with accounts ticked (the wizard): [person] as the plan now has them, and what to say on Retirement
 * afterwards: the first failed link's message (the person stays typed at the ticked sum), else a move's snackbar.
 */
data class RetirementAdded(val person: RetirementPerson, val notice: RetirementLinkOutcome?)

/** A link or unlink's result: the whole plan as the server now has it, and what changed. */
data class RetirementLinkResult(val retirement: Retirement, val change: RetirementLinkChange)

/** The server's 409 `balance_linked` message: a Linked person's balance can't be typed. */
const val BALANCE_LINKED_MESSAGE = "This balance syncs from linked accounts."

/** The server's 400 `not_retirement` message: the account isn't one that can count toward retirement (or is hidden). */
const val NOT_RETIREMENT_MESSAGE = "This account can't count toward retirement."

/** The server's 409 `account_taken` message: someone else linked it first ([other] = who it counts for now). */
fun accountTakenMessage(other: String) = "This account was just linked to $other."

/**
 * The plan after [personId] ticks [accountId], as the server will work it out from what's cached: the repositories'
 * optimistic copy (and the fake backend's answer). The account moves from whoever it counted for; a person left with
 * no accounts is Typed again at the total they showed (a move also leaves a release note). Null when the person or
 * the account isn't known, or nothing changes.
 */
fun Retirement.withLink(personId: String, accountId: String, now: Instant): RetirementLinkResult? {
    val person = person(personId) ?: return null
    val account = eligibleAccounts.firstOrNull { it.accountId == accountId } ?: return null
    if (accountId in person.accountIds) return null
    val from = people.firstOrNull { it.id != personId && accountId in it.accountIds }
    val accounts = eligibleAccounts.map { if (it.accountId == accountId) it.copy(personId = personId) else it }
    var released: String? = null
    val next = people.map { p ->
        when (p.id) {
            personId -> p.copy(accountIds = p.accountIds + accountId, released = null).overlaid(accounts, now)
            from?.id -> {
                val left = p.accountIds - accountId
                if (left.isEmpty()) {
                    released = p.id
                    p.typedAgain(RetirementReleased(now, RetirementReleaseKind.Moved, account.title))
                } else {
                    p.copy(accountIds = left).overlaid(accounts, now)
                }
            }
            else -> p
        }
    }
    return RetirementLinkResult(copy(people = next, eligibleAccounts = accounts, outlook = null), RetirementLinkChange(from?.id, released))
}

/** The plan after [personId] unticks [accountId] (see [withLink]); null when it isn't theirs. [now]: for the growth years. */
fun Retirement.withoutLink(personId: String, accountId: String, now: Instant? = null): RetirementLinkResult? {
    val person = person(personId) ?: return null
    if (accountId !in person.accountIds) return null
    val accounts = eligibleAccounts.map { if (it.accountId == accountId) it.copy(personId = null) else it }
    val left = person.accountIds - accountId
    val after = if (left.isEmpty()) person.typedAgain(null) else person.copy(accountIds = left).overlaid(accounts, now)
    return RetirementLinkResult(
        copy(people = people.map { if (it.id == personId) after else it }, eligibleAccounts = accounts, outlook = null),
        RetirementLinkChange(releasedPersonId = personId.takeIf { left.isEmpty() }),
    )
}

/** No accounts: Typed at the balance it showed (the server writes the same value and date; still synced data, so it keeps growing). */
private fun RetirementPerson.typedAgain(note: RetirementReleased?) = copy(
    balanceSource = RetirementBalanceSource.Typed, balanceAsOf = false, paused = null, released = note, accountIds = emptyList(),
)

/**
 * Linked at the clamped sum (dated by the oldest balance) when every account is listed with a balance and its bank
 * connected; else Paused, keeping the balance shown. Hidden accounts aren't listed, so they read as hidden.
 */
private fun RetirementPerson.overlaid(accounts: List<RetirementAccount>, now: Instant?): RetirementPerson {
    val mine = accountIds.map { id -> id to accounts.firstOrNull { it.accountId == id } }
    val problem = mine.mapNotNull { (id, a) ->
        when {
            a == null -> RetirementPauseReason.Hidden to (id to a)
            a.itemStatus == ConnectionStatus.NeedsReauth -> RetirementPauseReason.Reauth to (id to a)
            a.balance == null -> RetirementPauseReason.NoBalance to (id to a)
            else -> null
        }
    }.minByOrNull { it.first.ordinal }
    if (problem == null) {
        val listed = mine.map { it.second!! }
        val sum = listed.sumOf { it.balance!!.cents }.coerceIn(0, RetirementMath.MAX_CENTS)
        val at = listed.mapNotNull { it.balanceDate }.minOrNull() ?: balanceUpdatedAt
        return copy(
            balance = Money(sum),
            balanceUpdatedAt = at,
            growsFrom = at,
            growthYears = if (now == null) growthYears else RetirementMath.growthYears(at, now),
            balanceSource = RetirementBalanceSource.Linked,
            balanceAsOf = listed.all { it.balanceAsOf },
            paused = null,
        )
    }
    val (reason, at) = problem
    val (id, a) = at
    return copy(
        balanceSource = RetirementBalanceSource.Paused,
        balanceAsOf = false,
        paused = RetirementPaused(reason, id, paused?.itemId.orEmpty(), a?.institutionName, a?.title ?: paused?.accountLabel.orEmpty()),
    )
}
