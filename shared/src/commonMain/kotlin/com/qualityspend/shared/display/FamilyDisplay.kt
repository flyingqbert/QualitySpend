package com.qualityspend.shared.display

import kotlin.time.Instant

/**
 * Family invite codes: 8 characters from an alphabet without 0/O and 1/I/L, shown "ABCD-EFGH", typed in any case
 * with or without the dash. The server's `FamilyService` uses the same alphabet and rules.
 */
object InviteCodes {
    const val LENGTH = 8
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    /** The QR payload's prefix; the code follows without the dash. */
    const val JOIN_URL = "https://qualityspend.web.app/join?code="

    /** Upper-cases and drops dashes and spaces; null unless the result is a whole, valid code. */
    fun normalize(raw: String): String? =
        raw.uppercase().filterNot { it == '-' || it.isWhitespace() }
            .takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }

    /** "ABCD-EFGH" for a code in any case, with or without the dash; null if it isn't a valid code. */
    fun format(code: String): String? = normalize(code)?.let { it.take(4) + "-" + it.drop(4) }

    /**
     * The code field as the person types or pastes: upper-cased, other characters dropped (spaces, dashes, 0/O/1/I/L),
     * at most 8, with the dash after the 4th once there's a 5th ("abcde" → "ABCD-E"). [normalize] the result to send.
     */
    fun typed(raw: String): String {
        val chars = raw.uppercase().filter { it in ALPHABET }.take(LENGTH)
        return if (chars.length > 4) chars.take(4) + "-" + chars.drop(4) else chars
    }

    /**
     * The code in a scanned QR or a pasted link (`https://qualityspend.web.app/join?code=ABCDEFGH`; any host, path
     * `/join`) or a bare code ("abcd-efgh"); null when it holds no valid code.
     */
    fun fromPayload(payload: String): String? {
        val text = payload.trim()
        normalize(text)?.let { return it }
        val q = text.indexOf('?').takeIf { it >= 0 } ?: return null
        val path = text.substring(0, q).let { if ("://" in it) it.substringAfter("://") else it }.substringAfter('/', "").trimEnd('/')
        if (path != "join") return null
        val value = text.substring(q + 1).substringBefore('#').split('&')
            .firstOrNull { it.substringBefore('=') == "code" }?.substringAfter('=', "") ?: return null
        return normalize(value.replace("%2D", "-", ignoreCase = true).replace("+", " ").replace("%20", " "))
    }

    /** The QR payload for [code] (any case, dash optional); null if it isn't a valid code. */
    fun joinUrl(code: String): String? = normalize(code)?.let { JOIN_URL + it }
}

object FamilyDisplay {
    /**
     * A pending invite's expiry, rounded down so it never promises more time: "Expires in 6 days", "Expires in 1 day",
     * "Expires in 5 hours", "Expires in 1 hour", "Expires in 12 min", "Expired".
     */
    fun expiryText(expiresAt: Instant, now: Instant): String {
        val left = expiresAt - now
        return when {
            !left.isPositive() -> "Expired"
            left.inWholeHours < 1 -> "Expires in ${left.inWholeMinutes.coerceAtLeast(1)} min"
            left.inWholeDays < 1 -> "Expires in ${Formatters.count(left.inWholeHours.toInt(), "hour")}"
            else -> "Expires in ${Formatters.count(left.inWholeDays.toInt(), "day")}"
        }
    }
}
