package com.qualityspend.service

import com.qualityspend.ApiException
import com.qualityspend.auth.FamilyRole
import com.qualityspend.auth.UserContext
import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.FamilyDto
import com.qualityspend.shared.api.FamilyInviteDto
import com.qualityspend.shared.api.FamilyMemberDto
import com.qualityspend.shared.api.FamilyPersonDto
import io.ktor.http.HttpStatusCode
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.UUID

/**
 * Family accounts: an owner invites someone by email; that person (signed in with that verified email) joins with
 * the code and from then on reads and edits the owner's data ([UserContext.userId] becomes the owner's id).
 *
 * Codes are 8 characters from an unambiguous alphabet, shown `ABCD-EFGH`; only their SHA-256 is stored. A bad,
 * expired, used or someone else's code all get the same 404, so a code can't be probed.
 */
class FamilyService(
    private val db: Db,
    private val clock: Clock = Clock.systemUTC(),
    /** Told after a join commits, so the joiner's notifications start from the owner's present (N1b baselines). */
    private val notifications: NotificationHooks = NotificationHooks.None,
) {

    suspend fun get(ctx: UserContext): FamilyDto = db.tx { family(ctx.userId, ctx.personId) }

    /** The display name of a member's family owner (name, else email); null for an owner. */
    suspend fun ownerName(ctx: UserContext): String? {
        if (ctx.role != FamilyRole.Member) return null
        return db.tx {
            one("SELECT display_name, email FROM users WHERE id = ?", ctx.userId) {
                it.getString("display_name")?.takeIf(String::isNotBlank) ?: it.getString("email")
            }
        }
    }

    /** Owner only (the route checks). Replaces a pending invite for the same email; the code is shown only now. */
    suspend fun invite(ctx: UserContext, rawEmail: String): CreatedInviteDto {
        val email = rawEmail.trim().lowercase()
        if (email.length !in 3..320 || !EMAIL.matches(email)) throw badRequest("Enter an email address", field = "email")
        val code = newCode()
        val now = clock.instant()
        val expires = now.plus(INVITE_LIFETIME)
        val id = db.tx {
            // Lock the owner (as join does) so two invites for one email can't race on the pending-invite index,
            // and an owner who has just joined someone else's family can't invite.
            val ownEmail = one("SELECT email FROM users WHERE id = ? FOR UPDATE", ctx.userId) { it.getString("email") }
            if (exists("SELECT 1 FROM family_members WHERE member_id = ?", ctx.userId)) {
                throw ApiException(HttpStatusCode.Forbidden, "owner_only", "Only the family's owner can do this")
            }
            if (ownEmail?.trim()?.lowercase() == email) throw badRequest("That's your own email", field = "email")
            val isMember = exists(
                """SELECT 1 FROM family_members m JOIN users u ON u.id = m.member_id
                   WHERE m.owner_id = ? AND lower(trim(u.email)) = ?""",
                ctx.userId, email,
            )
            if (isMember) throw conflict("$email is already in your family", "already_member")
            update("DELETE FROM family_invites WHERE owner_id = ? AND email = ? AND used_at IS NULL", ctx.userId, email)
            one(
                """INSERT INTO family_invites (owner_id, email, code_hash, created_at, expires_at)
                   VALUES (?, ?, ?, ?, ?) RETURNING id""",
                ctx.userId, email, hash(code), now, expires,
            ) { it.uuid("id") }!!
        }
        return CreatedInviteDto(id.toString(), email, display(code), "$JOIN_URL$code", expires.toString())
    }

    /** Owner only. Withdraws a pending invite (404 for a used one or someone else's). */
    suspend fun cancelInvite(ctx: UserContext, inviteId: UUID) = db.tx {
        val n = update("DELETE FROM family_invites WHERE id = ? AND owner_id = ? AND used_at IS NULL", inviteId, ctx.userId)
        if (n == 0) throw notFound("Invite")
    }

    /** Owner only. The removed member gets a fresh, empty account of their own. */
    suspend fun removeMember(ctx: UserContext, memberId: UUID) = db.tx {
        // Locks as join and account deletion do, so a removal can't cross the owner deleting their account
        // (which also gives members a fresh account) or the member leaving.
        lockUsers(ctx.userId, memberId)
        val n = update("DELETE FROM family_members WHERE member_id = ? AND owner_id = ?", memberId, ctx.userId)
        if (n == 0) throw notFound("Member")
        seedStarterCategories(memberId)
        // Their mutes and log were about the owner's data: gone, and settings back to the defaults (events.md §3.4).
        resetNotifications(memberId)
    }

    /** A member leaves: back to a fresh, empty account of their own. */
    suspend fun leave(ctx: UserContext) = db.tx {
        lockUsers(ctx.userId, ctx.personId)
        val n = update("DELETE FROM family_members WHERE member_id = ?", ctx.personId)
        if (n == 0) throw conflict("You aren't in someone else's family", "not_member")
        seedStarterCategories(ctx.personId)
        resetNotifications(ctx.personId)
    }

    /**
     * Joins the family whose invite has this [rawCode] for the caller's verified email. In one transaction: deletes
     * the joiner's own data (they have no bank linked, so it's only starter data), adds the membership and marks the
     * invite used.
     */
    suspend fun join(ctx: UserContext, rawCode: String): FamilyDto {
        val person = ctx.personId
        val code = normalize(rawCode)
        val email = ctx.auth.email?.trim()?.lowercase()?.takeIf { ctx.auth.emailVerified }
        val family = db.tx {
            if (code == null || email == null) throw invalidCode()
            data class Invite(val id: UUID, val ownerId: UUID)
            fun findInvite(lock: String) = one(
                """SELECT id, owner_id FROM family_invites
                   WHERE code_hash = ? AND email = ? AND used_at IS NULL AND expires_at > ? $lock""",
                hash(code), email, clock.instant(),
            ) { Invite(it.uuid("id"), it.uuid("owner_id")) }
            val ownerId = findInvite("")?.ownerId ?: throw invalidCode()
            if (ownerId == person) throw invalidCode()
            // Lock both people first, in the same order as invite, leave and account deletion (users, then the
            // invite), so two joins, or a join and an owner deleting their account, wait rather than deadlock.
            // An owner deleted meanwhile is gone after the wait: their invite is gone too, so the join is a 404.
            if (lockUsers(person, ownerId) < 2) throw invalidCode()
            val invite = findInvite("FOR UPDATE")?.takeIf { it.ownerId == ownerId } ?: throw invalidCode()
            // The inviter may have joined another family since; their invite no longer leads anywhere.
            if (exists("SELECT 1 FROM family_members WHERE member_id = ?", invite.ownerId)) throw invalidCode()
            if (exists("SELECT 1 FROM family_members WHERE member_id = ?", person)) {
                throw conflict("You're already in a family. Leave it first.", "already_member")
            }
            if (exists("SELECT 1 FROM family_members WHERE owner_id = ?", person)) {
                throw conflict("People have joined your family. Remove them first.", "has_members")
            }
            if (exists("SELECT 1 FROM plaid_items WHERE user_id = ?", person)) {
                throw conflict("Remove your linked banks before joining a family.", "has_banks")
            }
            deleteOwnData(person)
            // Notifications are the person's own, but their mutes, log and settings start over with the owner's data.
            resetNotifications(person)
            update("INSERT INTO family_members (member_id, owner_id, joined_at) VALUES (?, ?, ?)", person, invite.ownerId, clock.instant())
            update("UPDATE family_invites SET used_at = ?, used_by = ? WHERE id = ?", clock.instant(), person, invite.id)
            family(invite.ownerId, person)
        }
        runCatching { notifications.joinedFamily(person) }.onFailure {
            org.slf4j.LoggerFactory.getLogger(FamilyService::class.java).error("Family join notification hook failed", it)
        }
        return family
    }

    /** Locks these users rows in id order (the order every family transaction uses); returns how many exist. */
    private fun Tx.lockUsers(vararg ids: UUID): Int =
        query("SELECT id FROM users WHERE id = ANY(?) ORDER BY id FOR UPDATE", uuids(ids.distinct())) { it.uuid("id") }.size

    private fun Tx.deleteOwnData(userId: UUID) {
        for (table in JOINER_TABLES) update("DELETE FROM $table WHERE ${OWNER_KEYED[table] ?: "user_id"} = ?", userId)
    }

    private fun Tx.family(ownerId: UUID, personId: UUID): FamilyDto {
        val owner = one("SELECT id, display_name, email FROM users WHERE id = ?", ownerId) {
            FamilyPersonDto(it.uuid("id").toString(), it.getString("display_name"), it.getString("email"), it.uuid("id") == personId)
        } ?: throw notFound("Family")
        val members = query(
            """SELECT u.id, u.display_name, u.email, m.joined_at FROM family_members m JOIN users u ON u.id = m.member_id
               WHERE m.owner_id = ? ORDER BY m.joined_at, u.id""",
            ownerId,
        ) {
            val id = it.uuid("id")
            FamilyMemberDto(id.toString(), it.getString("display_name"), it.getString("email"), it.instantOrNull("joined_at").toString(), id == personId)
        }
        val isOwner = ownerId == personId
        val invites = if (!isOwner) emptyList() else query(
            """SELECT id, email, expires_at FROM family_invites
               WHERE owner_id = ? AND used_at IS NULL AND expires_at > ? ORDER BY created_at, id""",
            ownerId, clock.instant(),
        ) { FamilyInviteDto(it.uuid("id").toString(), it.getString("email"), it.instantOrNull("expires_at").toString()) }
        return FamilyDto(if (isOwner) FamilyRole.Owner.wire else FamilyRole.Member.wire, owner, members, invites)
    }

    companion object {
        val INVITE_LIFETIME: Duration = Duration.ofDays(7)
        const val JOIN_URL = "https://qualityspend.web.app/join?code="

        /** No 0/O, 1/I/L: easy to read aloud and type. */
        const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        const val CODE_LENGTH = 8

        /**
         * Every table holding a user's own data, deleted when they join a family (devices stay: they're the person's).
         * A test checks this against the schema, so a new user-owned table can't be forgotten.
         */
        val JOINER_TABLES = listOf(
            "transactions", "rules", "savings_goals", "bill_types", "bill_months", "labels", "categories",
            "accounts", "plaid_items", "retirement_people", "retirement_settings", "family_invites", "recurring_dismissals",
            "bill_suggestion_dismissals",
        )

        /** [JOINER_TABLES] keyed by a column other than `user_id`. */
        val OWNER_KEYED = mapOf("family_invites" to "owner_id", "recurring_dismissals" to "owner_id", "bill_suggestion_dismissals" to "owner_id")

        private val EMAIL = Regex("""[^\s@]+@[^\s@]+\.[^\s@]+""")
        private val random = SecureRandom()

        fun newCode(): String = buildString { repeat(CODE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

        fun display(code: String) = code.take(4) + "-" + code.drop(4)

        /** Upper-cases and drops dashes and spaces; null unless the result could be a code. */
        fun normalize(raw: String): String? =
            raw.uppercase().filterNot { it == '-' || it.isWhitespace() }
                .takeIf { it.length == CODE_LENGTH && it.all { c -> c in ALPHABET } }

        fun hash(code: String): String =
            MessageDigest.getInstance("SHA-256").digest(code.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun invalidCode() =
            ApiException(HttpStatusCode.NotFound, "invalid_code", "This code isn't valid for your email, or it has expired")
    }
}
