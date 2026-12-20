package com.qualityspend

import com.qualityspend.routes.API_ENDPOINTS
import com.qualityspend.service.FamilyService
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreateLabelRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.FamilyDto
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FamilyTest {

    private val clock = TestClock()
    private val starter = listOf("Groceries", "Dining out", "Gas & transit", "Household", "Kids & school", "Entertainment", "Shopping")

    private fun family(
        plaid: FakePlaid = FakePlaid(),
        allowedEmails: Set<String> = emptySet(),
        block: suspend ApplicationTestBuilder.(Services) -> Unit,
    ) = apiTest(plaid, clock = clock, allowedEmails = allowedEmails, block = block)

    private suspend fun HttpClient.invite(email: String): CreatedInviteDto {
        val r = post("/v1/family/invites") { setBody(CreateInviteRequest(email)) }
        assertEquals(HttpStatusCode.Created, r.status)
        return r.body()
    }
    private suspend fun HttpClient.join(code: String): HttpResponse = post("/v1/family/join") { setBody(JoinFamilyRequest(code)) }
    private suspend fun HttpClient.family(): FamilyDto = get("/v1/family").body()
    private suspend fun HttpClient.me(): MeResponse = get("/v1/me").body()
    private suspend fun HttpClient.categories(): List<CategoryDto> = get("/v1/categories").body()
    private suspend fun HttpClient.txns(): List<TransactionDto> = get("/v1/transactions").body<TransactionPage>().items
    private suspend fun HttpResponse.code(): String = body<ErrorResponse>().code

    private suspend fun HttpClient.linkAndSync(plaid: FakePlaid, token: String = "pub1"): ConnectionDto {
        plaid.page(added = listOf(txn("t-$token", "Costco", 212.63, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES")))
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest(token, institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return item
    }

    @Test fun `invite and join, the member sees and edits the owner's data, and their own starter data is gone`() {
        val plaid = FakePlaid()
        family(plaid) { _ ->
            val matt = clientFor("matt")
            val kim = clientFor("kim")
            matt.linkAndSync(plaid)
            kim.post("/v1/labels") { setBody(CreateLabelRequest("Kim's own")) }
            val kimSelf = kim.me().userId

            val invite = matt.invite(" Kim@Example.dev ")
            assertEquals("kim@example.dev", invite.email)
            assertTrue(Regex("[A-Z2-9]{4}-[A-Z2-9]{4}").matches(invite.code), invite.code)
            assertEquals(FamilyService.JOIN_URL + invite.code.replace("-", ""), invite.joinUrl)
            assertEquals(listOf("kim@example.dev"), matt.family().invites.map { it.email })

            // Case and dash don't matter.
            val joined = kim.join(invite.code.lowercase().replace("-", ""))
            assertEquals(HttpStatusCode.OK, joined.status)
            val seen: FamilyDto = joined.body()
            assertEquals("member", seen.role)
            assertEquals("matt", seen.owner.name)
            assertFalse(seen.owner.isYou)
            assertEquals(listOf(kimSelf to true), seen.members.map { it.id to it.isYou })
            assertEquals(emptyList(), seen.invites)

            val me = kim.me()
            assertEquals(kimSelf, me.userId)
            assertEquals("member", me.role)
            assertEquals("matt", me.familyOwnerName)
            assertEquals("owner", matt.me().role)
            assertNull(matt.me().familyOwnerName)

            // Kim sees Matt's data (and only one set of categories); her label went with her starter account.
            val mattsCategories = matt.categories()
            assertEquals(mattsCategories, kim.categories())
            assertEquals(listOf("Costco"), kim.txns().map { it.merchant })
            assertEquals(emptyList(), kim.get("/v1/labels").body<List<LabelDto>>())
            assertEquals(1, kim.get("/v1/connections").body<List<ConnectionDto>>().size)
            // ...and may do everyday edits, which Matt sees.
            val t = kim.txns().single()
            val household = mattsCategories.first { it.name == "Household" }.id
            assertEquals(HttpStatusCode.OK, kim.patch("/v1/transactions/${t.id}") { setBody(TransactionUpdate(categoryId = household)) }.status)
            assertEquals(household, matt.txns().single().categoryId)

            val owners = matt.family()
            assertEquals("owner", owners.role)
            assertTrue(owners.owner.isYou)
            assertEquals(listOf(false), owners.members.map { it.isYou })
            assertEquals(emptyList(), owners.invites)

            // Devices stay per person.
            assertEquals(listOf("kim's phone"), kim.get("/v1/devices").body<List<DeviceDto>>().map { it.displayName })
            assertEquals(listOf("matt's phone"), matt.get("/v1/devices").body<List<DeviceDto>>().map { it.displayName })
        }
    }

    @Test fun `members get 403 owner_only on owner-only routes`() {
        val plaid = FakePlaid()
        family(plaid) { _ ->
            val matt = clientFor("matt")
            val kim = clientFor("kim")
            val item = matt.linkAndSync(plaid)
            assertEquals(HttpStatusCode.OK, kim.join(matt.invite("kim@example.dev").code).status)
            val accountId = item.accounts.single().id
            val pending = matt.invite("ana@example.dev")

            // Keyed by route; every ownerOnly endpoint in the spec must be here, so a new one can't be missed.
            val calls: Map<String, suspend () -> HttpResponse> = mapOf(
                "POST /v1/plaid/link-token" to { kim.post("/v1/plaid/link-token") { setBody(LinkTokenRequest()) } },
                "POST /v1/plaid/exchange" to { kim.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub9")) } },
                "PATCH /v1/accounts/{id}" to { kim.patch("/v1/accounts/$accountId") { setBody(AccountUpdate(shown = false)) } },
                "POST /v1/connections/{id}/reauth-complete" to { kim.post("/v1/connections/${item.id}/reauth-complete") },
                "DELETE /v1/connections/{id}" to { kim.delete("/v1/connections/${item.id}") },
                "POST /v1/family/invites" to { kim.post("/v1/family/invites") { setBody(CreateInviteRequest("bo@example.dev")) } },
                "DELETE /v1/family/invites/{id}" to { kim.delete("/v1/family/invites/${pending.id}") },
                "DELETE /v1/family/members/{personId}" to { kim.delete("/v1/family/members/${kim.me().userId}") },
                // Retirement balances from Plaid: which accounts count toward a person (the person needn't exist: 403 comes first).
                "PUT /v1/retirement/people/{id}/accounts/{accountId}" to { kim.put("/v1/retirement/people/${java.util.UUID.randomUUID()}/accounts/$accountId") },
                "DELETE /v1/retirement/people/{id}/accounts/{accountId}" to { kim.delete("/v1/retirement/people/${java.util.UUID.randomUUID()}/accounts/$accountId") },
                // Only when it touches the owner-only field (bank re-auth alerts).
                "PATCH /v1/notifications/settings" to {
                    kim.patch("/v1/notifications/settings") { setBody(com.qualityspend.shared.api.NotificationSettingsUpdate(reauthEnabled = false)) }
                },
            )
            val ownerOnly = API_ENDPOINTS.filter { it.ownerOnly }
            assertEquals(ownerOnly.map { it.key }.toSet(), calls.keys)
            for (endpoint in ownerOnly) {
                val r = calls.getValue(endpoint.key)()
                assertEquals(HttpStatusCode.Forbidden, r.status, endpoint.key)
                assertEquals("owner_only", r.code(), endpoint.key)
            }
            assertEquals(1, matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.count { it.shown })
            assertEquals(listOf("ana@example.dev"), matt.family().invites.map { it.email })
            assertTrue(plaid.removedTokens.isEmpty())
        }
    }

    @Test fun `a code only works once, for its email, before it expires`() = family { _ ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        val ana = clientFor("ana")
        val forKim = matt.invite("kim@example.dev")

        for (r in listOf(ana.join(forKim.code), kim.join("NOPE"), kim.join("ABCD-EFGH"))) {
            assertEquals(HttpStatusCode.NotFound, r.status)
            assertEquals("invalid_code", r.code())
        }
        assertEquals(HttpStatusCode.OK, kim.join(forKim.code).status)

        // Used: Kim leaves and tries again; nobody else can use it either.
        assertEquals(HttpStatusCode.NoContent, kim.post("/v1/family/leave").status)
        clock.set("2026-11-28T18:00:05Z")
        assertEquals("invalid_code", kim.join(forKim.code).code())

        // Expired after 7 days.
        val forAna = matt.invite("ana@example.dev")
        clock.set("2026-12-05T18:00:06Z")
        assertEquals("invalid_code", ana.join(forAna.code).code())
        assertEquals(emptyList(), matt.family().invites)

        // Re-inviting replaces the pending invite: the old code stops working.
        val first = matt.invite("ana@example.dev")
        val second = matt.invite("ana@example.dev")
        assertEquals(listOf(second.id), matt.family().invites.map { it.id })
        clock.set("2026-12-05T18:00:07Z")
        assertEquals("invalid_code", ana.join(first.code).code())
        assertEquals(HttpStatusCode.OK, ana.join(second.code).status)
    }

    @Test fun `joining is refused with a linked bank, with members of your own, or when already a member`() {
        val plaid = FakePlaid()
        family(plaid) { _ ->
            val matt = clientFor("matt")
            val kim = clientFor("kim")
            val ana = clientFor("ana")

            kim.linkAndSync(plaid, "pub-kim")
            val r = kim.join(matt.invite("kim@example.dev").code)
            assertEquals(HttpStatusCode.Conflict, r.status)
            assertEquals("has_banks", r.code())
            assertEquals(listOf("Costco"), kim.txns().map { it.merchant }) // nothing was deleted

            // Matt has a member, so he can't join Ana's family.
            assertEquals(HttpStatusCode.OK, ana.join(matt.invite("ana@example.dev").code).status)
            val bo = clientFor("bo")
            assertEquals(HttpStatusCode.OK, bo.get("/v1/me").status)
            val byBo = bo.invite("matt@example.dev")
            assertEquals("has_members", matt.join(byBo.code).code())

            // Ana is already in Matt's family.
            clock.set("2026-11-28T18:00:05Z")
            assertEquals("already_member", ana.join(bo.invite("ana@example.dev").code).code())
            // Inviting someone already in the family is a conflict too.
            val again = matt.post("/v1/family/invites") { setBody(CreateInviteRequest("ana@example.dev")) }
            assertEquals("already_member", again.code())
            assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/family/invites") { setBody(CreateInviteRequest("matt@example.dev")) }.status)
            assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/family/invites") { setBody(CreateInviteRequest("nope")) }.status)
        }
    }

    @Test fun `leaving or being removed gives a fresh empty account`() {
        val plaid = FakePlaid()
        family(plaid) { _ ->
            val matt = clientFor("matt")
            val kim = clientFor("kim")
            val ana = clientFor("ana")
            matt.linkAndSync(plaid)
            kim.join(matt.invite("kim@example.dev").code)
            ana.join(matt.invite("ana@example.dev").code)
            val anaId = ana.me().userId

            assertEquals(HttpStatusCode.NoContent, kim.post("/v1/family/leave").status)
            assertEquals("owner", kim.me().role)
            assertEquals(starter, kim.categories().map { it.name })
            assertEquals(emptyList(), kim.txns())
            assertEquals("not_member", kim.post("/v1/family/leave").code())
            assertEquals("not_member", matt.post("/v1/family/leave").code())

            assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/family/members/$anaId").status)
            assertEquals(HttpStatusCode.NotFound, matt.delete("/v1/family/members/$anaId").status)
            assertEquals("owner", ana.family().role)
            assertEquals(starter, ana.categories().map { it.name })
            assertEquals(emptyList(), ana.txns())
            assertEquals(emptyList(), matt.family().members)
            assertEquals(listOf("Costco"), matt.txns().map { it.merchant })

            // Withdrawing an invite: gone, and a second try (or someone else's) is a 404.
            val pending = matt.invite("bo@example.dev")
            assertEquals(HttpStatusCode.NotFound, kim.delete("/v1/family/invites/${pending.id}").status)
            assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/family/invites/${pending.id}").status)
            assertEquals(HttpStatusCode.NotFound, matt.delete("/v1/family/invites/${pending.id}").status)
        }
    }

    @Test fun `deleting accounts, a member deletes only themselves, an owner leaves members a fresh account`() {
        val plaid = FakePlaid()
        family(plaid) { _ ->
            val matt = clientFor("matt")
            val kim = clientFor("kim")
            val ana = clientFor("ana")
            matt.linkAndSync(plaid)
            kim.join(matt.invite("kim@example.dev").code)
            ana.join(matt.invite("ana@example.dev").code)

            assertEquals(HttpStatusCode.NoContent, ana.delete("/v1/me").status)
            assertEquals(listOf("Costco"), matt.txns().map { it.merchant })
            assertEquals(listOf("kim"), matt.family().members.map { it.name })
            assertTrue(plaid.removedTokens.isEmpty())

            assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/me").status)
            assertEquals(1, plaid.removedTokens.size)
            assertEquals("owner", kim.me().role)
            assertEquals(starter, kim.categories().map { it.name })
            assertEquals(emptyList(), kim.txns())
        }
    }

    @Test fun `an invited email may sign up when sign-up is invite-only`() = family(allowedEmails = setOf("matt@example.dev")) { _ ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        assertEquals("not_invited", kim.get("/v1/me").code())

        val invite = matt.invite("kim@example.dev")
        assertEquals(HttpStatusCode.OK, kim.get("/v1/me").status)
        assertEquals(HttpStatusCode.OK, kim.join(invite.code).status)
        assertEquals("member", kim.me().role)

        // An expired invite doesn't open sign-up.
        matt.invite("ana@example.dev")
        clock.set("2026-12-06T00:00:00Z")
        assertEquals("not_invited", clientFor("ana").get("/v1/me").code())

        // Someone who got in by invite can leave and invite people, but their invite doesn't let a new email sign up...
        assertEquals(HttpStatusCode.NoContent, kim.post("/v1/family/leave").status)
        kim.invite("eve@example.dev")
        assertEquals("not_invited", clientFor("eve").get("/v1/me").code())
        // ...while joining with an account you already have is unchanged.
        assertEquals(HttpStatusCode.OK, matt.join(kim.invite("matt@example.dev").code).status)
        assertEquals("member", matt.me().role)
    }

    @Test fun `concurrent invites for one email all succeed and leave one pending invite`() = family { _ ->
        val matt = clientFor("matt")
        val statuses = coroutineScope {
            (1..6).map { async { matt.post("/v1/family/invites") { setBody(CreateInviteRequest("kim@example.dev")) }.status } }.awaitAll()
        }
        assertEquals(List(6) { HttpStatusCode.Created }, statuses)
        assertEquals(listOf("kim@example.dev"), matt.family().invites.map { it.email })
    }

    @Test fun `a double join succeeds once and never fails with a 500`() = family { _ ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        val code = matt.invite("kim@example.dev").code
        val statuses = coroutineScope { (1..3).map { async { kim.join(code).status } }.awaitAll() }
        assertEquals(1, statuses.count { it == HttpStatusCode.OK }, "$statuses")
        assertTrue(statuses.all { it == HttpStatusCode.OK || it == HttpStatusCode.NotFound || it == HttpStatusCode.Conflict }, "$statuses")
        assertEquals(listOf("kim"), matt.family().members.map { it.name })
    }

    @Test fun `a join racing the owner deleting their account is a 200 or a 404, never a 500`() {
        repeat(4) { i ->
            family { _ ->
                val matt = clientFor("matt$i")
                val kim = clientFor("kim$i")
                val code = matt.invite("kim$i@example.dev").code
                val (join, delete) = coroutineScope {
                    val j = async { kim.join(code).status }
                    val d = async { matt.delete("/v1/me").status }
                    j.await() to d.await()
                }
                assertEquals(HttpStatusCode.NoContent, delete)
                assertTrue(join == HttpStatusCode.OK || join == HttpStatusCode.NotFound, "join was $join")
                // Either way kim ends up an owner of a fresh account of their own.
                assertEquals("owner", kim.me().role)
                assertEquals(starter, kim.categories().map { it.name })
            }
        }
    }

    @Test fun `leaving while the owner deletes their account leaves one fresh account`() = family { _ ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        kim.join(matt.invite("kim@example.dev").code)
        val (leave, delete) = coroutineScope {
            val l = async { kim.post("/v1/family/leave").status }
            val d = async { matt.delete("/v1/me").status }
            l.await() to d.await()
        }
        assertEquals(HttpStatusCode.NoContent, delete)
        assertTrue(leave == HttpStatusCode.NoContent || leave == HttpStatusCode.Conflict, "leave was $leave")
        assertEquals(starter, kim.categories().map { it.name })
    }

    @Test fun `join is rate limited per person`() = family { _ ->
        val kim = clientFor("kim")
        repeat(Services.JOINS_PER_SECOND) { assertEquals(HttpStatusCode.NotFound, kim.join("ABCD-EFGH").status) }
        val limited = kim.join("ABCD-EFGH")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertEquals("rate_limited", limited.code())
        assertEquals(HttpStatusCode.NotFound, clientFor("ana").join("ABCD-EFGH").status)
    }

    @Test fun `joining deletes from every user-owned table`() = runBlocking {
        TestDb.reset()
        val withUserId = TestDb.db.tx {
            query(
                """SELECT table_name FROM information_schema.columns
                   WHERE table_schema = current_schema() AND column_name = 'user_id'""",
            ) { it.getString("table_name") }
        }.toSet()
        // Devices are the person's own and stay.
        assertEquals(withUserId - "devices", FamilyService.JOINER_TABLES.toSet() - FamilyService.OWNER_KEYED.keys)
        // Tables tied to users by any other column must be listed here on purpose, so none is missed.
        val otherUserKeyed = TestDb.db.tx {
            query(
                """SELECT DISTINCT kcu.table_name, kcu.column_name
                   FROM information_schema.referential_constraints rc
                   JOIN information_schema.key_column_usage kcu ON kcu.constraint_name = rc.constraint_name
                   JOIN information_schema.constraint_column_usage ccu ON ccu.constraint_name = rc.unique_constraint_name
                   WHERE ccu.table_name = 'users' AND kcu.column_name <> 'user_id'""",
            ) { "${it.getString("table_name")}.${it.getString("column_name")}" }
        }.toSet()
        assertEquals(
            setOf(
                "family_invites.owner_id", // the joiner's own invites: in JOINER_TABLES
                "family_invites.used_by", // who used someone's invite: kept as history
                "family_members.member_id", "family_members.owner_id", // join refuses anyone already in a family
                "recurring_dismissals.owner_id", // the joiner's hidden Upcoming merchants: in JOINER_TABLES
                "recurring_dismissals.dismissed_by", // who hid a merchant: audit only, SET NULL when they're deleted
                "bill_suggestion_dismissals.owner_id", // the joiner's hidden suggested bills: in JOINER_TABLES
                "person_guides.person_id", // walkthroughs the person has seen: theirs, kept on join and leave
                // Notifications are per person: join, leave and removal reset them (resetNotifications), not JOINER_TABLES.
                "notification_settings.person_id", "notification_off_categories.person_id", "notification_mutes.person_id",
                "notification_muted_series.person_id", "notification_log.person_id",
                "notification_muted_series.owner_id", // the series' family: cascades with the owner
            ),
            otherUserKeyed,
        )
    }

    @Test fun `codes are normalized and hashed`() {
        assertEquals("ABCDEFGH", FamilyService.normalize(" abcd-efgh "))
        assertNull(FamilyService.normalize("ABCD-EFG0")) // 0 isn't in the alphabet
        assertNull(FamilyService.normalize("ABC"))
        val code = FamilyService.newCode()
        assertEquals(code, FamilyService.normalize(FamilyService.display(code)))
        assertEquals(64, FamilyService.hash(code).length)
    }
}
