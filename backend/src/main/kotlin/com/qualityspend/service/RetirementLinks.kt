package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.shared.api.RetirementAccountDto
import com.qualityspend.shared.api.RetirementLinkChangeDto
import com.qualityspend.shared.api.RetirementPausedDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.model.NOT_RETIREMENT_MESSAGE
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPauseReason
import com.qualityspend.shared.model.RetirementReleaseKind
import com.qualityspend.shared.model.accountTakenMessage
import java.time.Instant
import java.util.UUID

/** One linked account, as the overlay reads it (design/retirement-balances/plan.md §2.3). */
internal data class LinkRow(
    val personId: UUID,
    val accountId: UUID,
    val itemId: UUID,
    val institutionName: String?,
    val label: String,
    val mask: String?,
    val shown: Boolean,
    val itemConnected: Boolean,
    val balanceCents: Long?,
    val balanceAsOf: Instant?,
    val balanceUpdatedAt: Instant?,
    val missingSince: Instant?,
) {
    val title: String get() = retirementAccountTitle(label, mask)

    /** Its first problem in the order re-auth > hidden > missing > no balance; null when it syncs. */
    val problem: RetirementPauseReason?
        get() = when {
            !itemConnected -> RetirementPauseReason.Reauth
            !shown -> RetirementPauseReason.Hidden
            missingSince != null -> RetirementPauseReason.Missing
            balanceCents == null -> RetirementPauseReason.NoBalance
            else -> null
        }
}

/** What a person's balance reads as: the value the projection uses, its date, and why it isn't syncing. */
internal data class Overlay(
    val source: RetirementBalanceSource,
    val balanceCents: Long,
    val at: Instant,
    val asOf: Boolean,
    val paused: RetirementPausedDto?,
    /** Synced data's date, which the projection grows from; null for a typed value. */
    val growsFrom: Instant?,
)

/**
 * The read-time overlay: the stored (typed) balance with no links; the clamped sum dated by the oldest snapshot when
 * every link syncs; otherwise Paused, with whichever is newer of the typed value and the last synced total (the typed
 * value when any link has no balance: its last one is gone).
 */
internal fun overlay(storedCents: Long, storedAt: Instant, links: List<LinkRow>, storedSynced: Boolean = false): Overlay {
    val storedFrom = storedAt.takeIf { storedSynced }
    if (links.isEmpty()) return Overlay(RetirementBalanceSource.Typed, storedCents, storedAt, false, null, storedFrom)
    val sum = links.sumOf { it.balanceCents ?: 0L }.coerceIn(0L, RetirementMath.MAX_CENTS)
    val snapshot = links.minOf { it.balanceAsOf ?: it.balanceUpdatedAt ?: storedAt }
    val asOf = links.all { it.balanceAsOf != null }
    val first = links.filter { it.problem != null }.minByOrNull { it.problem!!.ordinal }
        ?: return Overlay(RetirementBalanceSource.Linked, sum, snapshot, asOf, null, snapshot)
    val paused = RetirementPausedDto(first.problem!!.wire, first.accountId.toString(), first.itemId.toString(), first.institutionName, first.title)
    val typedWins = links.any { it.balanceCents == null } || storedAt.isAfter(snapshot)
    return if (typedWins) {
        Overlay(RetirementBalanceSource.Paused, storedCents, storedAt, false, paused, storedFrom)
    } else {
        Overlay(RetirementBalanceSource.Paused, sum, snapshot, asOf, paused, snapshot)
    }
}

/** [this] stored person with the overlay of [links] applied (the release note only shows while nothing is linked). */
internal fun RetirementPersonDto.overlaid(links: List<LinkRow>): RetirementPersonDto {
    val o = overlay(balanceCents, Instant.parse(balanceUpdatedAt), links, storedSynced = growsFrom != null)
    return copy(
        growsFrom = o.growsFrom?.toString(),
        balanceCents = o.balanceCents,
        balanceUpdatedAt = o.at.toString(),
        balanceSource = o.source.wire,
        balanceAsOf = o.asOf,
        paused = o.paused,
        released = released.takeIf { links.isEmpty() },
        accountIds = links.map { it.accountId.toString() },
    )
}

