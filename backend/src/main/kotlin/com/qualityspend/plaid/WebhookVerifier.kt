package com.qualityspend.plaid

import java.time.Instant
import java.time.Duration
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.time.Clock
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Checks that a webhook really came from Plaid, following Plaid's "webhook verification" guide:
 * the Plaid-Verification header is an ES256 JWT whose key comes from /webhook_verification_key/get,
 * issued within the last 5 minutes, carrying the SHA-256 of the exact request body.
 */
class WebhookVerifier(
    private val plaid: PlaidApi,
    private val clock: Clock = Clock.systemUTC(),
) {
    /** Verified keys by kid, re-fetched after [KEY_TTL] so a key Plaid has expired stops working. */
    private val keys = ConcurrentHashMap<String, Pair<ECPublicKey, Instant>>()
    /** Kids Plaid didn't know (or had expired), so random kids can't make us call Plaid on every request. */
    private val unknownKids = ConcurrentHashMap<String, Instant>()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun verify(jwt: String?, rawBody: ByteArray): Boolean {
        if (jwt.isNullOrBlank()) return false
        val parts = jwt.split('.')
        if (parts.size != 3) return false

        val header = runCatching { json.decodeFromString<JwtHeader>(b64(parts[0]).decodeToString()) }.getOrNull() ?: return false
        if (header.alg != "ES256") return false

        val key = keyFor(header.kid) ?: return false

        val signature = runCatching { b64(parts[2]) }.getOrNull() ?: return false
        val verifier = Signature.getInstance("SHA256withECDSAinP1363Format")
        verifier.initVerify(key)
        verifier.update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
        if (!runCatching { verifier.verify(signature) }.getOrDefault(false)) return false

        val claims = runCatching { json.decodeFromString<JwtClaims>(b64(parts[1]).decodeToString()) }.getOrNull() ?: return false
        val ageSeconds = clock.instant().epochSecond - claims.iat
        if (ageSeconds > MAX_AGE_SECONDS || ageSeconds < -60) return false

        val bodyHash = MessageDigest.getInstance("SHA-256").digest(rawBody).joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(bodyHash.toByteArray(), claims.requestBodySha256.lowercase().toByteArray())
    }

    private suspend fun keyFor(kid: String): ECPublicKey? {
        val now = clock.instant()
        keys[kid]?.let { (key, fetched) -> if (now < fetched + KEY_TTL) return key }
        unknownKids[kid]?.let { if (now < it + UNKNOWN_KID_TTL) return null }
        val jwk = runCatching { plaid.getWebhookVerificationKey(kid) }.getOrNull()?.takeIf { it.expiredAt == null }
        if (jwk == null) {
            keys.remove(kid)
            if (unknownKids.size > MAX_UNKNOWN_KIDS) unknownKids.clear()
            unknownKids[kid] = now
            return null
        }
        return toPublicKey(jwk).also { keys[kid] = it to now }
    }

    @Serializable private data class JwtHeader(val alg: String, val kid: String)
    @Serializable private data class JwtClaims(
        val iat: Long,
        @SerialName("request_body_sha256") val requestBodySha256: String,
    )

    companion object {
        private const val MAX_AGE_SECONDS = 5 * 60
        private val KEY_TTL: Duration = Duration.ofHours(24)
        private val UNKNOWN_KID_TTL: Duration = Duration.ofMinutes(10)
        private const val MAX_UNKNOWN_KIDS = 1_000

        private fun b64(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

        fun toPublicKey(jwk: JwkKey): ECPublicKey {
            require(jwk.kty == "EC" && jwk.crv == "P-256") { "unsupported key ${jwk.kty}/${jwk.crv}" }
            val params = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
                .getParameterSpec(ECParameterSpec::class.java)
            val point = ECPoint(BigInteger(1, b64(jwk.x)), BigInteger(1, b64(jwk.y)))
            return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params)) as ECPublicKey
        }
    }
}
