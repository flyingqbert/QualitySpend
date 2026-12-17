package com.qualityspend

import com.auth0.jwk.Jwk
import com.auth0.jwk.JwkProvider
import com.auth0.jwk.SigningKeyNotFoundException
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.qualityspend.cloud.CloudSettings
import com.qualityspend.cloud.CloudTasksSyncScheduler
import com.qualityspend.cloud.InternalAuth
import com.qualityspend.cloud.MetadataAccessTokens
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidBalances
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.Date
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Google Cloud background work: `/internal/` (Cloud Tasks, Cloud Scheduler) and the Cloud Tasks scheduler itself. */
class CloudBackgroundWorkTest {
    private val audience = "https://qualityspend-api-abc123-uc.a.run.app"
    private val invoker = "tasks@qualityspend.iam.gserviceaccount.com"
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val public = keys.public as RSAPublicKey

    /** Google's key set, as far as these tests know: one RSA key, "test-key". */
    private val jwks = object : JwkProvider {
        override fun get(keyId: String): Jwk {
            if (keyId != "test-key") throw SigningKeyNotFoundException("no $keyId", null)
            val b64 = Base64.getUrlEncoder().withoutPadding()
            fun unsigned(b: ByteArray) = if (b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
            return Jwk.fromValues(
                mapOf(
                    "kid" to keyId, "kty" to "RSA", "alg" to "RS256", "use" to "sig",
                    "n" to b64.encodeToString(unsigned(public.modulus.toByteArray())),
                    "e" to b64.encodeToString(unsigned(public.publicExponent.toByteArray())),
                ),
            )
        }
    }
    private val internal = InternalAuth(audience, invoker, jwks)

    private fun token(
        aud: String = audience,
        email: String = invoker,
        verified: Boolean = true,
        issuer: String = "https://accounts.google.com",
        keyId: String = "test-key",
    ): String = JWT.create()
        .withKeyId(keyId).withIssuer(issuer).withAudience(aud)
        .withClaim("email", email).withClaim("email_verified", verified)
        .withIssuedAt(Date()).withExpiresAt(Date(System.currentTimeMillis() + 300_000))
        .sign(Algorithm.RSA256(public, keys.private as RSAPrivateKey))

    private suspend fun ApplicationTestBuilder.internalPost(path: String, bearer: String?): HttpResponse =
        client.post(path) { if (bearer != null) header(HttpHeaders.Authorization, "Bearer $bearer") }

    @Test fun `a Cloud Task's sync runs the sync, and a gone or malformed item doesn't make it retry forever`() {
        val plaid = FakePlaid()
        apiTest(plaid, internalAuth = internal) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("chip", "Chipotle", 23.85, date = "2026-11-27")))
            val bank: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            assertEquals(0, matt.get("/v1/transactions").body<TransactionPage>().items.size) // the sync is only queued

            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/sync/${bank.id}", token()).status)
            assertEquals(listOf("Chipotle"), matt.get("/v1/transactions").body<TransactionPage>().items.map { it.merchant })

            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/sync/${UUID.randomUUID()}", token()).status)
            assertEquals(HttpStatusCode.BadRequest, internalPost("/internal/sync/not-a-uuid", token()).status)
        }
    }

    @Test fun `internal plaid webhooks points every bank at this environment, past one that fails`() {
        val plaid = FakePlaid()
        apiTest(plaid, internalAuth = internal) { _ ->
            val matt = clientFor("matt")
            matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }
            // A second person's bank (one person can't link the same login twice).
            clientFor("kim").post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub2", institutionName = "BCU")) }
            plaid.failWebhookUpdateFor = "access-sandbox-pub1"
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/plaid/webhooks", token()).status)
            assertEquals(listOf("access-sandbox-pub2" to "https://example.test/webhooks/plaid"), plaid.webhookUpdates)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/plaid/webhooks", null).status)
        }
    }

    @Test fun `the daily retirement refresh queues one sync per stale bank with a linked retirement account`() {
        val plaid = FakePlaid().apply {
            accountsByToken["pub1"] = listOf(PlaidAccount("f-401k", "401k", null, "3318", "investment", "401k", PlaidBalances(612_400.12)))
            accountsByToken["pub2"] = listOf(PlaidAccount("v-ira", "IRA", null, "5521", "investment", "ira", PlaidBalances(416_672.81)))
        }
        apiTest(plaid, internalAuth = internal) { s ->
            val matt = clientFor("matt")
            val fidelity: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "Fidelity")) }.body()
            matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub2", institutionName = "Vanguard")) }
            val person: com.qualityspend.shared.api.RetirementPersonDto = matt.post("/v1/retirement/people") {
                setBody(
                    com.qualityspend.shared.api.CreateRetirementPersonRequest(
                        name = "Matt", birthMonth = "1979-09", salaryCents = 100, balanceCents = 100, stopWorkMonth = "2035-09",
                        withdrawalAge = 60, retirementYears = 40,
                    ),
                )
            }.body()
            assertEquals(HttpStatusCode.OK, matt.put("/v1/retirement/people/${person.id}/accounts/${fidelity.accounts.single().id}").status)
            val scheduler = s.scheduler as com.qualityspend.support.RecordingScheduler
            scheduler.scheduled.clear()

            // Neither bank has synced yet: only the one holding a linked account is queued.
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/retirement/refresh", token()).status)
            assertEquals(listOf(UUID.fromString(fidelity.id)), scheduler.scheduled)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/retirement/refresh", null).status)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/retirement/refresh", "dev-matt").status)

            // Synced since: nothing to do.
            matt.post("/v1/connections/${fidelity.id}/sync")
            scheduler.scheduled.clear()
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/retirement/refresh", token()).status)
            assertEquals(emptyList(), scheduler.scheduled)
        }
    }

    @Test fun `the retirement refresh only answers the invoker, and one failing enqueue doesn't stop the rest`() {
        val plaid = FakePlaid().apply {
            accountsByToken["pub1"] = listOf(PlaidAccount("f-401k", "401k", null, "3318", "investment", "401k", PlaidBalances(612_400.12)))
            accountsByToken["pub2"] = listOf(PlaidAccount("v-ira", "IRA", null, "5521", "investment", "ira", PlaidBalances(416_672.81)))
        }
        apiTest(plaid, internalAuth = internal) { s ->
            val matt = clientFor("matt")
            val fidelity: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "Fidelity")) }.body()
            val vanguard: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub2", institutionName = "Vanguard")) }.body()
            val person: com.qualityspend.shared.api.RetirementPersonDto = matt.post("/v1/retirement/people") {
                setBody(
                    com.qualityspend.shared.api.CreateRetirementPersonRequest(
                        name = "Matt", birthMonth = "1979-09", salaryCents = 100, balanceCents = 100, stopWorkMonth = "2035-09",
                        withdrawalAge = 60, retirementYears = 40,
                    ),
                )
            }.body()
            for (bank in listOf(fidelity, vanguard)) {
                assertEquals(HttpStatusCode.OK, matt.put("/v1/retirement/people/${person.id}/accounts/${bank.accounts.single().id}").status)
            }
            val scheduler = s.scheduler as com.qualityspend.support.RecordingScheduler
            scheduler.scheduled.clear()

            // No token, the dev shortcut, or another audience: nothing is queued.
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/retirement/refresh", null).status)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/retirement/refresh", "dev-matt").status)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/retirement/refresh", token(aud = "https://elsewhere.example")).status)
            assertEquals(emptyList(), scheduler.scheduled)

            // Whichever bank comes first fails to enqueue; the other is still queued and the job answers 204 (no retry storm).
            val ids = listOf(fidelity, vanguard).map { UUID.fromString(it.id) }.sorted()
            scheduler.failFor += ids.first()
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/retirement/refresh", token()).status)
            assertEquals(listOf(ids.last()), scheduler.scheduled)
        }
    }

    @Test fun `a refresh sync on top of a webhook's for the same bank is harmless`() {
        val plaid = FakePlaid()
        apiTest(plaid, internalAuth = internal) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("chip", "Chipotle", 23.85, date = "2026-11-27")))
            val bank: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            plaid.syncCursors.clear()
            // The webhook's task and the refresh's task both run: the second fetches from the cursor the first stored.
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/sync/${bank.id}", token()).status)
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/sync/${bank.id}", token()).status)
            assertEquals(listOf(null, "c1"), plaid.syncCursors)
            assertEquals(listOf("Chipotle"), matt.get("/v1/transactions").body<TransactionPage>().items.map { it.merchant })
        }
    }

    @Test fun `the hourly savings run answers 204`() = apiTest(internalAuth = internal) { _ ->
        assertEquals(HttpStatusCode.NoContent, internalPost("/internal/savings/run", token()).status)
    }

    @Test fun `the notification tick answers 204, with push on or off, and only to the invoker`() {
        apiTest(internalAuth = internal) { _ ->
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/notifications/tick", token()).status)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/notifications/tick", null).status)
            assertEquals(HttpStatusCode.Unauthorized, internalPost("/internal/notifications/tick", "dev-matt").status)
        }
        apiTest(internalAuth = internal, pushSender = com.qualityspend.support.RecordingPushSender()) { _ ->
            assertEquals(HttpStatusCode.NoContent, internalPost("/internal/notifications/tick", token()).status)
        }
    }

    @Test fun `only the invoker's Google-signed token for this audience opens internal, and it opens nothing else`() = apiTest(internalAuth = internal) { _ ->
        val path = "/internal/savings/run"
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, null).status)
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, "dev-matt").status) // the dev shortcut
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, token(aud = "https://elsewhere.example")).status)
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, token(email = "someone@qualityspend.iam.gserviceaccount.com")).status)
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, token(verified = false)).status)
        // A Firebase ID token (issuer securetoken.google.com) for the same audience is not a Google OIDC token.
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, token(issuer = "https://securetoken.google.com/qualityspend")).status)
        assertEquals(HttpStatusCode.Unauthorized, internalPost(path, token(keyId = "unknown")).status)
        // The internal token isn't a user: the app's API refuses it.
        val me = client.get("/v1/me") { header(HttpHeaders.Authorization, "Bearer ${token()}") }
        assertEquals(HttpStatusCode.Unauthorized, me.status)
    }

    @Test fun `without the cloud settings there are no internal routes`() = apiTest { _ ->
        assertEquals(HttpStatusCode.NotFound, internalPost("/internal/savings/run", token()).status)
    }

    @Test fun `the Cloud Tasks scheduler queues an OIDC-signed POST to internal sync`() = runBlocking {
        val settings = CloudSettings("projects/qualityspend/locations/us-central1/queues/plaid-sync", audience, invoker)
        val seen = mutableListOf<Pair<String, String>>()
        var auth: String? = null
        val ok = HttpClient(MockEngine { req ->
            seen += req.url.toString() to (req.body as io.ktor.http.content.TextContent).text
            auth = req.headers[HttpHeaders.Authorization]
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val item = UUID.randomUUID()
        CloudTasksSyncScheduler(ok, settings) { "access-1" }.schedule(item)
        assertEquals("https://cloudtasks.googleapis.com/v2/projects/qualityspend/locations/us-central1/queues/plaid-sync/tasks", seen.single().first)
        assertEquals("Bearer access-1", auth)
        val request = Json.parseToJsonElement(seen.single().second).jsonObject["task"]!!.jsonObject["httpRequest"]!!.jsonObject
        assertEquals("$audience/internal/sync/$item", request["url"]!!.jsonPrimitive.content)
        assertEquals("POST", request["httpMethod"]!!.jsonPrimitive.content)
        val oidc = request["oidcToken"]!!.jsonObject
        assertEquals(invoker, oidc["serviceAccountEmail"]!!.jsonPrimitive.content)
        assertEquals(audience, oidc["audience"]!!.jsonPrimitive.content)

        // Cloud Tasks refusing is logged, not thrown: the link or webhook that asked has already succeeded.
        val refusing = HttpClient(MockEngine { respondError(HttpStatusCode.Forbidden, "denied") })
        CloudTasksSyncScheduler(refusing, settings) { "access-1" }.schedule(item)
    }

    @Test fun `metadata access tokens are reused until a minute before they expire`() = runBlocking {
        var calls = 0
        val clock = TestClock()
        val http = HttpClient(MockEngine { req ->
            calls++
            assertEquals("Google", req.headers["Metadata-Flavor"])
            respond("""{"access_token":"t$calls","expires_in":3599,"token_type":"Bearer"}""", HttpStatusCode.OK)
        })
        val tokens = MetadataAccessTokens(http, clock)
        assertEquals("t1", tokens.get())
        clock.now = clock.now.plusSeconds(3000)
        assertEquals("t1", tokens.get())
        clock.now = clock.now.plusSeconds(560) // 40 s before expiry
        assertEquals("t2", tokens.get())
        assertEquals(2, calls)
    }

    @Test fun `cloud settings are checked at start-up`() {
        assertFailsWith<IllegalArgumentException> { CloudSettings("plaid-sync", audience, invoker) }
        assertFailsWith<IllegalArgumentException> { CloudSettings("projects/p/locations/l/queues/q", "$audience/", invoker) }
        assertFailsWith<IllegalArgumentException> { CloudSettings("projects/p/locations/l/queues/q", audience, "matt@example.com") }
    }
}
