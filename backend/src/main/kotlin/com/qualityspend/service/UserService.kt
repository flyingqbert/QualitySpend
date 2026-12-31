package com.qualityspend.service

import com.qualityspend.ApiException
import com.qualityspend.ClientPlatform
import com.qualityspend.auth.AuthUser
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.uuid
import com.qualityspend.badRequest
import com.qualityspend.notFound
import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.core.DevicePolicy
import io.ktor.http.HttpStatusCode
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * [allowedEmails]: ALLOWED_EMAILS, lower-case. When not empty, only those (verified) emails, and verified emails with
 * a pending family invite, may create an account; people who already have one are never turned away. Empty: anyone
 * may sign up (local development).
 */
class UserService(
    private val db: Db,
    private val allowedEmails: Set<String> = emptySet(),
    private val clock: java.time.Clock = java.time.Clock.systemUTC(),
) {

    /** Who signed in: [personId]; [familyOwnerId] when they're a family member; their stored time zone. */
    data class Person(val personId: UUID, val familyOwnerId: UUID?, val zone: String?)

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

    /**
     * [upsertWithZone], plus the person's family: one transaction per request. The time zone is the person's own,
     * even in a family.
     */
    suspend fun resolve(auth: AuthUser, zone: String?): Person = db.tx {
        val (id, stored) = findOrCreate(auth)
        if (zone != null && zone != stored) update("UPDATE users SET time_zone = ? WHERE id = ?", zone, id)
        val owner = one("SELECT owner_id FROM family_members WHERE member_id = ?", id) { it.uuid("owner_id") }
        Person(id, owner, zone ?: stored)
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

    /**
     * Anyone (no list), a listed verified email, or a verified email with an unused, unexpired family invite from an
     * owner whose own email is listed (so someone who got in by invite can't leave, own a family and invite anyone).
     */
    private fun Tx.mayCreate(auth: AuthUser): Boolean {
        if (allowedEmails.isEmpty()) return true
        val email = auth.email?.trim()?.lowercase()?.takeIf { auth.emailVerified } ?: return false
        return email in allowedEmails ||
            exists(
                """SELECT 1 FROM family_invites i JOIN users u ON u.id = i.owner_id
                   WHERE i.email = ? AND i.used_at IS NULL AND i.expires_at > ? AND lower(trim(u.email)) = ANY(?)""",
                email, clock.instant(), texts(allowedEmails),
            )
    }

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

    /** The guides this person has seen (theirs, not the family's). */
    suspend fun seenGuides(personId: UUID): List<String> = db.tx {
        query("SELECT guide FROM person_guides WHERE person_id = ? ORDER BY guide", personId) { it.getString("guide") }
    }

    /** Marks a guide ([GUIDES]) seen; idempotent. */
    suspend fun markGuideSeen(personId: UUID, guide: String) = db.tx {
        if (guide !in GUIDES) throw badRequest("Unknown guide", field = "guide")
        update("INSERT INTO person_guides (person_id, guide) VALUES (?, ?) ON CONFLICT DO NOTHING", personId, guide)
    }

    /**
     * Records that this device is active and returns its id, or null if it has been signed out (by hand, or by
     * being idle [DevicePolicy.IDLE_DAYS]+ days) and the person hasn't signed in again on it since.
     *
     * An idle row counts as signed out at `last_active_at + IDLE_DAYS` (the same instant [listDevices] writes), so
     * the order of a list and a fresh sign-in doesn't matter: a sign-in after that instant re-admits the device.
     *
     * A device id we've never seen is chosen by the caller, so it proves nothing: it's admitted only right after a
     * real sign-in ([mayAddDevice]), else null too. Otherwise a copied session that was signed out could come back
     * under a new id. Under its old id it stays out as well, even once the person signs in there again: the last
     * sign-out is remembered, and every request's sign-in must be newer.
     */
    suspend fun touchDevice(
        userId: UUID,
        clientDeviceId: String,
        name: String,
        platform: String,
        authTime: Instant?,
        isDevUser: Boolean = false,
    ): UUID? = db.tx {
        data class Row(val id: UUID, val revokedAt: Instant?, val lastSignedOutAt: Instant?, val idleSince: Instant?)
        val existing = one(
            """SELECT id, revoked_at, last_signed_out_at,
                      CASE WHEN last_active_at <= now() - make_interval(hours => ?)
                           THEN last_active_at + make_interval(hours => ?) END AS idle_since
               FROM devices WHERE user_id = ? AND client_device_id = ?""",
            idleHours, idleHours, userId, clientDeviceId,
        ) { Row(it.uuid("id"), it.instantOrNull("revoked_at"), it.instantOrNull("last_signed_out_at"), it.instantOrNull("idle_since")) }
        val signedOutAt = existing?.let { it.revokedAt ?: it.idleSince }

        when {
            existing == null && !isDevUser && !mayAddDevice(userId, authTime) -> {
                log.info("Refused a new {} device: its sign-in is too old", platform)
                null
            }

            existing == null -> one(
                """INSERT INTO devices (user_id, client_device_id, display_name, platform) VALUES (?, ?, ?, ?)
                   ON CONFLICT (user_id, client_device_id) DO UPDATE SET last_active_at = now()
                   RETURNING id""",
                userId, clientDeviceId, name, platform,
            ) { it.uuid("id") }

            signedOutAt != null && (authTime == null || !authTime.isAfter(signedOutAt)) -> {
                // Idle and not yet marked: record it, at the moment it became idle (signed out: no push token).
                if (existing.revokedAt == null) {
                    update(
                        """UPDATE devices SET revoked_at = last_active_at + make_interval(hours => ?), push_token = NULL
                           WHERE id = ? AND revoked_at IS NULL""",
                        idleHours, existing.id,
                    )
                }
                null
            }

            // Signed in here now, but with a session from before the last sign-out: a copy of the old one.
            existing.lastSignedOutAt != null && !isDevUser &&
                (authTime == null || !authTime.isAfter(existing.lastSignedOutAt)) -> null

            // A fresh sign-in after a sign-out re-admits the device and remembers that sign-out. It has no push token
            // (an idle row may still hold one): the app registers again.
            signedOutAt != null -> {
                update(
                    """UPDATE devices SET revoked_at = NULL, last_signed_out_at = GREATEST(last_signed_out_at, revoked_at, ?),
                           display_name = ?, platform = ?, last_active_at = now(), push_token = NULL
                       WHERE id = ?""",
                    signedOutAt, name, platform, existing.id,
                )
                existing.id
            }

            else -> {
                // Activity is written at most every ACTIVE_NOW, and never on a device signed out since it was read above.
                update(
                    """UPDATE devices SET display_name = ?, platform = ?, last_active_at = now()
                       WHERE id = ? AND revoked_at IS NULL
                         AND (last_active_at < now() - make_interval(secs => ?) OR display_name <> ?)""",
                    name, platform, existing.id, DevicePolicy.ACTIVE_NOW.inWholeSeconds.toDouble(), name,
                )
                existing.id
            }
        }
    }

    /**
     * A new device needs a sign-in from the last [NEW_DEVICE_SIGN_IN], and one newer than the person's latest device
     * sign-out: a session signed out minutes after it began stays out too. (Dev users have no sign-in time; exempt.)
     */
    private fun Tx.mayAddDevice(userId: UUID, authTime: Instant?): Boolean {
        if (authTime == null || authTime.isBefore(clock.instant().minus(NEW_DEVICE_SIGN_IN))) return false
        val lastSignOut = one("SELECT max(GREATEST(revoked_at, last_signed_out_at)) AS at FROM devices WHERE user_id = ?", userId) { it.instantOrNull("at") }
        return lastSignOut == null || authTime.isAfter(lastSignOut)
    }

    /**
     * The person's signed-in devices, newest first. First signs out every other device idle [DevicePolicy.IDLE_DAYS]+
     * days (in the same transaction; `revoked_at` = the moment it became idle; a second call changes nothing).
     */
    suspend fun listDevices(userId: UUID, currentDeviceId: UUID): List<DeviceDto> = db.tx {
        update(
            """UPDATE devices SET revoked_at = last_active_at + make_interval(hours => ?), push_token = NULL
               WHERE user_id = ? AND id <> ? AND revoked_at IS NULL
                 AND last_active_at <= now() - make_interval(hours => ?)""",
            idleHours, userId, currentDeviceId, idleHours,
        )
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
    /**
     * [DevicePolicy.IDLE_DAYS] in hours: a fixed length like the clients' `isIdle`, so the boundary can't move by an
     * hour when the window crosses a daylight-saving change in the database's time zone.
     */
    private val idleHours = DevicePolicy.IDLE_DAYS * 24

    suspend fun revokeDevice(userId: UUID, deviceId: UUID) = db.tx {
        val n = update(
            "UPDATE devices SET revoked_at = now(), push_token = NULL WHERE id = ? AND user_id = ? AND revoked_at IS NULL",
            deviceId, userId,
        )
        if (n == 0) throw notFound("Device")
    }

    /**
     * Signs out every other device of the person's, or only [platform]'s (one statement: atomic, never the current
     * device, never anyone else's). Returns how many were signed out.
     */
    suspend fun revokeOtherDevices(userId: UUID, currentDeviceId: UUID, platform: ClientPlatform? = null): Int = db.tx {
        if (platform == null) {
            update(
                "UPDATE devices SET revoked_at = now(), push_token = NULL WHERE user_id = ? AND id <> ? AND revoked_at IS NULL",
                userId, currentDeviceId,
            )
        } else {
            update(
                "UPDATE devices SET revoked_at = now(), push_token = NULL WHERE user_id = ? AND id <> ? AND revoked_at IS NULL AND platform = ?",
                userId, currentDeviceId, platform.wire,
            )
        }
    }

    /**
     * Sets [deviceId]'s push token (delivery.md §4.2), in one transaction:
     *  1. any other row holding [token] loses it, and if that row is someone else's it's signed out too (the install
     *     now belongs to the caller, so the old person's alerts can never reach it);
     *  2. the caller's device gets it.
     * Two registrations moving one token at once can collide on `devices_push_token`: the loser is retried once (it
     * then clears the winner's row, so the latest caller wins); a second collision is 409 `push_token_conflict`.
     * Returns true when no device of the person's had a token before (N1b runs the "first device" baselines).
     */
    suspend fun registerPushToken(personId: UUID, deviceId: UUID, token: String): Boolean {
        repeat(PUSH_TOKEN_ATTEMPTS) {
            try {
                return db.tx {
                    requirePushPlatform(deviceId)
                    val hadToken = exists("SELECT 1 FROM devices WHERE user_id = ? AND push_token IS NOT NULL", personId)
                    update(
                        """UPDATE devices SET push_token = NULL, push_token_updated_at = now(),
                               revoked_at = CASE WHEN user_id <> ? THEN COALESCE(revoked_at, now()) ELSE revoked_at END
                           WHERE push_token = ? AND id <> ?""",
                        personId, token, deviceId,
                    )
                    update("UPDATE devices SET push_token = ?, push_token_updated_at = now() WHERE id = ?", token, deviceId)
                    !hadToken
                }.also { log.info("Push token {} registered on device {}", tokenTag(token), deviceId) }
            } catch (e: java.sql.SQLException) {
                if (e.sqlState != UNIQUE_VIOLATION) throw e
                log.info("Push token {} collided on device {}; retrying", tokenTag(token), deviceId)
            }
        }
        throw ApiException(HttpStatusCode.Conflict, "push_token_conflict", "This device's notifications are being set up elsewhere. Try again.")
    }

    /** Clears [deviceId]'s push token; idempotent. */
    suspend fun clearPushToken(deviceId: UUID) = db.tx {
        requirePushPlatform(deviceId)
        update("UPDATE devices SET push_token = NULL, push_token_updated_at = now() WHERE id = ? AND push_token IS NOT NULL", deviceId)
    }

    /** Browsers get no push (web is out of scope): 400 `push_unsupported`. */
    private fun Tx.requirePushPlatform(deviceId: UUID) {
        val platform = one("SELECT platform FROM devices WHERE id = ?", deviceId) { it.getString("platform") }
        if (platform == com.qualityspend.ClientPlatform.Web.wire) {
            throw ApiException(HttpStatusCode.BadRequest, "push_unsupported", "Notifications aren't available on the web")
        }
    }

    private val log = org.slf4j.LoggerFactory.getLogger(UserService::class.java)

    companion object {
        /**
         * The walkthroughs a person can have seen (the column is text, so adding one needs no migration): Bills' "How to
         * use Bills", and "Getting started" on the phones (`welcome`) and the web (`welcome_web`; design/onboarding/plan.md).
         */
        val GUIDES = listOf("bills", "welcome", "welcome_web")

        /** How recent a sign-in must be to add a device. Apps call the API within seconds of signing in. */
        val NEW_DEVICE_SIGN_IN: Duration = Duration.ofMinutes(10)

        private const val PUSH_TOKEN_ATTEMPTS = 2
        private const val UNIQUE_VIOLATION = "23505"

        /** What logs carry instead of a token: the first 8 hex characters of its SHA-256. */
        fun tokenTag(token: String): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
    }
}

/** A new (or freshly emptied) account's starting categories. */
internal fun Tx.seedStarterCategories(userId: UUID) {
    StarterCategories.all.forEachIndexed { i, c ->
        update(
            "INSERT INTO categories (user_id, name, position, default_key) VALUES (?, ?, ?, ?)",
            userId, c.name, i, c.key,
        )
    }
}
