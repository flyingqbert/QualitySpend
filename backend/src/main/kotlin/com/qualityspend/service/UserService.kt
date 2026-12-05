package com.qualityspend.service

import com.qualityspend.ApiException
import com.qualityspend.auth.AuthUser
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.shared.api.DeviceDto
import io.ktor.http.HttpStatusCode
import java.time.Instant
import java.util.UUID

/**
 * [allowedEmails]: ALLOWED_EMAILS, lower-case. When not empty, only those (verified) emails may create an account;
 * people who already have one are never turned away. Empty: anyone may sign up (local development).
 */
class UserService(private val db: Db, private val allowedEmails: Set<String> = emptySet()) {

    /**
     * True when this account was deleted after the token's sign-in (another device, or this one, still
     * holding an old token). A fresh sign-in has a later auth_time and gets through to a new account.
     */
    suspend fun deletedSinceSignIn(auth: AuthUser): Boolean = db.tx {
        val deletedAt = one("SELECT deleted_at FROM deleted_accounts WHERE firebase_uid = ?", auth.firebaseUid) {
            it.instantOrNull("deleted_at")
        } ?: return@tx false
        auth.authTime == null || !auth.authTime.isAfter(deletedAt)
    }

    /** Returns our user id for this Firebase account, creating the user (and starter categories) the first time. */
    suspend fun upsert(auth: AuthUser): UUID = upsertWithZone(auth, null).first

    /**
     * [upsert], also remembering [zone] (the X-Time-Zone the client sent) as the person's time zone.
     * Returns the user id and their time zone: [zone], else the one stored earlier (null if none yet).
     */
    suspend fun upsertWithZone(auth: AuthUser, zone: String?): Pair<UUID, String?> = db.tx {
        val (id, stored) = findOrCreate(auth)
        if (zone != null && zone != stored) update("UPDATE users SET time_zone = ? WHERE id = ?", zone, id)
        id to (zone ?: stored)
    }

    private fun mayCreate(auth: AuthUser): Boolean =
        allowedEmails.isEmpty() || (auth.emailVerified && auth.email?.trim()?.lowercase() in allowedEmails)

    /** The user's id and stored time zone, creating the user (no zone yet) the first time. */
    private fun com.qualityspend.db.Tx.findOrCreate(auth: AuthUser): Pair<UUID, String?> =
        one("SELECT id, time_zone FROM users WHERE firebase_uid = ?", auth.firebaseUid) { it.uuid("id") to it.getString("time_zone") }
            ?: run {
                if (!mayCreate(auth)) {
                    throw ApiException(HttpStatusCode.Forbidden, "not_invited", "This account isn't invited yet")
                }
                val id = one(
                    """INSERT INTO users (firebase_uid, email, display_name) VALUES (?, ?, ?)
                       ON CONFLICT (firebase_uid) DO NOTHING RETURNING id""",
                    auth.firebaseUid, auth.email, auth.name,
                ) { it.uuid("id") }
                if (id != null) {
                    seedStarterCategories(id)
                    id to null
                } else {
                    // Another request created the user at the same moment.
                    one("SELECT id, time_zone FROM users WHERE firebase_uid = ?", auth.firebaseUid) { it.uuid("id") to it.getString("time_zone") }!!
                }
            }

    /**
     * Records that this device is active and returns its id, or null if it has been signed out
     * and the person hasn't signed in again on it since.
     */
    suspend fun touchDevice(
        userId: UUID,
        clientDeviceId: String,
        name: String,
        platform: String,
        authTime: Instant?,
    ): UUID? = db.tx {
        data class Row(val id: UUID, val revokedAt: Instant?)
        val existing = one(
            "SELECT id, revoked_at FROM devices WHERE user_id = ? AND client_device_id = ?",
            userId, clientDeviceId,
        ) { Row(it.uuid("id"), it.instantOrNull("revoked_at")) }

        when {
            existing == null -> one(
                """INSERT INTO devices (user_id, client_device_id, display_name, platform) VALUES (?, ?, ?, ?)
                   ON CONFLICT (user_id, client_device_id) DO UPDATE SET last_active_at = now()
                   RETURNING id""",
                userId, clientDeviceId, name, platform,
            ) { it.uuid("id") }

            existing.revokedAt != null && (authTime == null || !authTime.isAfter(existing.revokedAt)) -> null

            else -> {
                // A fresh sign-in after a sign-out re-admits the device. Activity is written at most every 5 minutes.
                update(
                    """UPDATE devices SET revoked_at = NULL, display_name = ?, platform = ?, last_active_at = now()
                       WHERE id = ? AND (revoked_at IS NOT NULL OR last_active_at < now() - interval '5 minutes'
                                         OR display_name <> ?)""",
                    name, platform, existing.id, name,
                )
                existing.id
            }
        }
    }

    suspend fun listDevices(userId: UUID, currentDeviceId: UUID): List<DeviceDto> = db.tx {
        query(
            """SELECT id, display_name, platform, last_active_at FROM devices
               WHERE user_id = ? AND revoked_at IS NULL ORDER BY last_active_at DESC""",
            userId,
        ) {
            val id = it.uuid("id")
            DeviceDto(
                id = id.toString(),
                displayName = it.getString("display_name"),
                platform = it.getString("platform"),
                lastActiveAt = it.instantOrNull("last_active_at").toString(),
                current = id == currentDeviceId,
            )
        }
    }

    /** Signs one device out. Its next request is refused until someone signs in on it again. */
    suspend fun revokeDevice(userId: UUID, deviceId: UUID) = db.tx {
        val n = update(
            "UPDATE devices SET revoked_at = now() WHERE id = ? AND user_id = ? AND revoked_at IS NULL",
            deviceId, userId,
        )
        if (n == 0) throw notFound("Device")
    }

    suspend fun revokeOtherDevices(userId: UUID, currentDeviceId: UUID): Int = db.tx {
        update(
            "UPDATE devices SET revoked_at = now() WHERE user_id = ? AND id <> ? AND revoked_at IS NULL",
            userId, currentDeviceId,
        )
    }

    private fun Tx.seedStarterCategories(userId: UUID) {
        StarterCategories.all.forEachIndexed { i, c ->
            update(
                "INSERT INTO categories (user_id, name, position, default_key) VALUES (?, ?, ?, ?)",
                userId, c.name, i, c.key,
            )
        }
    }
}
