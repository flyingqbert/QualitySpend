package com.qualityspend

import com.qualityspend.plaid.InstitutionResponse
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidInstitution
import com.qualityspend.service.CONNECTIONS_SQL
import com.qualityspend.service.InstitutionService
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Bank logos (design/bank-logos/plan.md §6, §11): fetch and cache, the connections DTO, and the public endpoint. */
class InstitutionLogoTest {

    private val ins = "ins_123456"
    private val logoA = png(32, 32, 0x2153C4)
    private val logoB = png(32, 32, 0x1E6B45)

    private fun png(w: Int, h: Int, rgb: Int = 0, noise: Boolean = false): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val rnd = Random(7)
        for (x in 0 until w) for (y in 0 until h) img.setRGB(x, y, if (noise) rnd.nextInt() else rgb)
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun answer(logo: ByteArray?, color: String? = "#0B5FA5", raw: String? = null): suspend (String) -> InstitutionResponse = { id ->
        InstitutionResponse(PlaidInstitution(id, "BCU", raw ?: logo?.let { Base64.getEncoder().encodeToString(it) }, color))
    }

    private fun plaidWithLogo(logo: ByteArray? = logoA, color: String? = "#0B5FA5") = FakePlaid().apply {
        institutionId = ins
        institution = answer(logo, color)
    }

    private class Row(val status: String, val png: ByteArray?, val version: String?, val color: String?, val attempts: Int, val next: Instant)

    private suspend fun row(id: String = ins): Row? = TestDb.db.tx {
        one("SELECT * FROM institutions WHERE institution_id = ?", id) {
            Row(
                it.getString("fetch_status"), it.getBytes("logo_png"), it.getString("logo_version"), it.getString("primary_color"),
                it.getInt("attempts"), it.getTimestamp("next_fetch_at").toInstant(),
            )
        }
    }

    private suspend fun rowCount() = TestDb.db.tx { one("SELECT count(*) AS n FROM institutions") { it.getInt("n") } }

    private suspend fun HttpClient.link(pub: String = "pub1"): ConnectionDto =
        post("/v1/plaid/exchange") { setBody(ExchangeRequest(pub, institutionName = "BCU")) }
            .also { assertEquals(HttpStatusCode.Created, it.status) }.body()

    private suspend fun HttpClient.connections(): List<ConnectionDto> = get("/v1/connections").body()

    // ---------- fetching and caching

    @Test fun `linking fetches the logo and the 201 already carries it`() = apiTest(plaidWithLogo()) { _ ->
        val bank = clientFor("matt").link()
        val version = InstitutionService.logoVersion(logoA)
        assertEquals("/v1/institutions/$ins/logo?v=$version", bank.logoUrl)
        assertEquals("#0B5FA5", bank.brandColor)
        val r = row()!!
        assertEquals("ok", r.status)
        assertContentEquals(logoA, r.png)
        assertEquals(16, version.length)
        assertEquals(0, r.attempts)
        assertEquals(bank.logoUrl, clientFor("matt").connections().single().logoUrl)
    }

    @Test fun `a fresh row isn't fetched again until it's due`() {
        val clock = TestClock()
        val plaid = plaidWithLogo()
        apiTest(plaid, clock = clock) { s ->
            s.institutions.ensure(ins)
            s.institutions.ensure(ins)
            assertEquals(1, plaid.institutionCalls.size)
            clock.now = clock.now.plus(InstitutionService.RECHECK)
            s.institutions.ensure(ins)
            assertEquals(2, plaid.institutionCalls.size)
        }
    }

