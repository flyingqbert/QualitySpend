package com.qualityspend.service

import com.qualityspend.auth.AuthUser
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.db.uuid
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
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
 */
class AccountDeletionService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val cipher: TokenCipher,
) {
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
        db.tx {
            // Lock the person first (FamilyService.join locks users rows the same way), so nobody joins between
            // reading the members below and the delete.
            query("SELECT id FROM users WHERE id = ? FOR UPDATE", userId) { it.uuid("id") }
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
            query("SELECT member_id FROM family_members WHERE owner_id = ?", userId) { it.uuid("member_id") }
                .forEach { seedStarterCategories(it) }
            update("DELETE FROM users WHERE id = ?", userId)
        }
    }
}
