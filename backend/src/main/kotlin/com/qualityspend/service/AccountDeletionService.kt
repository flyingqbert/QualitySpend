package com.qualityspend.service

import com.qualityspend.auth.AuthUser
import com.qualityspend.cloud.AuthUsers
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.db.uuid
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * "Delete account": ends every bank connection at Plaid, then deletes the user. Every user-owned
 * table cascades from `users`, so one DELETE removes connections, accounts, transactions, categories,
 * budgets, rules, labels and devices.
 *
 * Per person: a family member deletes only themselves (the family's data isn't theirs). An owner with members
 * deletes the family's data; each member is left with a fresh, empty account of their own (starter categories).
 *
 * A Plaid failure other than "already gone" stops the delete (nothing of ours is removed), so the
 * person can retry rather than leave a live, billable connection behind.
 *
 * Last, the person's Firebase sign-in record goes too ([authUsers]; null locally, where there's no Firebase admin
 * access). Our data is already gone by then, so a failure there is logged ("Couldn't delete the Firebase user"), not
 * returned: the `deleted_accounts` marker still refuses their old tokens. Members keep theirs: they keep an account.
 * Dev users have no Firebase record.
 */
class AccountDeletionService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val cipher: TokenCipher,
    private val authUsers: AuthUsers? = null,
) {
    private val log = LoggerFactory.getLogger(AccountDeletionService::class.java)

    /** [userId]: the signed-in person (UserContext.personId), not the family's data owner. */
    suspend fun delete(userId: UUID, auth: AuthUser) {
        val tokens = db.tx {
            query("SELECT access_token_enc FROM plaid_items WHERE user_id = ?", userId) { cipher.decrypt(it.getBytes(1)) }
        }
        for (token in tokens) {
            try {
                plaid.removeItem(token)
            } catch (e: PlaidException) {
                if (e.errorCode != "ITEM_NOT_FOUND") throw e
            }
        }
        // A member joining or leaving between reading the members and locking them changes the set: start over.
        val deleted = (1..LOCK_ATTEMPTS).any { deleteRows(userId, auth) }
        check(deleted) { "Family changed during account deletion $LOCK_ATTEMPTS times" }
        val firebase = authUsers
        if (firebase != null && !auth.isDevUser) {
            runCatching { firebase.delete(auth.firebaseUid) }
                .onFailure { log.error("Couldn't delete the Firebase user for deleted account {}: {}", userId, it.message) }
        }
    }

    /** False when the family's members changed before they were locked (the transaction is rolled back). */
    private suspend fun deleteRows(userId: UUID, auth: AuthUser): Boolean = try {
        db.tx {
            // Lock the person and their members in id order, the order every family transaction uses
            // (FamilyService.lockUsers): seeding a member's starter categories below takes a key lock on their users
            // row, so locking only the owner here deadlocked against a member leaving (who locks both in id order).
            val members = query("SELECT member_id FROM family_members WHERE owner_id = ?", userId) { it.uuid("member_id") }.toSet()
            query("SELECT id FROM users WHERE id = ANY(?) ORDER BY id FOR UPDATE", uuids((members + userId).toList())) { it.uuid("id") }
            val locked = query("SELECT member_id FROM family_members WHERE owner_id = ?", userId) { it.uuid("member_id") }.toSet()
            if (locked != members) throw MembersChanged()
            update("DELETE FROM deleted_accounts WHERE deleted_at < now() - interval '30 days'")
            // Dev users (local only) have no auth_time to compare, so they get no marker and can sign in again at once.
            if (!auth.isDevUser) {
                update(
                    """INSERT INTO deleted_accounts (firebase_uid) VALUES (?)
                       ON CONFLICT (firebase_uid) DO UPDATE SET deleted_at = now()""",
                    auth.firebaseUid,
                )
            }
            // Members' family_members rows cascade with the owner; give each a fresh account of their own first.
            // Like a removal: their notification rows were about this family's data (events.md §3.4).
            locked.forEach {
                seedStarterCategories(it)
                resetNotifications(it)
            }
            update("DELETE FROM users WHERE id = ?", userId)
        }
        true
    } catch (_: MembersChanged) {
        false
    }

    private class MembersChanged : RuntimeException()

    private companion object {
        const val LOCK_ATTEMPTS = 3
    }
}