/**
 * Linking retirement people to Plaid accounts: link, unlink, move and release, each under per-person row locks
 * (`SELECT … FOR UPDATE` in id order, so two changes can't deadlock), re-reading the links under the lock. A person's
 * stored balance is written only at transitions (unlinking the last account, a move taking it, release), and then with
 * the overlay's value and date at that moment, so the typed field shows exactly what was on screen.
 */
internal object RetirementLinks {

    private val LINKS_SQL =
        """SELECT l.person_id, a.id AS account_id, a.item_id, i.institution_name, a.type, a.subtype, a.mask, ${accountShown("a")} AS shown, i.status,
                  a.balance_current, a.balance_as_of, a.balance_updated_at, a.missing_since
           FROM retirement_person_accounts l
           JOIN retirement_people p ON p.id = l.person_id
           JOIN accounts a ON a.id = l.account_id
           JOIN plaid_items i ON i.id = a.item_id
           WHERE p.user_id = ?
           ORDER BY l.created_at, a.id"""

    /** Every link of the household's people, by person, in the order they were made. */
    fun links(tx: Tx, userId: UUID): Map<UUID, List<LinkRow>> =
        tx.query(LINKS_SQL, userId) {
            LinkRow(
                personId = it.uuid("person_id"),
                accountId = it.uuid("account_id"),
                itemId = it.uuid("item_id"),
                institutionName = it.getString("institution_name"),
                label = retirementAccountLabel(it.getString("type"), it.getString("subtype")) ?: "Account",
                mask = it.getString("mask"),
                shown = it.getBoolean("shown"),
                itemConnected = it.getString("status") == ItemStatus.Connected.db,
                balanceCents = it.longOrNull("balance_current"),
                balanceAsOf = it.instantOrNull("balance_as_of"),
                balanceUpdatedAt = it.instantOrNull("balance_updated_at"),
                missingSince = it.instantOrNull("missing_since"),
            )
        }.groupBy { it.personId }

    /**
     * Locks the household's people named in [ids] (all of them when null) in id order and returns the ones locked.
     * Every transition starts here: link, unlink and move lock the whole household (at most two people, and an account
     * may count for either); a typed save and a delete lock their person.
     */
    fun lockPeople(tx: Tx, userId: UUID, ids: Collection<UUID>? = null): Set<UUID> =
        if (ids == null) {
            tx.query("SELECT id FROM retirement_people WHERE user_id = ? ORDER BY id FOR UPDATE", userId) { it.uuid("id") }.toSet()
        } else {
            tx.query("SELECT id FROM retirement_people WHERE user_id = ? AND id = ANY(?) ORDER BY id FOR UPDATE", userId, tx.uuids(ids)) { it.uuid("id") }.toSet()
        }

    /** The person's stored (typed) balance and date. */
    private fun overlayOf(tx: Tx, personId: UUID, links: List<LinkRow>): Overlay =
        tx.one("SELECT balance_cents, balance_updated_at, balance_synced FROM retirement_people WHERE id = ?", personId) {
            overlay(it.getLong("balance_cents"), it.getTimestamp("balance_updated_at").toInstant(), links, it.getBoolean("balance_synced"))
        }!!

    /**
     * Writes [o]'s value and date as the typed balance, with a release note when [kind] is set. `balance_synced` keeps
     * whether that value is synced data (it then keeps growing from its date until a typed save).
     */
    private fun writeTyped(tx: Tx, personId: UUID, o: Overlay, kind: RetirementReleaseKind?, name: String?, now: Instant?) {
        tx.update(
            """UPDATE retirement_people SET balance_cents = ?, balance_updated_at = ?, links_released_at = ?, released_kind = ?,
                   released_name = ?, balance_synced = ?, updated_at = now()
               WHERE id = ?""",
            o.balanceCents, o.at, kind?.let { now }, kind?.wire, name?.take(MAX_RELEASED_NAME), o.growsFrom != null, personId,
        )
    }

