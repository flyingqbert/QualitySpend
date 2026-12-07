package com.qualityspend.service

import com.qualityspend.db.Db
import com.qualityspend.db.instantOrNull
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidInstitution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

/**
 * Bank logos (design/bank-logos/plan.md §6): Plaid's public institution logo and brand color, fetched once per
 * institution and cached in `institutions`. Not user data: shared across users, no link to who banks there.
 *
 * [ensure] runs inline after a link or sync commits (never under the item's sync lock or in its transaction) and
 * never throws. Several instances may fetch the same institution at once; every write is one idempotent upsert,
 * and a failed fetch never touches a stored logo.
 */
class InstitutionService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val clock: Clock = Clock.systemUTC(),
    /** The whole Plaid call's budget; a slow Plaid counts as a failed fetch, never delays a link or sync longer. */
    private val timeout: kotlin.time.Duration = 3.seconds,
) {
    private val log = LoggerFactory.getLogger(InstitutionService::class.java)

    /** A cached logo: PNG bytes and their version (also the ETag). */
    class Logo(val png: ByteArray, val version: String)

    /**
     * Fetches the institution's logo when it's missing or due (one PK read otherwise). Never throws (except when the
     * caller is cancelled): a logo is decoration and can't change a link answer, a sync result or a cursor.
     */
    suspend fun ensure(institutionId: String?) {
        if (institutionId == null || !isInstitutionId(institutionId)) return
        try {
            val due = db.tx {
                val next = one("SELECT next_fetch_at FROM institutions WHERE institution_id = ?", institutionId) { it.instantOrNull("next_fetch_at") }
                next == null || !next.isAfter(clock.instant())
            }
            if (!due) return
            val fetched = fetch(institutionId)
            db.tx { write(institutionId, fetched) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Couldn't refresh institution {}: {}", institutionId, e.javaClass.simpleName)
        }
    }

    /** The cached logo, or null when there's none (unknown institution, Plaid has none, or never fetched). */
    suspend fun logo(institutionId: String): Logo? = db.tx {
        one("SELECT logo_png, logo_version FROM institutions WHERE institution_id = ? AND logo_png IS NOT NULL", institutionId) {
            Logo(it.getBytes("logo_png"), it.getString("logo_version"))
        }
    }

    private sealed interface Fetched {
        /** [png] null: Plaid has no (usable) logo for it. */
        class Got(val png: ByteArray?, val color: String?) : Fetched
        class Failed(val reason: String) : Fetched
    }

    private suspend fun fetch(id: String): Fetched = try {
        val inst = withTimeout(timeout) { plaid.getInstitution(id).institution }
        Fetched.Got(validLogo(id, inst), sanitizeColor(inst.primaryColor))
    } catch (e: TimeoutCancellationException) {
        log.warn("Institution {}: Plaid timed out", id)
        Fetched.Failed("timeout")
    } catch (e: CancellationException) {
        throw e
    } catch (e: PlaidException) {
        if (e.errorCode in NOT_FOUND_CODES) {
            log.warn("Institution {}: {}", id, e.errorCode)
            Fetched.Got(null, null)
        } else {
            log.warn("Institution {}: Plaid error {}", id, e.errorCode ?: e.httpStatus.toString())
            Fetched.Failed(e.errorCode ?: e.httpStatus.toString())
        }
    } catch (e: Exception) {
        log.warn("Institution {}: fetch failed ({})", id, e.javaClass.simpleName)
        Fetched.Failed(e.javaClass.simpleName)
    }

    private fun validLogo(id: String, inst: PlaidInstitution): ByteArray? {
        val raw = inst.logo ?: return null
        val bytes = runCatching { Base64.getMimeDecoder().decode(raw) }.getOrNull()
        val problem = when {
            bytes == null -> "not base64"
            else -> pngProblem(bytes)
        }
        if (problem != null) {
            log.warn("Institution {}: logo rejected ({})", id, problem)
            return null
        }
        return bytes
    }

    private fun com.qualityspend.db.Tx.write(id: String, f: Fetched) {
        val now = clock.instant()
        when (f) {
            is Fetched.Got -> {
                val png = f.png
                update(
                    """INSERT INTO institutions (institution_id, logo_png, logo_version, primary_color, fetch_status, fetched_at, attempts, next_fetch_at)
                       VALUES (?, ?, ?, ?, ?, ?, 0, ?)
                       ON CONFLICT (institution_id) DO UPDATE SET
                           logo_png = EXCLUDED.logo_png, logo_version = EXCLUDED.logo_version,
                           primary_color = EXCLUDED.primary_color, fetch_status = EXCLUDED.fetch_status,
                           fetched_at = EXCLUDED.fetched_at, attempts = 0, next_fetch_at = EXCLUDED.next_fetch_at""",
                    id, png, png?.let(::logoVersion), f.color, if (png != null) "ok" else "none", now, now.plus(RECHECK),
                )
            }
            is Fetched.Failed -> {
                // Only the status, attempts and next try: a failure never wipes a logo another fetch stored.
                val attempts = (one("SELECT attempts FROM institutions WHERE institution_id = ?", id) { it.getInt("attempts") } ?: 0) + 1
                update(
                    """INSERT INTO institutions (institution_id, fetch_status, fetched_at, attempts, next_fetch_at)
                       VALUES (?, 'failed', ?, 1, ?)
                       ON CONFLICT (institution_id) DO UPDATE SET
                           fetch_status = 'failed', attempts = institutions.attempts + 1, next_fetch_at = EXCLUDED.next_fetch_at""",
                    id, now, now.plus(backoff(attempts)),
                )
            }
        }
    }

    companion object {
        private val NOT_FOUND_CODES = setOf("INSTITUTION_NOT_FOUND", "INVALID_INSTITUTION")
        /** Logos rarely change; new bytes make a new version, so a new URL. */
        val RECHECK: Duration = Duration.ofDays(30)
        private const val MAX_LOGO_BYTES = 64 * 1024
        private const val MAX_LOGO_SIDE = 512
        private val INSTITUTION_ID = Regex("^ins_[0-9]{1,12}$")
        private val COLOR = Regex("^#[0-9A-Fa-f]{6}$")
        private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        /** Plaid's institution ids (`ins_` + digits); anything else is never fetched or served. */
        fun isInstitutionId(id: String): Boolean = INSTITUTION_ID.matches(id)

        fun sanitizeColor(c: String?): String? = c?.takeIf { COLOR.matches(it) }

        /** After the nth consecutive failure: 1h, 6h, 24h, then daily. */
        fun backoff(attempts: Int): Duration = when (attempts) {
            1 -> Duration.ofHours(1)
            2 -> Duration.ofHours(6)
            else -> Duration.ofHours(24)
        }

        /** First 16 hex of SHA-256: a pure function of the bytes, so concurrent writers agree. */
        fun logoVersion(png: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }.take(16)

        /** Why [bytes] isn't an acceptable logo, or null: PNG magic, ≤ 64 KB, a readable IHDR, ≤ 512 px a side. */
        fun pngProblem(bytes: ByteArray): String? {
            if (bytes.size > MAX_LOGO_BYTES) return "over ${MAX_LOGO_BYTES / 1024} KB"
            if (bytes.size < 24 || !bytes.copyOfRange(0, 8).contentEquals(PNG_MAGIC)) return "not a PNG"
            if (String(bytes, 12, 4, Charsets.US_ASCII) != "IHDR") return "no IHDR"
            fun int(at: Int) = ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
            val w = int(16)
            val h = int(20)
            if (w <= 0 || h <= 0) return "bad size"
            if (w > MAX_LOGO_SIDE || h > MAX_LOGO_SIDE) return "${w}x$h over $MAX_LOGO_SIDE px"
            return null
        }

        /** The DTO's `logoUrl`: relative to the API base, with the version as a cache key. */
        fun logoUrl(institutionId: String, version: String) = "/v1/institutions/$institutionId/logo?v=$version"
    }
}
