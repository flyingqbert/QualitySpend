package com.qualityspend

import kotlin.test.assertEquals
import com.qualityspend.plaid.JwkKey
import com.qualityspend.plaid.WebhookVerifier
import com.qualityspend.support.FakePlaid
import kotlinx.coroutines.runBlocking
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebhookVerifierTest {
    private val now = Instant.parse("2026-11-28T18:00:00Z")
    private val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val plaid = FakePlaid().apply { webhookKey = jwk(keyPair.public as ECPublicKey) }
    private val verifier = WebhookVerifier(plaid, Clock.fixed(now, ZoneOffset.UTC))
    private val body = """{"webhook_type":"TRANSACTIONS","webhook_code":"SYNC_UPDATES_AVAILABLE","item_id":"i1"}""".toByteArray()

    @Test fun `accepts a correctly signed fresh webhook`() = runBlocking {
        assertTrue(verifier.verify(jwt(body, now.epochSecond), body))
    }

    @Test fun `rejects a changed body`() = runBlocking {
        assertFalse(verifier.verify(jwt(body, now.epochSecond), body + ' '.code.toByte()))
    }

    @Test fun `rejects an old webhook`() = runBlocking {
        assertFalse(verifier.verify(jwt(body, now.epochSecond - 600), body))
    }

    @Test fun `rejects a missing or malformed header`() = runBlocking {
        assertFalse(verifier.verify(null, body))
        assertFalse(verifier.verify("not.a.jwt.at.all", body))
    }

    @Test fun `rejects a signature from another key`() = runBlocking {
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        assertFalse(verifier.verify(jwt(body, now.epochSecond, other.private), body))
    }

    @Test fun `an unknown key id asks Plaid once, not on every request`() = runBlocking {
        plaid.webhookKey = null
        repeat(5) { assertFalse(verifier.verify(jwt(body, now.epochSecond), body)) }
        assertEquals(1, plaid.webhookKeyFetches)
    }

    @Test fun `a known key is cached`() = runBlocking {
        repeat(3) { assertTrue(verifier.verify(jwt(body, now.epochSecond), body)) }
        assertEquals(1, plaid.webhookKeyFetches)
    }

    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun jwt(body: ByteArray, iat: Long, key: java.security.PrivateKey = keyPair.private): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
        val header = b64("""{"alg":"ES256","kid":"k1","typ":"JWT"}""".toByteArray())
        val claims = b64("""{"iat":$iat,"request_body_sha256":"$hash"}""".toByteArray())
        val sig = Signature.getInstance("SHA256withECDSAinP1363Format").apply {
            initSign(key)
            update("$header.$claims".toByteArray())
        }.sign()
        return "$header.$claims.${b64(sig)}"
    }

    private fun jwk(pub: ECPublicKey): JwkKey {
        fun coord(v: BigInteger): String {
            val raw = v.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            return b64(ByteArray(32 - raw.size) + raw)
        }
        return JwkKey("ES256", "P-256", "k1", "EC", coord(pub.w.affineX), coord(pub.w.affineY))
    }
}
