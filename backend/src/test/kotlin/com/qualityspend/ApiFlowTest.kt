package com.qualityspend

import com.qualityspend.shared.api.TransactionSummaryDto
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.shared.api.LinkedAccountDto
import kotlin.test.assertNotEquals
import com.qualityspend.auth.AuthUser
import com.qualityspend.shared.api.DevResetRequest
import com.qualityspend.shared.api.DevResetResult
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidBalances
import com.qualityspend.plaid.PlaidException
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.LinkTokenResponse
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.SplitsRequest
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiFlowTest {

    private suspend fun HttpClient.categories(): List<CategoryDto> = get("/v1/categories").body()
    private suspend fun HttpClient.categoryId(name: String) = categories().first { it.name == name }.id
    private suspend fun HttpClient.txns(query: String = ""): List<TransactionDto> =
        get("/v1/transactions$query").body<TransactionPage>().items
    private suspend fun HttpClient.byMerchant(m: String) = txns().first { it.merchant == m }
    private suspend fun HttpResponse.error(): ErrorResponse = body()

    /** Signs in, links BCU, and runs one sync containing [plaid]'s queued page. */
    private suspend fun HttpClient.linkAndSync(): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return item
    }

    @Test fun `first sign-in creates the account with starter categories`() = apiTest { _ ->
        val matt = clientFor("matt")
        val me: MeResponse = matt.get("/v1/me").body()
        assertEquals("matt@example.dev", me.email)
        assertEquals(
            listOf("Groceries", "Dining out", "Gas & transit", "Household", "Kids & school", "Entertainment", "Shopping"),
            matt.categories().map { it.name },
        )
    }

    @Test fun `requests need a sign-in and a device id`() = apiTest { _ ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/v1/me").status)
        val forged = client.get("/v1/me") {
            header("Authorization", "Bearer eyJhbGciOiJSUzI1NiIsImtpZCI6Im5vcGUifQ.eyJzdWIiOiJ4In0.c2ln")
            header("X-Device-Id", "matt-phone-0001")
        }
        assertEquals(HttpStatusCode.Unauthorized, forged.status)
        val noDevice = client.get("/v1/me") { header("Authorization", "Bearer dev-matt") }
        assertEquals(HttpStatusCode.BadRequest, noDevice.status)
        assertTrue(noDevice.bodyAsText().contains("missing_device"))
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
    }

    @Test fun `link once and every device sees the same transactions`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val phone = clientFor("matt", "matt-phone-0001")
            val web = clientFor("matt", "matt-chrome-0001")

            val link: LinkTokenResponse = phone.post("/v1/plaid/link-token") { setBody(LinkTokenRequest()) }.body()
            assertTrue(link.linkToken.startsWith("link-sandbox"))
            assertEquals(listOf("transactions"), plaid.linkRequests.last().products)
            assertEquals("https://example.test/webhooks/plaid", plaid.linkRequests.last().webhook)

            plaid.page(added = listOf(txn("t1", "Costco", 212.63, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES")))
            val item = phone.linkAndSync()
            assertEquals("connected", item.status)
            assertEquals("4417", item.accounts.single().mask)

            // The website never linked anything, yet sees the same data.
            val seenOnWeb = web.txns().single()
            assertEquals("Costco", seenOnWeb.merchant)
            assertEquals(21263, seenOnWeb.amountCents)
            assertEquals(web.categoryId("Groceries"), seenOnWeb.categoryId)
            assertEquals("plaid", seenOnWeb.categorySource)
            assertTrue(seenOnWeb.needsReview)

            val items: List<ConnectionDto> = web.get("/v1/connections").body()
            assertFalse(items.single().historyPending)
        }
    }

    @Test fun `linking the same bank login again is refused and the new Plaid item removed`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }
            // A new Link session for the same login: new Plaid ids, same card.
            val again = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub2", institutionName = "BCU")) }
            assertEquals(HttpStatusCode.Conflict, again.status)
            assertEquals("already_linked", again.body<ErrorResponse>().code)
            assertEquals(listOf("access-sandbox-pub2"), plaid.removedTokens)
            assertEquals(1, matt.get("/v1/connections").body<List<ConnectionDto>>().size)

            // With Link's account details the same login is refused before the token is exchanged (no Plaid item used).
            val picked = listOf(LinkedAccountDto("4417", "credit", "credit card"))
            val early = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub5", "ins_bcu", "BCU", picked)) }
            assertEquals("already_linked", early.body<ErrorResponse>().code)
            assertEquals(listOf("access-sandbox-pub2"), plaid.removedTokens) // nothing exchanged, so nothing to remove
            assertEquals(1, matt.get("/v1/connections").body<List<ConnectionDto>>().size)

            // Another login at the same bank with different accounts links fine, and so does someone else's.
            plaid.accounts = listOf(PlaidAccount("acc-2", "Joint checking", null, "0042", "depository", "checking"))
            assertEquals(HttpStatusCode.Created, matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub3")) }.status)
            plaid.accounts = listOf(PlaidAccount("acc-3", "BCU Visa Signature", null, "4417", "credit", "credit card"))
            assertEquals(HttpStatusCode.Created, clientFor("ana").post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub4")) }.status)
        }
    }

    @Test fun `the access token is stored encrypted`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            clientFor("matt").post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1")) }
            val stored = s.db.tx { one("SELECT access_token_enc FROM plaid_items") { it.getBytes(1) } }!!
            assertFalse(String(stored, Charsets.ISO_8859_1).contains("access-sandbox"))
        }
    }

    @Test fun `card payments are excluded and unknown spending is uncategorized`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("pay", "BCU Payment", -500.0, primary = "LOAN_PAYMENTS", detailed = "LOAN_PAYMENTS_CREDIT_CARD_PAYMENT"),
                    txn("amz", "Amazon", 34.99, primary = null),
                ),
            )
            matt.linkAndSync()
            val pay = matt.byMerchant("BCU Payment")
            assertTrue(pay.excluded)
            assertFalse(pay.needsReview)
            val amazon = matt.byMerchant("Amazon")
            assertNull(amazon.categoryId)
            assertEquals("none", amazon.categorySource)
            assertEquals(listOf("Amazon"), matt.txns("?category=uncategorized").map { it.merchant })
            // The card payment is counted in the total's list but not added to it.
            val sum: TransactionSummaryDto = matt.get("/v1/transactions/summary").body()
            assertEquals(TransactionSummaryDto(count = 2, totalCents = 3499, excludedCount = 1), sum)
        }
    }

    @Test fun `rules beat Plaid, and manual choices survive pending to posted`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            val kids: LabelDto = matt.post("/v1/labels") { setBody(buildJsonObject { put("name", "Kids") }) }.body()
            val kidsSchool = matt.categoryId("Kids & school")
            matt.post("/v1/rules") {
                setBody(
                    buildJsonObject {
                        put("field", "merchant"); put("op", "is"); put("value", "Wayzata Public Schools")
                        put("categoryId", kidsSchool)
                        putJsonArray("labelIds") { add(kids.id) }
                    },
                )
            }.also { assertEquals(HttpStatusCode.Created, it.status) }

            plaid.page(
                added = listOf(
                    txn("school", "Wayzata Public Schools", 55.0, primary = "GENERAL_SERVICES", detailed = "GENERAL_SERVICES_OTHER"),
                    txn("chip-p", "Chipotle", 23.85, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD", pending = true),
                ),
            )
            matt.linkAndSync()
            val school = matt.byMerchant("Wayzata Public Schools")
            assertEquals(kidsSchool, school.categoryId)
            assertEquals("rule", school.categorySource)
            assertEquals(listOf(kids.id), school.labelIds)
            assertFalse(school.needsReview) // a rule filed it: no review needed
            assertTrue(matt.byMerchant("Chipotle").needsReview) // Plaid's guess still asks

            // Matt moves the pending Chipotle charge to Household by hand and marks it reviewed…
            val chip = matt.byMerchant("Chipotle")
            assertTrue(chip.pending)
            val household = matt.categoryId("Household")
            matt.patch("/v1/transactions/${chip.id}") {
                setBody(TransactionUpdate(categoryId = household, reviewed = true, note = "team lunch"))
            }

            // …then it posts: Plaid adds the posted version and removes the pending one.
            plaid.page(
                added = listOf(txn("chip", "Chipotle", 23.85, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD", pendingId = "chip-p")),
                removed = listOf("chip-p"),
            )
            val item: List<ConnectionDto> = matt.get("/v1/connections").body()
            val result: SyncResultDto = matt.post("/v1/connections/${item.single().id}/sync").body()
            assertEquals(1, result.added)

            val posted = matt.txns().filter { it.merchant == "Chipotle" }.single()
            assertFalse(posted.pending)
            assertEquals(household, posted.categoryId)
            assertEquals("manual", posted.categorySource)
            assertFalse(posted.needsReview)
            assertEquals("team lunch", posted.note)
            // The posted row keeps the pending amount it replaced (V20 breadcrumb); a never-pending row has none.
            val pendingAmounts = s.db.tx {
                query("SELECT merchant, pending_amount_cents FROM transactions WHERE merchant IN ('Chipotle', 'Wayzata Public Schools')") {
                    it.getString("merchant") to it.getObject("pending_amount_cents")
                }.toMap()
            }
            assertEquals(mapOf("Chipotle" to 2385L, "Wayzata Public Schools" to null), pendingAmounts)
        }
    }

    @Test fun `apply to past recategorizes but never overrides a manual choice`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("h1", "Holiday Station", 41.07, primary = "GENERAL_MERCHANDISE"),
                    txn("h2", "Holiday Station", 38.00, primary = "GENERAL_MERCHANDISE", date = "2026-11-10"),
                ),
            )
            matt.linkAndSync()
            val manual = matt.txns().first { it.amountCents == 3800L }
            val entertainment = matt.categoryId("Entertainment")
            matt.patch("/v1/transactions/${manual.id}") { setBody(TransactionUpdate(categoryId = entertainment)) }

            val gas = matt.categoryId("Gas & transit")
            val created: JsonObject = matt.post("/v1/rules") {
                setBody(
                    buildJsonObject {
                        put("field", "merchant"); put("op", "contains"); put("value", "Holiday")
                        put("categoryId", gas); put("applyToPast", true)
                    },
                )
            }.body()
            assertEquals(1, created["applied"]!!.jsonObject["updated"]!!.jsonPrimitive.int)

            val after = matt.txns()
            assertEquals(gas, after.first { it.amountCents == 4107L }.categoryId)
            assertEquals(entertainment, after.first { it.amountCents == 3800L }.categoryId)
            assertFalse(after.first { it.amountCents == 4107L }.needsReview) // filed by the rule, so reviewed
            assertTrue(after.first { it.amountCents == 3800L }.needsReview) // hand-picked, not yet reviewed
        }
    }

    @Test fun `run all rules files matching transactions and clears their review`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("h1", "Holiday Station", 41.07, primary = "GENERAL_MERCHANDISE"),
                    txn("c1", "Chipotle", 12.50, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                ),
            )
            matt.linkAndSync()
            val gas = matt.categoryId("Gas & transit")
            matt.post("/v1/rules") {
                setBody(buildJsonObject { put("field", "merchant"); put("op", "contains"); put("value", "Holiday"); put("categoryId", gas) })
            }
            assertTrue(matt.byMerchant("Holiday Station").needsReview) // not applied yet

            val result: JsonObject = matt.post("/v1/rules/apply").body()
            assertEquals(1, result["matched"]!!.jsonPrimitive.int)
            assertEquals(1, result["updated"]!!.jsonPrimitive.int)
            val holiday = matt.byMerchant("Holiday Station")
            assertEquals(gas, holiday.categoryId)
            assertFalse(holiday.needsReview)
            assertTrue(matt.byMerchant("Chipotle").needsReview)
        }
    }

    @Test fun `splits must add up and drive the budget`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("tgt", "Target", 64.19, date = "2026-11-26", primary = "GENERAL_MERCHANDISE")))
            matt.linkAndSync()
            val target = matt.byMerchant("Target")
            val household = matt.categoryId("Household")
            val kids = matt.categoryId("Kids & school")

            val bad = matt.put("/v1/transactions/${target.id}/splits") {
                setBody(SplitsRequest(listOf(SplitDto(household, 3820), SplitDto(kids, 2500))))
            }
            assertEquals(HttpStatusCode.BadRequest, bad.status)
            assertEquals("split_mismatch", bad.error().code)

            val ok: TransactionDto = matt.put("/v1/transactions/${target.id}/splits") {
                setBody(SplitsRequest(listOf(SplitDto(household, 3820), SplitDto(kids, 2599))))
            }.body()
            assertEquals(2, ok.splits.size)

            val budget: BudgetMonthDto = matt.get("/v1/budgets/2026-11").body()
            assertEquals(3820, budget.lines.first { it.categoryName == "Household" }.spentCents)
            assertEquals(2599, budget.lines.first { it.categoryName == "Kids & school" }.spentCents)
            assertEquals(0, budget.lines.first { it.categoryName == "Shopping" }.spentCents)
            assertEquals(6419, budget.totalSpentCents)
        }
    }

    @Test fun `chart colors go to the most spending over the last 12 months, the same in every month`() {
        val plaid = FakePlaid()
        apiTest(plaid, TestClock()) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("g-oct", "Cub Foods", 850.00, date = "2026-10-15", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES"),
                    txn("g-nov", "Costco", 742.18, date = "2026-11-25", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES"),
                    txn("d-nov", "Chipotle", 389.40, date = "2026-11-27", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    // More than 12 months back: doesn't count toward colors.
                    txn("s-old", "Target", 5000.00, date = "2025-10-01", primary = "GENERAL_MERCHANDISE", detailed = "GENERAL_MERCHANDISE_SUPERSTORES"),
                ),
            )
            matt.linkAndSync()
            fun BudgetMonthDto.slot(name: String) = lines.first { it.categoryName == name }.colorSlot
            val nov: BudgetMonthDto = matt.get("/v1/budgets/2026-11").body()
            val oct: BudgetMonthDto = matt.get("/v1/budgets/2026-10").body()
            for (m in listOf(nov, oct)) {
                assertEquals(0, m.slot("Groceries"))
                assertEquals(1, m.slot("Dining out"))
            }
            assertEquals(null, nov.lines.firstOrNull { it.spentCents == 0L && it.categoryName != "Groceries" && it.categoryName != "Dining out" }?.colorSlot)
        }
    }

    @Test fun `budgets show remaining, over budget and rollover`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            val dining = matt.categoryId("Dining out")
            matt.patch("/v1/categories/$dining") { setBody(buildJsonObject { put("monthlyBudgetCents", 35000) }) }
            val groceries = matt.categoryId("Groceries")
            matt.patch("/v1/categories/$groceries") {
                setBody(buildJsonObject { put("monthlyBudgetCents", 90000); put("rollover", true) })
            }
            // Pretend the categories have existed since October so rollover has a month to look back on.
            s.db.tx { update("UPDATE categories SET created_at = '2026-10-01'") }

            plaid.page(
                added = listOf(
                    txn("d1", "Chipotle", 389.40, date = "2026-11-27", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    txn("g-oct", "Cub Foods", 850.00, date = "2026-10-15", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES"),
                    txn("g-nov", "Costco", 742.18, date = "2026-11-25", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES"),
                ),
            )
            matt.linkAndSync()

            val nov: BudgetMonthDto = matt.get("/v1/budgets/2026-11").body()
            val d = nov.lines.first { it.categoryName == "Dining out" }
            assertEquals(-3940, d.remainingCents) // over by $39.40
            val g = nov.lines.first { it.categoryName == "Groceries" }
            assertEquals(5000, g.carryInCents) // $50 left in October carries in
            assertEquals(90000 + 5000 - 74218L, g.remainingCents)
            assertNull(nov.lines.first { it.categoryName == "Shopping" }.budgetCents)

            // A one-month override.
            val updated: BudgetMonthDto = matt.put("/v1/budgets/2026-11/$dining") { setBody(buildJsonObject { put("amountCents", 40000) }) }.body()
            assertEquals(1060, updated.lines.first { it.categoryName == "Dining out" }.remainingCents)
        }
    }

    @Test fun `create, rename, reorder and merge categories`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val created = matt.post("/v1/categories") {
                setBody(buildJsonObject { put("name", "Kids activities"); put("monthlyBudgetCents", 15000) })
            }
            assertEquals(HttpStatusCode.Created, created.status)
            val activities: CategoryDto = created.body()
            assertEquals(7, activities.position)

            val dup = matt.post("/v1/categories") { setBody(buildJsonObject { put("name", "kids ACTIVITIES") }) }
            assertEquals(HttpStatusCode.Conflict, dup.status)
            assertEquals("duplicate_name", dup.error().code)
            val reserved = matt.post("/v1/categories") { setBody(buildJsonObject { put("name", "Uncategorized") }) }
            assertEquals(HttpStatusCode.BadRequest, reserved.status)

            plaid.page(added = listOf(txn("amc", "AMC Theatres", 48.0, primary = "ENTERTAINMENT", detailed = "ENTERTAINMENT_TV_AND_MOVIES")))
            matt.linkAndSync()
            val entertainment = matt.categoryId("Entertainment")
            matt.patch("/v1/categories/$entertainment") { setBody(buildJsonObject { put("monthlyBudgetCents", 15000) }) }
            matt.put("/v1/budgets/2027-01/$entertainment") { setBody(buildJsonObject { put("amountCents", 5000) }) }

            assertEquals(
                HttpStatusCode.NoContent,
                matt.post("/v1/categories/$entertainment/merge") { setBody(buildJsonObject { put("intoCategoryId", activities.id) }) }.status,
            )
            val after = matt.categories()
            assertFalse(after.any { it.name == "Entertainment" })
            assertEquals(30000, after.first { it.name == "Kids activities" }.monthlyBudgetCents)
            // The source's month override is kept: that month is 15000 (target) + 5000 (source's override).
            suspend fun mergedBudget(month: String) =
                matt.get("/v1/budgets/$month").body<BudgetMonthDto>().lines.first { it.categoryName == "Kids activities" }.budgetCents
            assertEquals(20000, mergedBudget("2027-01"))
            assertEquals(30000, mergedBudget("2027-02"))
            assertEquals(activities.id, matt.byMerchant("AMC Theatres").categoryId)

            // Reorder needs every category exactly once.
            val ids = after.map { it.id }.reversed()
            val reorder = matt.post("/v1/categories/reorder") { setBody(buildJsonObject { putJsonArray("ids") { ids.forEach { add(it) } } }) }
            assertEquals(HttpStatusCode.NoContent, reorder.status)
            assertEquals(ids, matt.categories().map { it.id })

            // Archive hides it from the default list but keeps it on its transactions.
            matt.patch("/v1/categories/${activities.id}") { setBody(buildJsonObject { put("archived", true) }) }
            assertFalse(matt.categories().any { it.id == activities.id })
            assertEquals(activities.id, matt.byMerchant("AMC Theatres").categoryId)

            // With one archived: the active ids alone are refused (clients append the archived ones, archived last).
            val active = matt.categories().map { it.id }.reversed()
            suspend fun reorderTo(list: List<String>) =
                matt.post("/v1/categories/reorder") { setBody(buildJsonObject { putJsonArray("ids") { list.forEach { add(it) } } }) }.status
            assertEquals(HttpStatusCode.BadRequest, reorderTo(active))
            assertEquals(HttpStatusCode.NoContent, reorderTo(active + activities.id))
            assertEquals(active, matt.categories().map { it.id })
            val withArchived: List<CategoryDto> = matt.get("/v1/categories?includeArchived=true").body()
            assertEquals(active + activities.id, withArchived.sortedBy { it.position }.map { it.id })
        }
    }

    @Test fun `people can't see each other's data`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val other = clientFor("someone")
            plaid.page(added = listOf(txn("t1", "Costco", 212.63)))
            matt.linkAndSync()
            val mine = matt.txns().single()

            assertTrue(other.txns().isEmpty())
            assertEquals(HttpStatusCode.NotFound, other.get("/v1/transactions/${mine.id}").status)
            assertEquals(HttpStatusCode.NotFound, other.patch("/v1/transactions/${mine.id}") { setBody(TransactionUpdate(reviewed = true)) }.status)
            val items: List<ConnectionDto> = matt.get("/v1/connections").body()
            assertEquals(HttpStatusCode.NotFound, other.post("/v1/connections/${items.single().id}/sync").status)
            assertEquals(HttpStatusCode.BadRequest, other.patch("/v1/transactions/${mine.id}x") { setBody(TransactionUpdate()) }.status)
        }
    }

    @Test fun `signing out one device leaves the others signed in`() = apiTest { _ ->
        val phone = clientFor("matt", "matt-phone-0001")
        val web = clientFor("matt", "matt-chrome-0001")
        phone.get("/v1/me"); web.get("/v1/me")

        val devices: List<DeviceDto> = web.get("/v1/devices").body()
        assertEquals(2, devices.size)
        val phoneDevice = devices.first { !it.current }
        assertEquals(HttpStatusCode.NoContent, web.delete("/v1/devices/${phoneDevice.id}").status)

        val refused = phone.get("/v1/me")
        assertEquals(HttpStatusCode.Unauthorized, refused.status)
        assertEquals("device_signed_out", refused.error().code)
        assertEquals(HttpStatusCode.OK, web.get("/v1/me").status)
    }

    @Test fun `needs re-auth from a webhook or a failed sync, fixed from any device`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val phone = clientFor("matt", "matt-phone-0001")
            val web = clientFor("matt", "matt-chrome-0001")
            val item = phone.linkAndSync()

            client.post("/webhooks/plaid") {
                setBody("""{"webhook_type":"ITEM","webhook_code":"ERROR","item_id":"item-pub1","error":{"error_code":"ITEM_LOGIN_REQUIRED"}}""")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }
            // Oversized bodies are refused before anything else happens.
            client.post("/webhooks/plaid") { setBody("x".repeat(70_000)) }.also { assertEquals(HttpStatusCode.PayloadTooLarge, it.status) }
            assertEquals("needs_reauth", web.get("/v1/connections").body<List<ConnectionDto>>().single().status)

            // The website opens Link in update mode with the same item — no new public token needed.
            web.post("/v1/plaid/link-token") { setBody(LinkTokenRequest(itemId = item.id)) }
            assertNull(plaid.linkRequests.last().products)
            assertNotNull(plaid.linkRequests.last().accessToken)
            val fixed: ConnectionDto = web.post("/v1/connections/${item.id}/reauth-complete").body()
            assertEquals("connected", fixed.status)

            plaid.syncError = PlaidException(400, "ITEM_ERROR", "ITEM_LOGIN_REQUIRED", "login required")
            val failed = phone.post("/v1/connections/${item.id}/sync")
            assertEquals(HttpStatusCode.Conflict, failed.status)
            assertEquals("needs_reauth", failed.error().code)
        }
    }

    @Test fun `history is ready when the last sync page says so, even with nothing added`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1")) }.body()
            assertTrue(item.historyPending)
            // An earlier page's status doesn't count: only the last page's.
            plaid.page(cursor = "c1", hasMore = true, status = "HISTORICAL_UPDATE_COMPLETE")
            plaid.page(cursor = "c2", status = "INITIAL_UPDATE_COMPLETE")
            matt.post("/v1/connections/${item.id}/sync")
            assertTrue(matt.get("/v1/connections").body<List<ConnectionDto>>().single().historyPending)
            plaid.page(cursor = "c3", status = "HISTORICAL_UPDATE_COMPLETE")
            matt.post("/v1/connections/${item.id}/sync")
            assertFalse(matt.get("/v1/connections").body<List<ConnectionDto>>().single().historyPending)
        }
    }

    @Test fun `a bank with only investment accounts never waits for history`() {
        val plaid = FakePlaid()
        plaid.accounts = listOf(
            PlaidAccount("acc-529-a", "529 College Savings A", null, "0001", "investment", "529"),
            PlaidAccount("acc-529-b", "529 College Savings B", null, "0002", "investment", "529"),
        )
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1")) }.body()
            assertFalse(item.historyPending)
            // A checking account showing up on the same login brings the wait back until its history arrives.
            plaid.accounts += PlaidAccount("acc-chk", "Checking", null, "0003", "depository", "checking")
            matt.post("/v1/connections/${item.id}/sync")
            assertTrue(matt.get("/v1/connections").body<List<ConnectionDto>>().single().historyPending)
        }
    }

    @Test fun `history-ready webhook and unlinking`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1")) }.body()
            assertTrue(item.historyPending)
            client.post("/webhooks/plaid") {
                setBody("""{"webhook_type":"TRANSACTIONS","webhook_code":"SYNC_UPDATES_AVAILABLE","item_id":"item-pub1","historical_update_complete":true}""")
            }
            assertFalse(matt.get("/v1/connections").body<List<ConnectionDto>>().single().historyPending)

            assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/connections/${item.id}").status)
            assertEquals(listOf("access-sandbox-pub1"), plaid.removedTokens)
            assertTrue(matt.get("/v1/connections").body<List<ConnectionDto>>().isEmpty())
        }
    }

    @Test fun `delete account removes everything and a new sign-in starts fresh`() {
        val plaid = FakePlaid()
        apiTest(plaid) { services ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("amc", "AMC Theatres", 48.0)))
            matt.linkAndSync()
            matt.post("/v1/labels") { setBody(buildJsonObject { put("name", "Trip") }) }
            val firstMe: MeResponse = matt.get("/v1/me").body()

            assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/me").status)
            assertEquals(listOf("access-sandbox-pub1"), plaid.removedTokens)

            // Dev users get no deleted-account marker: the next call is a brand-new, empty account.
            val again: MeResponse = matt.get("/v1/me").body()
            assertNotEquals(firstMe.userId, again.userId)
            assertTrue(matt.get("/v1/connections").body<List<ConnectionDto>>().isEmpty())
            assertTrue(matt.get("/v1/labels").body<List<LabelDto>>().isEmpty())
            assertTrue(matt.categories().isNotEmpty()) // starter categories again

            // A Firebase account is remembered: a token from before the delete is refused, a newer sign-in isn't.
            val deletedAt = java.time.Instant.now()
            val user = AuthUser("fb-uid-1", "a@example.com", "A", authTime = deletedAt.minusSeconds(3600))
            services.accountDeletion.delete(services.users.upsert(user), user)
            assertTrue(services.users.deletedSinceSignIn(user))
            assertFalse(services.users.deletedSinceSignIn(user.copy(authTime = java.time.Instant.now().plusSeconds(5))))
        }
    }

    @Test fun `delete account removes the Firebase sign-in record last, and a failure there still deletes the account`() {
        TestDb.reset()
        val removed = mutableListOf<String>()
        var fail = false
        val firebase = com.qualityspend.cloud.AuthUsers { uid ->
            // The record goes only once our rows are gone.
            val rows = TestDb.db.txBlocking { one("SELECT count(*) FROM users WHERE firebase_uid = ?", uid) { it.getInt(1) }!! }
            assertEquals(0, rows)
            if (fail) error("Identity Toolkit answered 403") else removed += uid
        }
        val services = com.qualityspend.support.testServices(FakePlaid(), authUsers = firebase)
        kotlinx.coroutines.runBlocking {
            val a = AuthUser("fb-uid-a", "a@example.com", "A", authTime = java.time.Instant.now())
            services.accountDeletion.delete(services.users.upsert(a), a)
            assertEquals(listOf("fb-uid-a"), removed)

            // Dev users have no Firebase record to remove.
            val dev = AuthUser("dev-sam", null, "Sam", authTime = null, isDevUser = true)
            services.accountDeletion.delete(services.users.upsert(dev), dev)
            assertEquals(listOf("fb-uid-a"), removed)

            // Firebase refusing is logged, not returned: the account is gone and its old tokens are still refused.
            fail = true
            val b = AuthUser("fb-uid-b", "b@example.com", "B", authTime = java.time.Instant.now().minusSeconds(60))
            services.accountDeletion.delete(services.users.upsert(b), b)
            assertEquals(0, TestDb.db.txBlocking { one("SELECT count(*) FROM users WHERE firebase_uid = 'fb-uid-b'") { it.getInt(1) }!! })
            assertTrue(services.users.deletedSinceSignIn(b))
        }
    }

    @Test fun `review queue, bulk actions and paging`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = (1..5).map { txn("t$it", "Store $it", it.toDouble(), date = "2026-11-0$it") })
            matt.linkAndSync()

            val first: TransactionPage = matt.get("/v1/transactions?limit=2").body()
            assertEquals(listOf("Store 5", "Store 4"), first.items.map { it.merchant })
            val second: TransactionPage = matt.get("/v1/transactions?limit=2&cursor=${first.nextCursor}").body()
            assertEquals(listOf("Store 3", "Store 2"), second.items.map { it.merchant })

            val ids = first.items.map { it.id }
            val shopping = matt.categoryId("Shopping")
            matt.post("/v1/transactions/bulk") {
                setBody(buildJsonObject { putJsonArray("ids") { ids.forEach { add(it) } }; put("categoryId", shopping); put("markReviewed", true) })
            }
            assertEquals(3, matt.txns("?needsReview=true").size)
            assertEquals(listOf("Store 3"), matt.txns("?search=store%203").map { it.merchant })

            // Search also matches label names and notes (what the search field says).
            val springBreak: LabelDto = matt.post("/v1/labels") { setBody(buildJsonObject { put("name", "Spring Break") }) }.body()
            val store1 = matt.byMerchant("Store 1")
            matt.patch("/v1/transactions/${store1.id}") { setBody(TransactionUpdate(labelIds = listOf(springBreak.id))) }
            matt.patch("/v1/transactions/${matt.byMerchant("Store 2").id}") { setBody(TransactionUpdate(note = "sunscreen for the trip")) }
            assertEquals(listOf("Store 1"), matt.txns("?search=spring").map { it.merchant })
            assertEquals(listOf("Store 2"), matt.txns("?search=SUNSCREEN").map { it.merchant })

            // Inclusive date range; either end can be open.
            assertEquals(listOf("Store 4", "Store 3", "Store 2"), matt.txns("?from=2026-11-02&to=2026-11-04").map { it.merchant })
            assertEquals(listOf("Store 5"), matt.txns("?from=2026-11-05").map { it.merchant })
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?from=nov").status)

            // Totals over every match (not one page), with the same filters.
            val sum: TransactionSummaryDto = matt.get("/v1/transactions/summary?from=2026-11-02&to=2026-11-04").body()
            assertEquals(TransactionSummaryDto(count = 3, totalCents = 200 + 300 + 400, excludedCount = 0), sum)
            val narrowed: TransactionSummaryDto = matt.get("/v1/transactions/summary?from=2026-11-01&to=2026-11-05&search=store%203").body()
            assertEquals(1, narrowed.count)
            assertEquals(300L, narrowed.totalCents)
        }
    }

    @Test fun `overview returns budgets, the review queue and connections in one call`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("chip", "Chipotle", 23.85, date = "2026-11-27", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    txn("amz", "Amazon", 34.99, date = "2026-11-24", primary = null),
                    txn("pay", "BCU Payment", -500.0, date = "2026-11-20", primary = "LOAN_PAYMENTS", detailed = "LOAN_PAYMENTS_CREDIT_CARD_PAYMENT"),
                    txn("oct", "Costco", 99.0, date = "2026-10-30", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES"),
                ),
            )
            matt.linkAndSync()
            val costco = matt.byMerchant("Costco")
            matt.patch("/v1/transactions/${costco.id}") { setBody(TransactionUpdate(reviewed = true)) }

            val o: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertEquals("2026-11", o.month)
            assertEquals(2, o.needsReviewCount) // Chipotle, Amazon; Costco was reviewed, the card payment never needs review
            assertEquals(0, o.needsReviewElsewhereCount) // every account counts in Overview
            assertEquals(1, o.uncategorizedCount) // Amazon; the excluded card payment doesn't count
            assertEquals(listOf("Chipotle", "Amazon"), o.reviewPreview.map { it.merchant })
            assertEquals(3499, o.budget.uncategorizedCents)
            assertEquals(2385 + 3499L, o.budget.totalSpentCents)
            assertEquals("connected", o.connections.single().status)

            val bad = matt.get("/v1/overview?month=nov")
            assertEquals(HttpStatusCode.BadRequest, bad.status)
        }
    }

    @Test fun `account balances come from Plaid and refresh on every sync`() {
        val plaid = FakePlaid()
        plaid.accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card", PlaidBalances(412.38, 4587.62, 5000.0)),
            PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking", PlaidBalances(2184.07, 2134.07, null)),
        )
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            matt.linkAndSync()
            suspend fun accounts() = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.associateBy { it.name }
            val card = accounts().getValue("BCU Visa Signature")
            assertEquals(41238L, card.balanceCents)
            assertEquals(458762L, card.availableCents)
            assertEquals(500000L, card.creditLimitCents)
            assertTrue(card.balanceUpdatedAt != null)
            assertEquals(218407L, accounts().getValue("BCU Checking").balanceCents)
            assertEquals(null, accounts().getValue("BCU Checking").creditLimitCents)

            // A sync with no new transactions still refreshes balances, and keeps "Show in QualitySpend".
            matt.patch("/v1/accounts/${card.id}") { setBody(AccountUpdate(shown = false)) }
            plaid.accounts = plaid.accounts.map {
                if (it.accountId == "acc-bcu") it.copy(balances = PlaidBalances(500.0, null, 5000.0)) else it
            }
            matt.post("/v1/connections/${matt.get("/v1/connections").body<List<ConnectionDto>>().single().id}/sync")
            val after = accounts().getValue("BCU Visa Signature")
            assertEquals(50000L, after.balanceCents)
            assertEquals(null, after.availableCents)
            assertFalse(after.shown)
        }
    }

    @Test fun `an account left out of Overview stays in Transactions, and a typed-in credit limit sticks through syncs`() {
        val plaid = FakePlaid()
        plaid.accounts = plaid.accounts + PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking")
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("chip", "Chipotle", 23.85, date = "2026-11-27", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    txn("amz", "Amazon", 34.99, date = "2026-11-24", primary = null, account = "acc-chk"),
                ),
            )
            matt.linkAndSync()
            val accounts = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts
            val checking = accounts.first { it.name == "BCU Checking" }
            val card = accounts.first { it.type == "credit" }

            val off: AccountDto = matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(inOverview = false)) }.body()
            assertFalse(off.inOverview)
            assertTrue(off.shown)
            assertEquals(listOf("Chipotle", "Amazon"), matt.txns().map { it.merchant }) // Transactions: both
            assertEquals(listOf("Amazon"), matt.txns("?search=amazon").map { it.merchant }) // still searchable
            assertEquals(listOf("Chipotle"), matt.txns("?overview=true").map { it.merchant })
            val o: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertEquals(1, o.needsReviewCount)
            assertEquals(listOf("Chipotle"), o.reviewPreview.map { it.merchant })
            assertEquals(1, o.needsReviewElsewhereCount) // Amazon waits in Review; any month, so October counts it too
            assertEquals(1, matt.get("/v1/overview?month=2026-10").body<OverviewDto>().needsReviewElsewhereCount)
            assertEquals(0, o.uncategorizedCount)
            assertEquals(2385L, o.budget.totalSpentCents)
            assertEquals(2385L, matt.get("/v1/budgets/2026-11").body<BudgetMonthDto>().totalSpentCents)

            // Credit limit: typed in, kept through a sync, cleared on request; must be more than $0.
            assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/accounts/${card.id}") { setBody(AccountUpdate(creditLimitCents = 0)) }.status)
            val limited: AccountDto = matt.patch("/v1/accounts/${card.id}") { setBody(AccountUpdate(creditLimitCents = 500_000)) }.body()
            assertEquals(500_000L, limited.manualCreditLimitCents)
            assertTrue(limited.inOverview) // untouched fields stay
            matt.post("/v1/connections/${o.connections.single().id}/sync")
            assertEquals(500_000L, matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.id == card.id }.manualCreditLimitCents)
            val cleared: AccountDto = matt.patch("/v1/accounts/${card.id}") { setBody(AccountUpdate(clearCreditLimit = true)) }.body()
            assertEquals(null, cleared.manualCreditLimitCents)
        }
    }

    @Test fun `a hidden account keeps syncing but is left out of transactions, overview and budgets`() {
        val plaid = FakePlaid()
        plaid.accounts = plaid.accounts + PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking")
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val other = clientFor("someone")
            plaid.page(
                added = listOf(
                    txn("chip", "Chipotle", 23.85, date = "2026-11-27", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    txn("amz", "Amazon", 34.99, date = "2026-11-24", primary = null, account = "acc-chk"),
                ),
            )
            matt.linkAndSync()
            val checking = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.name == "BCU Checking" }
            assertTrue(checking.shown)
            assertEquals(listOf("Chipotle", "Amazon"), matt.txns().map { it.merchant })

            val hidden: AccountDto = matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = false)) }.body()
            assertFalse(hidden.shown)
            assertTrue(matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.id == checking.id }.shown.not())
            assertEquals(listOf("Chipotle"), matt.txns().map { it.merchant })
            assertTrue(matt.txns("?accountId=${checking.id}").isEmpty())
            assertTrue(matt.txns("?category=uncategorized").isEmpty())
            // Hidden and out of Overview: Review doesn't show it, so the caught-up card doesn't count it.
            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(inOverview = false)) }
            assertEquals(0, matt.get("/v1/overview?month=2026-11").body<OverviewDto>().needsReviewElsewhereCount)
            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(inOverview = true)) }
            val o: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertEquals(1, o.needsReviewCount)
            assertEquals(0, o.uncategorizedCount)
            assertEquals(listOf("Chipotle"), o.reviewPreview.map { it.merchant })
            assertEquals(0, o.budget.uncategorizedCents)
            assertEquals(2385L, o.budget.totalSpentCents)
            val b: BudgetMonthDto = matt.get("/v1/budgets/2026-11").body()
            assertEquals(2385L, b.totalSpentCents)

            // Still syncing while hidden.
            plaid.page(added = listOf(txn("tgt", "Target", 12.0, date = "2026-11-28", primary = null, account = "acc-chk")))
            matt.post("/v1/connections/${o.connections.single().id}/sync")
            assertEquals(listOf("Chipotle"), matt.txns().map { it.merchant })

            // Someone else's account looks missing, and changes nothing.
            assertEquals(HttpStatusCode.NotFound, other.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = true)) }.status)
            assertEquals(listOf("Chipotle"), matt.txns().map { it.merchant })

            matt.patch("/v1/accounts/${checking.id}") { setBody(AccountUpdate(shown = true)) }
            assertEquals(listOf("Target", "Chipotle", "Amazon"), matt.txns().map { it.merchant })
            val o2: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertEquals(3, o2.needsReviewCount)
            assertEquals(2, o2.uncategorizedCount)
            assertEquals(2385 + 3499 + 1200L, matt.get("/v1/budgets/2026-11").body<BudgetMonthDto>().totalSpentCents)
        }
    }

    @Test fun `rules with the same condition are rejected, ignoring case`() {
        apiTest { _ ->
            val matt = clientFor("matt")
            val dining = matt.categoryId("Dining out")
            fun rule(value: String) = buildJsonObject { put("field", "merchant"); put("op", "is"); put("value", value); put("categoryId", dining) }
            val first: JsonObject = matt.post("/v1/rules") { setBody(rule("Starbucks")) }.body()
            val dup = matt.post("/v1/rules") { setBody(rule(" starbucks ")) }
            assertEquals(HttpStatusCode.Conflict, dup.status)
            assertTrue("duplicate_rule" in dup.bodyAsText())
            // A different operator is a different rule; editing a rule onto another's condition is refused too.
            val contains: JsonObject = matt.post("/v1/rules") {
                setBody(buildJsonObject { put("field", "merchant"); put("op", "contains"); put("value", "Starbucks"); put("categoryId", dining) })
            }.body()
            val containsId = contains["rule"]!!.jsonObject["id"]!!.jsonPrimitive.content
            assertEquals(HttpStatusCode.Conflict, matt.put("/v1/rules/$containsId") { setBody(rule("STARBUCKS")) }.status)
            // Saving a rule unchanged is fine.
            val firstId = first["rule"]!!.jsonObject["id"]!!.jsonPrimitive.content
            assertEquals(HttpStatusCode.OK, matt.put("/v1/rules/$firstId") { setBody(rule("Starbucks")) }.status)
        }
    }

    @Test fun `overview review count and preview cover only the month shown`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("n1", "Chipotle", 12.0, primary = "FOOD_AND_DRINK", date = "2026-11-10"),
                    txn("o1", "Target", 30.0, primary = "GENERAL_MERCHANDISE", date = "2026-10-05"),
                    txn("o2", "Costco", 80.0, primary = "GENERAL_MERCHANDISE", date = "2026-10-06"),
                ),
            )
            matt.linkAndSync()
            val nov: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertEquals(1, nov.needsReviewCount)
            assertEquals(listOf("Chipotle"), nov.reviewPreview.map { it.merchant })
            val oct: OverviewDto = matt.get("/v1/overview?month=2026-10").body()
            assertEquals(2, oct.needsReviewCount)
            assertEquals(setOf("Target", "Costco"), oct.reviewPreview.map { it.merchant }.toSet())
        }
    }

    @Test fun `sync labels recurring charges once, respects removal, and learns from a hand label`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("n1", "Netflix", 15.49, primary = "ENTERTAINMENT", date = "2026-09-05"),
                    txn("n2", "Netflix", 15.49, primary = "ENTERTAINMENT", date = "2026-10-05"),
                    txn("n3", "Netflix", 15.49, primary = "ENTERTAINMENT", date = "2026-11-05"),
                    txn("a1", "Amazon", 34.99, primary = "GENERAL_MERCHANDISE", date = "2026-11-02"),
                    txn("g1", "Life Time", 189.0, primary = "PERSONAL_CARE", date = "2026-11-01"),
                ),
            )
            matt.linkAndSync()
            val recurring = matt.get("/v1/labels").body<List<LabelDto>>().single { it.name == "Recurring" }
            val all = matt.txns()
            assertEquals(3, all.count { recurring.id in it.labelIds })
            assertTrue(all.filter { it.merchant == "Netflix" }.all { recurring.id in it.labelIds })
            assertEquals(listOf("Netflix", "Netflix", "Netflix"), matt.txns("?search=recurring").map { it.merchant })

            // Taking the label off one sticks through the next sync.
            val n1 = all.first { it.merchant == "Netflix" && it.date == "2026-09-05" }
            matt.patch("/v1/transactions/${n1.id}") { setBody(TransactionUpdate(labelIds = emptyList())) }
            // Matt labels the gym membership by hand; next month's charge picks it up.
            matt.patch("/v1/transactions/${matt.byMerchant("Life Time").id}") { setBody(TransactionUpdate(labelIds = listOf(recurring.id))) }
            plaid.page(added = listOf(txn("g2", "Life Time", 189.0, primary = "PERSONAL_CARE", date = "2026-11-28")))
            val item: List<ConnectionDto> = matt.get("/v1/connections").body()
            matt.post("/v1/connections/${item.single().id}/sync")

            val after = matt.txns()
            assertTrue(recurring.id !in after.first { it.id == n1.id }.labelIds)
            assertTrue(after.filter { it.merchant == "Life Time" }.all { recurring.id in it.labelIds })
            assertTrue(after.single { it.merchant == "Amazon" }.labelIds.isEmpty())
        }
    }

    @Test fun `dev reset deletes transactions, optionally rules, and syncs from the beginning`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val history = listOf(
                txn("s1", "Starbucks", 5.25, primary = "FOOD_AND_DRINK"),
                txn("h1", "Holiday Station", 41.07, primary = "GENERAL_MERCHANDISE"),
            )
            plaid.page(added = history)
            matt.linkAndSync()
            val trip: LabelDto = matt.post("/v1/labels") { setBody(buildJsonObject { put("name", "Trip") }) }.body()
            matt.patch("/v1/transactions/${matt.byMerchant("Starbucks").id}") { setBody(TransactionUpdate(labelIds = listOf(trip.id), note = "x")) }
            matt.post("/v1/rules") {
                setBody(buildJsonObject { put("field", "merchant"); put("op", "is"); put("value", "Starbucks"); put("categoryId", matt.categoryId("Dining out")) })
            }

            plaid.page(added = history) // Plaid sends the whole history again for a null cursor
            plaid.syncCursors.clear()
            val result: DevResetResult = matt.post("/v1/dev/reset") { setBody(DevResetRequest(removeRules = true, removeLabels = false)) }.body()
            assertEquals(DevResetResult(removed = 2, added = 2), result)
            assertEquals(listOf<String?>(null), plaid.syncCursors.take(1))

            val starbucks = matt.byMerchant("Starbucks")
            assertTrue(starbucks.labelIds.isEmpty()) // labels came off with the old rows
            assertEquals(null, starbucks.note)
            assertTrue(starbucks.needsReview)
            assertTrue(matt.get("/v1/rules").body<List<JsonObject>>().isEmpty())
            assertEquals(listOf("Trip"), matt.get("/v1/labels").body<List<LabelDto>>().map { it.name }) // kept
        }
    }

    @Test fun `undo a hand-picked category and let rules and Plaid decide again`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val gas = matt.categoryId("Gas & transit")
            matt.post("/v1/rules") {
                setBody(buildJsonObject { put("field", "merchant"); put("op", "contains"); put("value", "Holiday"); put("categoryId", gas) })
            }
            plaid.page(
                added = listOf(
                    txn("chip", "Chipotle", 23.85, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                    txn("hol", "Holiday Station", 41.07, primary = "TRANSPORTATION", detailed = "TRANSPORTATION_GAS"),
                ),
            )
            matt.linkAndSync()
            val groceries = matt.categoryId("Groceries")
            val dining = matt.categoryId("Dining out")

            val chip = matt.byMerchant("Chipotle")
            assertEquals(dining, chip.categoryId)
            matt.patch("/v1/transactions/${chip.id}") { setBody(TransactionUpdate(categoryId = groceries, reviewed = true)) }
            val undone: TransactionDto = matt.patch("/v1/transactions/${chip.id}") {
                setBody(TransactionUpdate(autoCategory = true, reviewed = false))
            }.body()
            assertEquals(dining, undone.categoryId)
            assertEquals("plaid", undone.categorySource)
            assertTrue(undone.needsReview)

            val hol = matt.byMerchant("Holiday Station")
            matt.patch("/v1/transactions/${hol.id}") { setBody(TransactionUpdate(categoryId = groceries)) }
            val back: TransactionDto = matt.patch("/v1/transactions/${hol.id}") { setBody(TransactionUpdate(autoCategory = true)) }.body()
            assertEquals(gas, back.categoryId)
            assertEquals("rule", back.categorySource)
        }
    }
}
