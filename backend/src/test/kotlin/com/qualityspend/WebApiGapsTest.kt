package com.qualityspend

import com.qualityspend.config.AppConfig
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.BulkUpdateResponse
import com.qualityspend.shared.api.SplitsRequest
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.RestoreTransactionsRequest
import com.qualityspend.shared.api.RestoreTransactionsResponse
import com.qualityspend.shared.api.RuleRequest
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionFilterDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionSnapshotDto
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W0.5 phase 3: the API gaps the web client needs (web/PLAN.md section 9, gaps 1, 2, 9, 10, 11). */
class WebApiGapsTest {

    private suspend fun HttpClient.categoryId(name: String) = get("/v1/categories").body<List<CategoryDto>>().first { it.name == name }.id
    private suspend fun HttpClient.page(query: String = ""): TransactionPage = get("/v1/transactions$query").body()
    private suspend fun HttpClient.merchants(query: String = "") = page(query).items.map { it.merchant }
    private suspend fun HttpClient.byMerchant(m: String) = page("?limit=200").items.first { it.merchant == m }
    private suspend fun HttpClient.linkAndSync(): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return item
    }
    private suspend fun HttpClient.bulk(req: BulkTransactionUpdate) = post("/v1/transactions/bulk") { setBody(req) }
    private suspend fun HttpClient.restore(items: List<TransactionSnapshotDto>): RestoreTransactionsResponse =
        post("/v1/transactions/restore") { setBody(RestoreTransactionsRequest(items)) }.body()

    /** Every page of [query] in [sort]/[order], [size] rows at a time, following the cursor. */
    private suspend fun HttpClient.allPages(query: String, size: Int): List<String> {
        val out = mutableListOf<String>()
        var cursor: String? = null
        do {
            val p = page("?$query&limit=$size" + (cursor?.let { "&cursor=$it" } ?: ""))
            out += p.items.map { it.merchant }
            cursor = p.nextCursor
        } while (cursor != null)
        return out
    }

    // ---------- Gap 1: Plaid web OAuth

    @Test fun `a web link token gets the redirect URI from the server's allow-list, never from the client`() {
        val plaid = FakePlaid()
        val uris = listOf("https://app.example.test/plaid/oauth", "http://localhost:3000/plaid/oauth")
        apiTest(plaid, plaidWebRedirectUris = uris) { _ ->
            val web = clientFor("matt")
            // Android is unchanged: package name, no redirect URI.
            web.post("/v1/plaid/link-token") { setBody(LinkTokenRequest(androidPackageName = "com.qualityspend.app")) }
            web.post("/v1/plaid/link-token") { setBody(LinkTokenRequest(androidPackageName = "com.qualityspend.app", platform = "android")) }
            plaid.linkRequests.takeLast(2).forEach {
                assertEquals("com.qualityspend.app", it.androidPackageName)
                assertNull(it.redirectUri)
            }

            // Web: the allow-listed URI on the caller's origin; a package name sent by mistake is dropped.
            assertEquals(HttpStatusCode.OK, web.post("/v1/plaid/link-token") {
                header("Origin", "http://localhost:3000")
                setBody(LinkTokenRequest(platform = "web", androidPackageName = "com.qualityspend.app"))
            }.status)
            assertEquals("http://localhost:3000/plaid/oauth", plaid.linkRequests.last().redirectUri)
            assertNull(plaid.linkRequests.last().androidPackageName)

            // An origin that isn't on the list (or none) gets the first entry, not something built from the request.
            web.post("/v1/plaid/link-token") { header("Origin", "https://evil.example"); setBody(LinkTokenRequest(platform = "web")) }
            assertEquals(uris.first(), plaid.linkRequests.last().redirectUri)
            web.post("/v1/plaid/link-token") { setBody(LinkTokenRequest(platform = "web")) }
            assertEquals(uris.first(), plaid.linkRequests.last().redirectUri)

            // iOS: neither.
            web.post("/v1/plaid/link-token") { setBody(LinkTokenRequest(platform = "ios")) }
            assertNull(plaid.linkRequests.last().redirectUri)

            val bad = web.post("/v1/plaid/link-token") { setBody(LinkTokenRequest(platform = "desktop")) }
            assertEquals(HttpStatusCode.BadRequest, bad.status)
            assertEquals("platform", bad.body<ErrorResponse>().field)
        }
    }

    @Test fun `without an allow-list a web link token has no redirect URI`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            assertEquals(HttpStatusCode.OK, clientFor("matt").post("/v1/plaid/link-token") { setBody(LinkTokenRequest(platform = "web")) }.status)
            assertNull(plaid.linkRequests.single().redirectUri)
        }
    }

    @Test fun `PLAID_WEB_REDIRECT_URIS and the web and iOS minimum versions are read from config`() {
        val base = mapOf(
            "APP_ENV" to "local", "FIREBASE_PROJECT_ID" to "p", "PLAID_CLIENT_ID" to "c", "PLAID_SECRET" to "s",
            "TOKEN_ENCRYPTION_KEY" to Base64.getEncoder().encodeToString(ByteArray(32)),
        )
        val none = File("does-not-exist.env")
        val prod = base + mapOf("APP_ENV" to "production", "DATABASE_URL" to "jdbc:postgresql://db/x", "DATABASE_USER" to "u", "DATABASE_PASSWORD" to "pw")

        assertEquals(emptyList(), AppConfig.load(base, none).plaidWebRedirectUris)
        assertEquals(
            listOf("https://app.example.test/plaid/oauth", "http://localhost:3000/plaid/oauth"),
            AppConfig.load(base + ("PLAID_WEB_REDIRECT_URIS" to " https://app.example.test/plaid/oauth , http://localhost:3000/plaid/oauth"), none)
                .plaidWebRedirectUris,
        )
        // http only for localhost, and only locally; no queries; no relative paths.
        assertFailsWith<IllegalArgumentException> { AppConfig.load(prod + ("PLAID_WEB_REDIRECT_URIS" to "http://localhost:3000/plaid/oauth"), none) }
        assertFailsWith<IllegalArgumentException> { AppConfig.load(base + ("PLAID_WEB_REDIRECT_URIS" to "http://example.test/plaid/oauth"), none) }
        assertFailsWith<IllegalArgumentException> { AppConfig.load(base + ("PLAID_WEB_REDIRECT_URIS" to "https://example.test/oauth?x=1"), none) }
        assertFailsWith<IllegalArgumentException> { AppConfig.load(base + ("PLAID_WEB_REDIRECT_URIS" to "/plaid/oauth"), none) }

        val versions = AppConfig.load(
            base + mapOf("MIN_CLIENT_VERSION_ANDROID" to "1.4.0", "MIN_CLIENT_VERSION_IOS" to "1.0.0", "MIN_CLIENT_VERSION_WEB" to "0.3.0"), none,
        ).minClientVersions
        assertEquals(mapOf("android" to "1.4.0", "ios" to "1.0.0", "web" to "0.3.0"), versions)
    }

    // ---------- Gap 2: minimum versions per platform, X-Client-Platform as an open enum

    @Test fun `X-Client-Platform is an open enum`() {
        assertEquals(ClientPlatform.Web, ClientPlatform.parse(" Web "))
        assertEquals(ClientPlatform.Ios, ClientPlatform.parse("ios"))
        assertEquals(ClientPlatform.Other, ClientPlatform.parse("watchos"))
        assertNull(ClientPlatform.parse(null))
        assertNull(ClientPlatform.parse("  "))
    }

    @Test fun `web and iOS builds older than their minimum get 426, unknown platforms and no platform pass`() =
        apiTest(minClientVersions = mapOf("web" to "0.3.0", "ios" to "1.0.0", "android" to "1.4.0")) { _ ->
            val bare = bareClient()
            suspend fun me(platform: String?, version: String?) = bare.get("/v1/me") {
                platform?.let { header("X-Client-Platform", it) }
                version?.let { header("X-Client-Version", it) }
            }.status

            assertEquals(HttpStatusCode.UpgradeRequired, me("web", "0.2.9+abc123"))
            assertEquals(HttpStatusCode.UpgradeRequired, me("web", null))
            assertEquals(HttpStatusCode.OK, me("web", "0.3.0+abc123"))
            assertEquals(HttpStatusCode.UpgradeRequired, me("ios", "0.9"))
            assertEquals(HttpStatusCode.OK, me("ios", "1.0.0"))
            // Unknown platforms are "other": never rejected, even with no or an old version.
            assertEquals(HttpStatusCode.OK, me("watchos", "0.0.1"))
            assertEquals(HttpStatusCode.OK, me("other", null))
            // No platform header at all (and no X-Device-Platform): no check.
            assertEquals(HttpStatusCode.OK, me(null, "0.0.1"))
            assertEquals(HttpStatusCode.OK, me(null, null))
        }

    /** Signed in, with a device id, but no platform headers. */
    private fun ApplicationTestBuilder.bareClient() = createClient {
        install(ContentNegotiation) { json(apiJson) }
        defaultRequest {
            header("Authorization", "Bearer dev-matt")
            header("X-Device-Id", "matt-browser-0001")
            contentType(ContentType.Application.Json)
        }
    }

    // ---------- Gap 9: sort and the new filters

    @Test fun `transactions sort by date, amount or merchant and page stably through ties`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("a", "Target", 20.00, date = "2026-11-05"),
                    txn("b", "aldi", 20.00, date = "2026-11-07"),
                    txn("c", "Costco", 99.50, date = "2026-11-06"),
                    txn("d", "Target", 5.25, date = "2026-11-08"),
                    txn("e", "Bp", 20.00, date = "2026-11-06"),
                    txn("f", "Zara", -15.00, date = "2026-11-04"),
                ),
            )
            matt.linkAndSync()

            assertEquals(listOf("2026-11-08", "2026-11-07", "2026-11-06", "2026-11-06", "2026-11-05", "2026-11-04"), matt.page().items.map { it.date })

            // Amount: biggest first by default; ties newest first.
            assertEquals(listOf("Costco", "aldi", "Bp", "Target", "Target", "Zara"), matt.merchants("?sort=amount"))
            assertEquals(listOf("Zara", "Target", "aldi", "Bp", "Target", "Costco"), matt.merchants("?sort=amount&order=asc"))
            // Merchant: A to Z by default, case-insensitive; the two Targets newest first.
            assertEquals(listOf("aldi", "Bp", "Costco", "Target", "Target", "Zara"), matt.merchants("?sort=merchant"))
            assertEquals(listOf("2026-11-08", "2026-11-05"), matt.page("?sort=merchant").items.filter { it.merchant == "Target" }.map { it.date })
            assertEquals(listOf("Zara", "Target", "Target", "Costco", "Bp", "aldi"), matt.merchants("?sort=merchant&order=desc"))
            assertEquals(matt.merchants("?order=asc").reversed(), matt.merchants())

            // Paging one row at a time follows the same order through every tie, in every sort and direction.
            for (q in listOf("sort=date", "sort=date&order=asc", "sort=amount", "sort=amount&order=asc", "sort=merchant", "sort=merchant&order=desc")) {
                assertEquals(matt.merchants("?$q"), matt.allPages(q, 1), q)
                assertEquals(matt.merchants("?$q"), matt.allPages(q, 4), q)
            }

            // A cursor only works with the order it came from.
            val amountCursor = matt.page("?sort=amount&limit=2").nextCursor!!
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?sort=merchant&limit=2&cursor=$amountCursor").status)
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?sort=amount&order=asc&limit=2&cursor=$amountCursor").status)
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?limit=2&cursor=$amountCursor").status)
            assertEquals("sort", matt.get("/v1/transactions?sort=price").body<ErrorResponse>().field)
            assertEquals("order", matt.get("/v1/transactions?order=up").body<ErrorResponse>().field)
        }
    }

    @Test fun `filters for excluded, category source and several categories`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("pay", "BCU Payment", -500.0, date = "2026-11-20", primary = "LOAN_PAYMENTS", detailed = "LOAN_PAYMENTS_CREDIT_CARD_PAYMENT"),
                    txn("gas", "Holiday", 40.0, date = "2026-11-19", primary = "TRANSPORTATION", detailed = "TRANSPORTATION_GAS"),
                    txn("food", "Chipotle", 12.0, date = "2026-11-18", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    txn("misc", "Mystery", 9.0, date = "2026-11-17", primary = null),
                    txn("shop", "Target", 30.0, date = "2026-11-16", primary = null),
                ),
            )
            matt.linkAndSync()
            val shopping = matt.categoryId("Shopping")
            val gas = matt.categoryId("Gas & transit")
            matt.patch("/v1/transactions/${matt.byMerchant("Target").id}") { setBody(TransactionUpdate(categoryId = shopping)) }

            assertEquals(listOf("BCU Payment"), matt.merchants("?excluded=true"))
            assertEquals(listOf("Holiday", "Chipotle", "Mystery", "Target"), matt.merchants("?excluded=false"))
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?excluded=maybe").status)

            assertEquals(listOf("Target"), matt.merchants("?categorySource=manual"))
            assertEquals(listOf("Holiday", "Chipotle"), matt.merchants("?categorySource=plaid"))
            assertEquals(listOf("Holiday", "Chipotle", "Target"), matt.merchants("?categorySource=plaid&categorySource=manual"))
            assertEquals("categorySource", matt.get("/v1/transactions?categorySource=bank").body<ErrorResponse>().field)

            // Several categories: a row in any of them; "uncategorized" mixes in.
            assertEquals(listOf("Holiday", "Target"), matt.merchants("?category=$gas&category=$shopping"))
            assertEquals(listOf("Holiday", "Mystery"), matt.merchants("?category=$gas&category=uncategorized"))
            assertEquals(listOf("Holiday"), matt.merchants("?category=$gas"))
            // The summary takes the same filters.
            assertEquals(2, matt.get("/v1/transactions/summary?category=$gas&category=$shopping").body<com.qualityspend.shared.api.TransactionSummaryDto>().count)
        }
    }

    // ---------- Gap 10: bulk with filter, remove labels, excluded, reviewed:false; restore for Undo

    @Test fun `bulk removes labels, sets excluded and un-reviews, and returns each row's previous state`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = (1..3).map { txn("t$it", "Store $it", it.toDouble(), date = "2026-11-0$it", primary = null) })
            matt.linkAndSync()
            val kids: LabelDto = matt.post("/v1/labels") { setBody(mapOf("name" to "Kids")) }.body()
            val trip: LabelDto = matt.post("/v1/labels") { setBody(mapOf("name" to "Trip")) }.body()
            val ids = matt.page().items.map { it.id }

            val first: BulkUpdateResponse = matt.bulk(BulkTransactionUpdate(ids = ids, addLabelIds = listOf(kids.id, trip.id), markReviewed = true)).body()
            assertEquals(3, first.updated)
            assertTrue(first.previous.all { it.needsReview && it.labelIds.isEmpty() })

            val second: BulkUpdateResponse = matt.bulk(
                BulkTransactionUpdate(ids = ids.take(2), removeLabelIds = listOf(kids.id), reviewed = false, excluded = true),
            ).body()
            assertEquals(ids.take(2), second.previous.map { it.id })
            assertTrue(second.previous.all { !it.needsReview && !it.excluded && it.labelIds.toSet() == setOf(kids.id, trip.id) })
            val rows = matt.page().items.associateBy { it.id }
            for (id in ids.take(2)) {
                assertEquals(listOf(trip.id), rows[id]!!.labelIds)
                assertTrue(rows[id]!!.needsReview)
                assertTrue(rows[id]!!.excluded)
            }
            assertFalse(rows[ids[2]]!!.needsReview)
            assertEquals(2, rows[ids[2]]!!.labelIds.size)

            assertEquals(HttpStatusCode.BadRequest, matt.bulk(BulkTransactionUpdate(ids = ids, markReviewed = true, reviewed = false)).status)
            assertEquals(HttpStatusCode.BadRequest, matt.bulk(BulkTransactionUpdate(ids = ids, addLabelIds = listOf(kids.id), removeLabelIds = listOf(kids.id))).status)
            assertEquals(
                HttpStatusCode.BadRequest,
                matt.bulk(BulkTransactionUpdate(ids = ids, filter = TransactionFilterDto(needsReview = true), reviewed = true)).status,
            )
        }
    }

    @Test fun `bulk by filter resolves visible rows server-side, capped at 1,000`() {
        val plaid = FakePlaid()
        plaid.accounts = plaid.accounts + PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking")
        apiTest(plaid) { services ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("c1", "Cub Foods", 50.0, date = "2026-11-10", primary = null),
                    txn("c2", "Cub Foods", 60.0, date = "2026-11-11", primary = null),
                    txn("c3", "Cub Foods", 70.0, date = "2026-11-12", primary = null, account = "acc-chk"),
                    txn("o1", "Other", 10.0, date = "2026-11-12", primary = null),
                ),
            )
            matt.linkAndSync()
            val checking = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.name == "BCU Checking" }
            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = false)) }
            val groceries = matt.categoryId("Groceries")

            val r: BulkUpdateResponse = matt.bulk(
                BulkTransactionUpdate(filter = TransactionFilterDto(search = "cub"), categoryId = groceries, markReviewed = true),
            ).body()
            assertEquals(2, r.updated) // the hidden account's row isn't touched
            assertEquals(setOf("none"), r.previous.map { it.categorySource }.toSet())
            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = true)) }
            val cubs = matt.page("?search=cub").items.associateBy { it.date }
            assertEquals(groceries, cubs["2026-11-10"]!!.categoryId)
            assertEquals("manual", cubs["2026-11-11"]!!.categorySource)
            assertNull(cubs["2026-11-12"]!!.categoryId)
            assertTrue(cubs["2026-11-12"]!!.needsReview)
            assertNull(matt.byMerchant("Other").categoryId)

            // Someone else's filter matches only their own rows (none).
            val other = clientFor("someone")
            assertEquals(0, other.bulk(BulkTransactionUpdate(filter = TransactionFilterDto(), markReviewed = true)).body<BulkUpdateResponse>().updated)
            assertEquals("filter.month", matt.bulk(BulkTransactionUpdate(filter = TransactionFilterDto(month = "nov"))).body<ErrorResponse>().field)

            // Over the cap: 400 with a message, nothing changed.
            services.db.tx {
                update(
                    """INSERT INTO transactions (user_id, account_id, plaid_txn_id, date, merchant, amount_cents)
                       SELECT t.user_id, t.account_id, 'bulk-' || g, date '2026-10-01', 'Bulk ' || g, 100
                       FROM (SELECT user_id, account_id FROM transactions WHERE plaid_txn_id = 'o1') t, generate_series(1, 1000) g""",
                )
            }
            val tooMany = matt.bulk(BulkTransactionUpdate(filter = TransactionFilterDto(needsReview = true), markReviewed = true))
            assertEquals(HttpStatusCode.BadRequest, tooMany.status)
            assertEquals("filter", tooMany.body<ErrorResponse>().field)
            assertTrue(tooMany.body<ErrorResponse>().message.contains("1,000"))
            assertTrue(matt.byMerchant("Other").needsReview)
            // Exactly 1,000 is fine.
            assertEquals(1000, matt.bulk(BulkTransactionUpdate(filter = TransactionFilterDto(month = "2026-10"), markReviewed = true)).body<BulkUpdateResponse>().updated)
        }
    }

    @Test fun `bulk by filter with expectedCount is refused when the match count changed`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("c1", "Cub Foods", 50.0, date = "2026-11-10", primary = null),
                    txn("c2", "Cub Foods", 60.0, date = "2026-11-11", primary = null),
                    txn("o1", "Other", 10.0, date = "2026-11-12", primary = null),
                ),
            )
            matt.linkAndSync()
            val filter = TransactionFilterDto(search = "cub")

            // The client showed 3 matching; 2 match: 409, nothing changed.
            val stale = matt.bulk(BulkTransactionUpdate(filter = filter, markReviewed = true, expectedCount = 3))
            assertEquals(HttpStatusCode.Conflict, stale.status)
            val err = stale.body<ErrorResponse>()
            assertEquals("count_changed", err.code)
            assertTrue(err.message.contains("2 transactions match now, not 3"), err.message)
            assertTrue(matt.page("?search=cub").items.all { it.needsReview })

            // The count it showed: applied.
            val ok: BulkUpdateResponse = matt.bulk(BulkTransactionUpdate(filter = filter, markReviewed = true, expectedCount = 2)).body()
            assertEquals(2, ok.updated)
            assertTrue(matt.page("?search=cub").items.none { it.needsReview })

            // Only with a filter.
            val withIds = matt.bulk(BulkTransactionUpdate(ids = listOf(matt.byMerchant("Other").id), markReviewed = true, expectedCount = 1))
            assertEquals(HttpStatusCode.BadRequest, withIds.status)
            assertEquals("expectedCount", withIds.body<ErrorResponse>().field)
            assertTrue(matt.byMerchant("Other").needsReview)
        }
    }

    @Test fun `a rule-filed row carries its rule id until the category is set another way`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("k", "Kwik Trip", 30.0, date = "2026-11-18", primary = null)))
            matt.linkAndSync()
            assertNull(matt.byMerchant("Kwik Trip").ruleId)
            val gas = matt.categoryId("Gas & transit")
            val rule: com.qualityspend.shared.api.RuleWithResult = matt.post("/v1/rules") {
                setBody(RuleRequest(field = "merchant", op = "contains", value = "Kwik", categoryId = gas, applyToPast = true))
            }.body()
            val kwik = matt.byMerchant("Kwik Trip")
            assertEquals("rule", kwik.categorySource)
            assertEquals(rule.rule.id, kwik.ruleId)
            assertEquals(rule.rule.id, matt.get("/v1/transactions/${kwik.id}").body<TransactionDto>().ruleId)

            matt.patch("/v1/transactions/${kwik.id}") { setBody(TransactionUpdate(categoryId = matt.categoryId("Shopping"))) }
            assertNull(matt.byMerchant("Kwik Trip").ruleId)
        }
    }

    @Test fun `restore puts snapshots back exactly, per row, and never leaks others' rows`() {
        val plaid = FakePlaid()
        plaid.accounts = plaid.accounts + PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking")
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("h", "Holiday", 40.0, date = "2026-11-19", primary = "TRANSPORTATION", detailed = "TRANSPORTATION_GAS"),
                    txn("k", "Kwik Trip", 30.0, date = "2026-11-18", primary = null),
                    txn("t", "Target", 25.0, date = "2026-11-17", primary = null),
                    txn("x", "Hidden", 5.0, date = "2026-11-16", primary = null, account = "acc-chk"),
                ),
            )
            matt.linkAndSync()
            val gas = matt.categoryId("Gas & transit")
            val shopping = matt.categoryId("Shopping")
            val household = matt.categoryId("Household")
            val kids: LabelDto = matt.post("/v1/labels") { setBody(mapOf("name" to "Kids")) }.body()
            // Kwik Trip filed by a rule, Target by hand.
            matt.post("/v1/rules") { setBody(RuleRequest(field = "merchant", op = "contains", value = "Kwik", categoryId = gas, applyToPast = true)) }
            matt.patch("/v1/transactions/${matt.byMerchant("Target").id}") { setBody(TransactionUpdate(categoryId = shopping, labelIds = listOf(kids.id))) }
            val before = matt.page().items.associateBy { it.merchant }
            assertEquals("rule", before["Kwik Trip"]!!.categorySource)
            assertEquals("manual", before["Target"]!!.categorySource)

            val ids = listOf("Holiday", "Kwik Trip", "Target").map { before[it]!!.id }
            val bulk: BulkUpdateResponse = matt.bulk(
                BulkTransactionUpdate(ids = ids, categoryId = household, removeLabelIds = listOf(kids.id), markReviewed = true, excluded = true),
            ).body()
            assertTrue(matt.page().items.filter { it.id in ids }.all { it.categoryId == household && it.categorySource == "manual" && it.excluded })
            val kwikSnapshot = bulk.previous.first { it.id == before["Kwik Trip"]!!.id }
            assertTrue(kwikSnapshot.ruleId != null)

            // Snapshots for a hidden row, someone else's row and a made-up id ride along: skipped and counted.
            val hidden = before["Hidden"]!!
            val checking = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.name == "BCU Checking" }
            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = false)) }
            val extra = listOf(
                TransactionSnapshotDto(hidden.id, null, "none", null, excluded = true, needsReview = false, labelIds = emptyList()),
                TransactionSnapshotDto(java.util.UUID.randomUUID().toString(), null, "none", null, false, true, emptyList()),
                TransactionSnapshotDto("not-a-uuid", null, "none", null, false, true, emptyList()),
            )
            // Someone else restoring Matt's snapshots changes nothing and learns nothing beyond "skipped".
            val stranger = clientFor("someone").restore(bulk.previous)
            assertEquals(0, stranger.restored)
            assertEquals(3, stranger.skipped)
            assertTrue(stranger.items.isEmpty())
            assertEquals(household, matt.byMerchant("Target").categoryId)

            val undo = matt.restore(bulk.previous + extra)
            assertEquals(3, undo.restored)
            assertEquals(3, undo.skipped)
            assertEquals(ids.toSet(), undo.items.map { it.id }.toSet())
            val after = matt.page().items.associateBy { it.merchant }
            for (m in listOf("Holiday", "Kwik Trip", "Target")) {
                val b = before[m]!!
                val a = after[m]!!
                assertEquals(b.categoryId, a.categoryId, m)
                assertEquals(b.categorySource, a.categorySource, m)
                assertEquals(b.excluded, a.excluded, m)
                assertEquals(b.needsReview, a.needsReview, m)
                assertEquals(b.labelIds, a.labelIds, m)
            }
            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = true)) }
            assertFalse(matt.byMerchant("Hidden").excluded) // the hidden row wasn't touched

            // Manual stays manual: running all rules after Undo leaves Target alone, and the rule still owns Kwik Trip.
            matt.post("/v1/rules") { setBody(RuleRequest(field = "merchant", op = "contains", value = "Target", categoryId = household)) }
            matt.post("/v1/rules/apply")
            assertEquals(shopping, matt.byMerchant("Target").categoryId)
            assertEquals("manual", matt.byMerchant("Target").categorySource)
            assertEquals(gas, matt.byMerchant("Kwik Trip").categoryId)

            assertEquals(
                HttpStatusCode.BadRequest,
                matt.post("/v1/transactions/restore") {
                    setBody(RestoreTransactionsRequest(listOf(kwikSnapshot.copy(categorySource = "bank"))))
                }.status,
            )
        }
    }

    // ---------- Multi-select (design/multi-select/plan.md §7.1): a category skips split purchases

    /** Cub, Aldi (reviewed) and Target, which is split Household $38.20 / Kids $25.99; all in November 2026. */
    private suspend fun HttpClient.threeWithASplit(plaid: FakePlaid): Map<String, TransactionDto> {
        plaid.page(
            added = listOf(
                txn("c", "Cub", 86.42, date = "2026-11-19", primary = null),
                txn("a", "Aldi", 20.0, date = "2026-11-18", primary = null),
                txn("t", "Target", 64.19, date = "2026-11-17", primary = null),
            ),
        )
        linkAndSync()
        put("/v1/transactions/${byMerchant("Target").id}/splits") {
            setBody(SplitsRequest(listOf(SplitDto(categoryId("Household"), 3820), SplitDto(categoryId("Kids & school"), 2599))))
        }
        patch("/v1/transactions/${byMerchant("Aldi").id}") { setBody(TransactionUpdate(reviewed = true)) }
        return page().items.associateBy { it.merchant }
    }

    private suspend fun HttpClient.spent(category: String): Long =
        get("/v1/budgets/2026-11").body<BudgetMonthDto>().let { b -> categoryId(category).let { id -> b.lines.firstOrNull { it.categoryId == id }?.spentCents ?: 0 } }

    @Test fun `a bulk category skips split purchases and says how many, and counts what left Needs review`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val before = matt.threeWithASplit(plaid)
            val target = before["Target"]!!
            assertTrue(target.needsReview)
            assertEquals(2, target.splits.size)
            val groceries = matt.categoryId("Groceries")
            val household = matt.spent("Household")
            val kids = matt.spent("Kids & school")
            assertEquals(3820, household)

            val all = before.values.map { it.id }
            val r: BulkUpdateResponse = matt.bulk(BulkTransactionUpdate(ids = all, categoryId = groceries, markReviewed = true)).body()
            assertEquals(2, r.updated)
            assertEquals(setOf(before["Cub"]!!.id, before["Aldi"]!!.id), r.previous.map { it.id }.toSet())
            assertEquals(1, r.splitsKept)
            assertEquals(1, r.reviewed) // Aldi was reviewed already
            assertEquals(target, matt.byMerchant("Target")) // lines, category, source and review state
            assertEquals(household, matt.spent("Household"))
            assertEquals(kids, matt.spent("Kids & school"))
            assertEquals(8642 + 2000, matt.spent("Groceries"))

            // Only split purchases: nothing to do, nothing to undo.
            val only: BulkUpdateResponse = matt.bulk(BulkTransactionUpdate(ids = listOf(target.id), categoryId = groceries, markReviewed = true)).body()
            assertEquals(BulkUpdateResponse(updated = 0, previous = emptyList(), splitsKept = 1, reviewed = 0), only)
            assertEquals(target, matt.byMerchant("Target"))

            // Without a category, reviewing reaches it as before.
            val reviewed: BulkUpdateResponse = matt.bulk(BulkTransactionUpdate(ids = all, markReviewed = true)).body()
            assertEquals(3, reviewed.updated)
            assertEquals(3, reviewed.previous.size)
            assertEquals(0, reviewed.splitsKept)
            assertEquals(1, reviewed.reviewed)
            assertFalse(matt.byMerchant("Target").needsReview)
            // Back to Needs review isn't "reviewed".
            assertEquals(0, matt.bulk(BulkTransactionUpdate(ids = all, reviewed = false)).body<BulkUpdateResponse>().reviewed)
        }
    }

    @Test fun `in a mixed bulk request labels and excluded reach split purchases, category and review don't, and restore puts all back`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val before = matt.threeWithASplit(plaid)
            val groceries = matt.categoryId("Groceries")
            val trip: LabelDto = matt.post("/v1/labels") { setBody(mapOf("name" to "Trip")) }.body()
            val r: BulkUpdateResponse = matt.bulk(
                BulkTransactionUpdate(ids = before.values.map { it.id }, categoryId = groceries, addLabelIds = listOf(trip.id), excluded = true, reviewed = true),
            ).body()
            assertEquals(3, r.updated)
            assertEquals(before.values.map { it.id }.toSet(), r.previous.map { it.id }.toSet())
            assertEquals(1, r.splitsKept)
            assertEquals(1, r.reviewed)

            val after = matt.page().items.associateBy { it.merchant }
            assertEquals(before["Target"]!!.copy(labelIds = listOf(trip.id), excluded = true), after["Target"])
            for (m in listOf("Cub", "Aldi")) {
                assertEquals(groceries, after[m]!!.categoryId, m)
                assertEquals(listOf(trip.id), after[m]!!.labelIds, m)
                assertTrue(after[m]!!.excluded && !after[m]!!.needsReview, m)
            }
            assertEquals(3, matt.restore(r.previous).restored)
            assertEquals(before, matt.page().items.associateBy { it.merchant })
        }
    }

    @Test fun `expectedCount counts split purchases, the number the list showed`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            matt.threeWithASplit(plaid)
            val req = BulkTransactionUpdate(filter = TransactionFilterDto(month = "2026-11"), categoryId = matt.categoryId("Groceries"), markReviewed = true)
            assertEquals(HttpStatusCode.Conflict, matt.bulk(req.copy(expectedCount = 2)).status)
            val r: BulkUpdateResponse = matt.bulk(req.copy(expectedCount = 3)).body()
            assertEquals(2, r.updated)
            assertEquals(1, r.splitsKept)
        }
    }

    // ---------- Gap 11: the review queue is needsReview=true, newest first, up to 200 a page

    @Test fun `needsReview=true is the app's review queue order and allows limit=200`() {
        val plaid = FakePlaid()
        apiTest(plaid) { services ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("seed", "Seed", 1.0, date = "2026-11-28", primary = null)))
            matt.linkAndSync()
            // 205 more on two dates, so many rows tie on date and the id decides.
            services.db.tx {
                update(
                    """INSERT INTO transactions (user_id, account_id, plaid_txn_id, date, merchant, amount_cents)
                       SELECT t.user_id, t.account_id, 'q-' || g, CASE WHEN g % 2 = 0 THEN date '2026-11-27' ELSE date '2026-11-26' END, 'Q ' || g, g
                       FROM (SELECT user_id, account_id FROM transactions WHERE plaid_txn_id = 'seed') t, generate_series(1, 205) g""",
                )
            }
            val first = matt.page("?needsReview=true&limit=200")
            assertEquals(200, first.items.size)
            val second = matt.page("?needsReview=true&limit=200&cursor=${first.nextCursor}")
            assertEquals(6, second.items.size)
            assertNull(second.nextCursor)
            // Android's queue order (shared transactionOrder): date desc, then id desc as text.
            val all: List<TransactionDto> = first.items + second.items
            assertEquals(all.sortedWith(compareByDescending<TransactionDto> { it.date }.thenByDescending { it.id }), all)
            assertEquals(206, all.map { it.id }.toSet().size)
            // Bigger pages are capped at 200, not refused.
            assertEquals(200, matt.page("?needsReview=true&limit=500").items.size)
        }
    }
}