    @Test fun `every sync checks the logo, which backfills banks linked before logos`() {
        val plaid = FakePlaid().apply { institutionId = ins }
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val bank = matt.link()
            assertNull(bank.logoUrl) // Plaid didn't know it at link time
            plaid.institution = answer(logoA)
            // The "none" row isn't due for 30 days; an old item (no row at all) is what sync backfills.
            TestDb.db.tx { update("DELETE FROM institutions") }
            matt.post("/v1/connections/${bank.id}/sync")
            assertEquals("#0B5FA5", matt.connections().single().brandColor)
        }
    }

    @Test fun `no logo, bad color, non-PNG, oversize and unknown institutions`() = apiTest(FakePlaid()) { s ->
        val plaid = s.plaid as FakePlaid
        suspend fun case(id: String, f: suspend (String) -> InstitutionResponse): Row {
            plaid.institution = f
            s.institutions.ensure(id)
            return row(id)!!
        }
        case("ins_1", answer(null)).let { assertEquals("none", it.status); assertNull(it.png); assertNull(it.version); assertEquals("#0B5FA5", it.color) }
        case("ins_2", answer(logoA, color = "blue")).let { assertEquals("ok", it.status); assertNull(it.color) }
        case("ins_3", answer(null, raw = Base64.getEncoder().encodeToString("<svg/>".toByteArray()))).let { assertEquals("none", it.status); assertNull(it.png) }
        case("ins_4", answer(png(200, 200, noise = true))).let { assertEquals("none", it.status) } // > 64 KB
        case("ins_5", answer(png(600, 10))).let { assertEquals("none", it.status) } // > 512 px a side
        case("ins_6", answer(null, raw = "%%%not base64")).let { assertEquals("none", it.status) }
        case("ins_7") { throw PlaidException(400, "INVALID_INPUT", "INSTITUTION_NOT_FOUND", "nope") }.let {
            assertEquals("none", it.status); assertEquals(0, it.attempts)
            assertTrue(it.next.isAfter(Instant.now().plus(java.time.Duration.ofDays(29))))
        }
        assertTrue(png(200, 200, noise = true).size > 64 * 1024, "the oversize fixture must really be over 64 KB")
    }

    @Test fun `ids that aren't Plaid's are never fetched`() = apiTest(FakePlaid()) { s ->
        s.institutions.ensure("ins_bcu")
        s.institutions.ensure(null)
        s.institutions.ensure("ins_1; DROP TABLE x")
        assertTrue((s.plaid as FakePlaid).institutionCalls.isEmpty())
        assertEquals(0, rowCount())
    }

    @Test fun `failures back off 1h, 6h, 24h, then daily, and never wipe a stored logo`() {
        val clock = TestClock()
        val plaid = plaidWithLogo()
        apiTest(plaid, clock = clock) { s ->
            s.institutions.ensure(ins)
            val ok = row()!!
            plaid.institution = { throw PlaidException(500, "API_ERROR", "INTERNAL_SERVER_ERROR", "down") }
            clock.now = ok.next
            val expected = listOf(1L, 6L, 24L, 24L)
            for ((i, hours) in expected.withIndex()) {
                s.institutions.ensure(ins)
                val r = row()!!
                assertEquals("failed", r.status)
                assertEquals(i + 1, r.attempts)
                assertEquals(clock.now.plus(java.time.Duration.ofHours(hours)), r.next)
                assertContentEquals(logoA, r.png)
                assertEquals(ok.version, r.version)
                assertEquals("#0B5FA5", r.color)
                clock.now = r.next
            }
            // Rate limits count as failures too; then a success resets attempts and brings the new logo.
            plaid.institution = { throw PlaidException(429, "RATE_LIMIT_EXCEEDED", "RATE_LIMIT", "slow down") }
            s.institutions.ensure(ins)
            assertEquals(5, row()!!.attempts)
            clock.now = row()!!.next
            plaid.institution = answer(logoB)
            s.institutions.ensure(ins)
            row()!!.let { assertEquals("ok", it.status); assertEquals(0, it.attempts); assertEquals(InstitutionService.logoVersion(logoB), it.version) }
        }
    }

    @Test fun `two concurrent ensures for one institution end in one row with one version`() {
        val plaid = plaidWithLogo()
        val bothCalled = CompletableDeferred<Unit>()
        plaid.institution = { id ->
            if (synchronized(plaid.institutionCalls) { plaid.institutionCalls.size } >= 2) bothCalled.complete(Unit)
            bothCalled.await()
            answer(logoA)(id)
        }
        apiTest(plaid) { s ->
            coroutineScope { List(2) { async { s.institutions.ensure(ins) } }.awaitAll() }
            assertEquals(2, plaid.institutionCalls.size)
            assertEquals(1, rowCount())
            assertEquals(InstitutionService.logoVersion(logoA), row()!!.version)
        }
    }

    @Test fun `a Plaid timeout at link still answers 201, without a logo`() {
        val plaid = FakePlaid().apply { institutionId = ins; institution = { awaitCancellation() } }
        apiTest(plaid, logoFetchTimeout = 200.milliseconds) { _ ->
            val bank = clientFor("matt").link()
            assertNull(bank.logoUrl)
            assertNull(bank.brandColor)
            row()!!.let { assertEquals("failed", it.status); assertEquals(1, it.attempts) }
        }
    }

    @Test fun `a Plaid timeout or error after a sync leaves its result and cursor alone`() {
        val plaid = FakePlaid().apply { institutionId = ins }
        apiTest(plaid, logoFetchTimeout = 200.milliseconds) { _ ->
            val matt = clientFor("matt")
            val bank = matt.link()
            TestDb.db.tx { update("DELETE FROM institutions") }
            plaid.institution = { awaitCancellation() }
            plaid.page(added = listOf(txn("t1", "Costco", 64.19)), cursor = "cursor-1")
            val r = matt.post("/v1/connections/${bank.id}/sync")
            assertEquals(HttpStatusCode.OK, r.status)
            assertEquals(SyncResultDto(1, 0, 0), r.body())
            assertEquals("cursor-1", TestDb.db.tx { one("SELECT sync_cursor FROM plaid_items") { it.getString(1) } })
            assertEquals("failed", row()!!.status)

            TestDb.db.tx { update("DELETE FROM institutions") }
            plaid.institution = { error("boom") }
            plaid.page(cursor = "cursor-2")
            assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/${bank.id}/sync").status)
            assertEquals("cursor-2", TestDb.db.tx { one("SELECT sync_cursor FROM plaid_items") { it.getString(1) } })
        }
    }

    // ---------- the connections DTO

    @Test fun `no institution id, no row yet, or a none row all mean no logo and no color`() {
        val plaid = FakePlaid().apply { institutionId = null }
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            matt.link("pub1") // no institution id at all
            plaid.institutionId = "ins_42"
            plaid.accounts = listOf(plaid.accounts.single().copy(accountId = "acc-2", mask = "9921"))
            matt.link("pub2") // Plaid doesn't know it: a "none" row
            TestDb.db.tx {
                update("UPDATE plaid_items SET institution_id = 'ins_77' WHERE plaid_item_id = 'item-pub1'") // no row
            }
            assertEquals("none", row("ins_42")!!.status)
            TestDb.db.tx { update("UPDATE institutions SET primary_color = '#0B5FA5' WHERE institution_id = 'ins_42'") }
            val list = matt.connections()
            assertEquals(2, list.size)
            list.forEach { assertNull(it.logoUrl); assertNull(it.brandColor) }
            val overview: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertTrue(overview.connections.all { it.logoUrl == null && it.brandColor == null })
        }
    }

    @Test fun `the connections query never reads the logo bytes`() {
        assertFalse("logo_png" in CONNECTIONS_SQL)
        assertTrue("LEFT JOIN institutions" in CONNECTIONS_SQL)
    }

    @Test fun `old clients' JSON without the new fields still parses`() {
        val old = """{"id":"i1","institutionName":"BCU","status":"connected","lastSyncedAt":null,"historyPending":false,"accounts":[]}"""
        val dto = apiJson.decodeFromString<ConnectionDto>(old)
        assertNull(dto.logoUrl)
        assertNull(dto.brandColor)
    }

    // ---------- the public endpoint

    @Test fun `the logo is public, cacheable and versioned by ETag`() = apiTest(plaidWithLogo()) { s ->
        s.institutions.ensure(ins)
        val version = InstitutionService.logoVersion(logoA)
        val r = client.get("/v1/institutions/$ins/logo?v=$version") // no Authorization, no device headers
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("image/png", r.headers[HttpHeaders.ContentType])
        assertEquals("public, max-age=31536000, immutable", r.headers[HttpHeaders.CacheControl])
        assertEquals("\"$version\"", r.headers[HttpHeaders.ETag])
        assertEquals("nosniff", r.headers["X-Content-Type-Options"])
        assertEquals("default-src 'none'", r.headers["Content-Security-Policy"])
        assertNull(r.headers[HttpHeaders.Vary])
        assertContentEquals(logoA, r.readRawBytes())

        val cached = client.get("/v1/institutions/$ins/logo?v=$version") { header(HttpHeaders.IfNoneMatch, "\"$version\"") }
        assertEquals(HttpStatusCode.NotModified, cached.status)
        assertEquals(0, cached.readRawBytes().size)
    }

    @Test fun `a stale version gets the current bytes and ETag`() {
        val clock = TestClock()
        val plaid = plaidWithLogo()
        apiTest(plaid, clock = clock) { s ->
            s.institutions.ensure(ins)
            val old = InstitutionService.logoVersion(logoA)
            clock.now = clock.now.plus(InstitutionService.RECHECK)
            plaid.institution = answer(logoB)
            s.institutions.ensure(ins)
            val r = client.get("/v1/institutions/$ins/logo?v=$old") { header(HttpHeaders.IfNoneMatch, "\"$old\"") }
            assertEquals(HttpStatusCode.OK, r.status)
            assertEquals("\"${InstitutionService.logoVersion(logoB)}\"", r.headers[HttpHeaders.ETag])
            assertContentEquals(logoB, r.readRawBytes())
        }
    }

    @Test fun `unknown, malformed and logo-less institutions are a short-cached 404`() = apiTest(plaidWithLogo(logo = null)) { s ->
        s.institutions.ensure(ins) // a "none" row
        for (path in listOf("ins_999", "ins_bcu", "ins_1234567890123", "abc", ins)) {
            val r = client.get("/v1/institutions/$path/logo")
            assertEquals(HttpStatusCode.NotFound, r.status, path)
            assertEquals("public, max-age=300", r.headers[HttpHeaders.CacheControl], path)
            assertTrue("\"not_found\"" in r.bodyAsText(), path)
        }
        assertNotNull(row())
    }
}