    /** 404 unless both the person and the account are the household's (owner-only is checked by the route). */
    private fun requireBoth(tx: Tx, userId: UUID, personId: UUID, accountId: UUID) {
        tx.requireOwned(Owned.RETIREMENT_PERSON, personId, userId)
        tx.requireOwned(Owned.ACCOUNT, accountId, userId)
    }

    /**
     * PUT: [accountId] counts toward [personId]. Already theirs: nothing changes. Another person's: it moves, and if it
     * was their last account they're released (`moved`) at their total from before the move. A new link clears the
     * person's release note. 400 `not_retirement` for an account that isn't eligible or is hidden.
     */
    fun link(tx: Tx, userId: UUID, personId: UUID, accountId: UUID, now: Instant): RetirementLinkChangeDto {
        requireBoth(tx, userId, personId, accountId)
        if (personId !in lockPeople(tx, userId)) throw notFound(Owned.RETIREMENT_PERSON.label)
        val owner = tx.one("SELECT person_id FROM retirement_person_accounts WHERE account_id = ?", accountId) { it.uuid("person_id") }
        if (owner == personId) return RetirementLinkChangeDto()
        if (!tx.exists("SELECT 1 FROM $RETIREMENT_ACCOUNTS a WHERE a.id = ? AND a.user_id = ?", accountId, userId)) {
            throw badRequest(NOT_RETIREMENT_MESSAGE, code = "not_retirement")
        }
        var released: UUID? = null
        if (owner != null) {
            val ownerLinks = links(tx, userId)[owner].orEmpty()
            val before = overlayOf(tx, owner, ownerLinks)
            tx.update("DELETE FROM retirement_person_accounts WHERE account_id = ?", accountId)
            if (ownerLinks.none { it.accountId != accountId }) {
                val name = ownerLinks.firstOrNull { it.accountId == accountId }?.title
                writeTyped(tx, owner, before, RetirementReleaseKind.Moved, name, now)
                released = owner
            }
        }
        val inserted = tx.update(
            "INSERT INTO retirement_person_accounts (person_id, account_id) VALUES (?, ?) ON CONFLICT (account_id) DO NOTHING",
            personId, accountId,
        )
        if (inserted == 0) {
            // Can't happen under the household lock; kept so a future path that skips it fails clearly.
            val other = tx.one(
                "SELECT p.name FROM retirement_person_accounts l JOIN retirement_people p ON p.id = l.person_id WHERE l.account_id = ?",
                accountId,
            ) { it.getString("name") } ?: "someone else"
            throw conflict(accountTakenMessage(other), "account_taken")
        }
        tx.update(
            "UPDATE retirement_people SET links_released_at = NULL, released_kind = NULL, released_name = NULL WHERE id = ? AND links_released_at IS NOT NULL",
            personId,
        )
        return RetirementLinkChangeDto(movedFrom = owner?.toString(), releasedPersonId = released?.toString())
    }

    /**
     * DELETE: [accountId] stops counting toward [personId] (nothing happens if it didn't). Their last account: the
     * balance is typed again at the total shown just before (no release note: the person did it).
     */
    fun unlink(tx: Tx, userId: UUID, personId: UUID, accountId: UUID): RetirementLinkChangeDto {
        requireBoth(tx, userId, personId, accountId)
        if (personId !in lockPeople(tx, userId)) throw notFound(Owned.RETIREMENT_PERSON.label)
        val mine = links(tx, userId)[personId].orEmpty()
        if (mine.none { it.accountId == accountId }) return RetirementLinkChangeDto()
        val before = overlayOf(tx, personId, mine)
        tx.update("DELETE FROM retirement_person_accounts WHERE person_id = ? AND account_id = ?", personId, accountId)
        if (mine.any { it.accountId != accountId }) return RetirementLinkChangeDto()
        writeTyped(tx, personId, before, kind = null, name = null, now = null)
        return RetirementLinkChangeDto(releasedPersonId = personId.toString())
    }

    /**
     * Before a bank's accounts are deleted (unlinking it): every person with a link among [accountIds] is released.
     * Their balance becomes the overlay at this moment (hidden and missing links count at their last stored balances; a
     * link without one means the typed value), **all** their links are cleared (one bank of two included), and the note
     * names [institutionName]. Must run in the same transaction as the delete, before it.
     */
    fun releaseForAccounts(tx: Tx, userId: UUID, accountIds: Collection<UUID>, institutionName: String?, now: Instant): Set<UUID> {
        if (accountIds.isEmpty()) return emptySet()
        val ids = accountIds.toSet()
        val linkedPeople = tx.query(
            "SELECT DISTINCT person_id FROM retirement_person_accounts WHERE account_id = ANY(?)", tx.uuids(ids),
        ) { it.uuid("person_id") }
        if (linkedPeople.isEmpty()) return emptySet()
        lockPeople(tx, userId)
        val all = links(tx, userId)
        val released = all.filterValues { links -> links.any { it.accountId in ids } }.keys
        for (personId in released) {
            val o = overlayOf(tx, personId, all[personId].orEmpty())
            tx.update("DELETE FROM retirement_person_accounts WHERE person_id = ?", personId)
            writeTyped(tx, personId, o, RetirementReleaseKind.Unlinked, institutionName ?: DEFAULT_BANK_NAME, now)
        }
        return released
    }

    /**
     * What the Balance sheet offers: the household's shown, eligible accounts with their balances and who they count
     * for, retirement ones first, then by bank and title.
     */
    fun eligibleAccounts(tx: Tx, userId: UUID): List<RetirementAccountDto> =
        tx.query(
            """SELECT a.id, a.type, a.subtype, a.mask, a.balance_current, a.balance_as_of, a.balance_updated_at,
                      i.institution_name, i.status, l.person_id
               FROM $RETIREMENT_ACCOUNTS a
               JOIN plaid_items i ON i.id = a.item_id
               LEFT JOIN retirement_person_accounts l ON l.account_id = a.id
               WHERE a.user_id = ?""",
            userId,
        ) {
            val asOf = it.instantOrNull("balance_as_of")
            RetirementAccountDto(
                accountId = it.uuid("id").toString(),
                label = retirementAccountLabel(it.getString("type"), it.getString("subtype")) ?: "Investment",
                mask = it.getString("mask"),
                institutionName = it.getString("institution_name"),
                unmarked = retirementAccountUnmarked(it.getString("subtype")),
                balanceCents = it.longOrNull("balance_current"),
                balanceDate = (asOf ?: it.instantOrNull("balance_updated_at"))?.toString(),
                balanceAsOf = asOf != null,
                personId = it.getObject("person_id", UUID::class.java)?.toString(),
                itemStatus = ItemStatus.parse(it.getString("status")).connectionStatus.wire,
            )
        }.sortedWith(compareBy({ it.unmarked }, { it.institutionName.orEmpty().lowercase() }, { it.label }, { it.mask.orEmpty() }, { it.accountId }))

    /**
     * The daily refresh's banks: connected ones holding a linked retirement account, not synced in the last 20 hours
     * (design/retirement-balances/plan.md §2.8). Every household's.
     */
    fun itemsToRefresh(tx: Tx): List<UUID> =
        tx.query(
            """SELECT DISTINCT i.id FROM retirement_person_accounts l
               JOIN accounts a ON a.id = l.account_id JOIN plaid_items i ON i.id = a.item_id
               WHERE i.status = 'connected' AND (i.last_synced_at IS NULL OR i.last_synced_at < now() - interval '20 hours')
               ORDER BY i.id""",
        ) { it.uuid("id") }

    private const val MAX_RELEASED_NAME = 80
    private const val DEFAULT_BANK_NAME = "Your bank"
}
