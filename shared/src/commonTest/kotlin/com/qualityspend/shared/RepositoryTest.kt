package com.qualityspend.shared

import com.qualityspend.shared.display.totalText
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.ConnectionsRepositoryImpl
import com.qualityspend.shared.repo.OverviewRepositoryImpl
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionStore
import com.qualityspend.shared.repo.TransactionsRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryTest {

    /** Counted from Ktor's threads (one request at a time here). */
    private class Counter { @kotlin.concurrent.Volatile var n = 0 }

    /** Waits (real time) for a state the repositories publish from Ktor's threads. */
    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private class Env(scope: CoroutineScope) {
        val server = FakeServer()
        val api = testApi(server)
        val store = TransactionStore()
        val coordinator = CacheCoordinator()
        val txns = TransactionsRepositoryImpl(api, store, coordinator, scope)
        val overview = OverviewRepositoryImpl(api, store, coordinator, scope)
        val connections = ConnectionsRepositoryImpl(api, store, coordinator, scope, firstSyncChecks = List(5) { 10.milliseconds })
    }

    private fun test(block: suspend TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        block(Env(backgroundScope))
    }

    private val reviewIds = listOf("chipotle", "amazon", "caribou")

    private fun Env.serveReviewQueue() {
        server.on("GET /v1/transactions") { req ->
            if (req.url.parameters["needsReview"] == "true") {
                ok(json(TransactionPage(reviewIds.mapIndexed { i, id -> sampleTxnDto(id, date = "2026-11-2${7 - i}") }, null)))
            } else {
                ok(json(TransactionPage(emptyList(), null)))
            }
        }
    }

    private fun Env.serveTwoAccounts() {
        server.on("GET /v1/connections") {
            ok(json(listOf(ConnectionDto(
                "item-bcu", "BCU", "connected", null, false,
                listOf(AccountDto("acc-visa", "BCU Visa Signature", "4417", "credit", "credit card"), AccountDto("acc-chk", "Checking", "0921", "depository", "checking")),
            ))))
        }
    }

    private fun Env.shown(accountId: String) =
        connections.connections.value.value!!.flatMap { it.accounts }.first { it.id == accountId }.shown

    @Test fun `a bank just linked is checked until its first sync lands, then what counts transactions reloads`() = test { env ->
        fun dto(synced: Boolean) = ConnectionDto("item-new", "Wells Fargo", "connected", if (synced) "2026-12-21T23:30:08Z" else null, !synced, emptyList())
        env.server.on("POST /v1/plaid/exchange") { ok(json(dto(synced = false))) }
        val checks = Counter()
        // The server's background sync finishes between the first check and the second.
        env.server.on("GET /v1/connections") { ok(json(listOf(dto(synced = ++checks.n >= 2)))) }
        val reloads = Counter()
        env.coordinator.onDataChanged { reloads.n++ }

        assertIs<ApiResult.Ok<*>>(env.connections.exchange("public-sandbox-1", "ins_1", "Wells Fargo", emptyList()))
        assertEquals(1, reloads.n, "the exchange reloads at once (finds nothing yet)")

        val linked = env.connections.connections.await { it.value?.singleOrNull()?.historyPending == false }.value!!.single()
        assertNotNull(linked.lastSyncedAt)
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (reloads.n < 2) delay(5) } }
        withContext(Dispatchers.Default) { delay(200) }
        assertEquals(2, reloads.n, "one more reload, when the sync landed")
        assertEquals(3, checks.n, "two checks, then one refresh of the banks; none after history is ready")
    }

    @Test fun `hiding an account is instant, then refreshes everything that counts transactions`() = test { env ->
        env.serveTwoAccounts()
        val gate = CompletableDeferred<Unit>()
        env.server.on("PATCH /v1/accounts/acc-chk") {
            gate.await()
            ok(json(AccountDto("acc-chk", "Checking", "0921", "depository", "checking", shown = false)))
        }
        var changed = 0
        env.coordinator.onDataChanged { changed++ }
        env.connections.refresh()
        assertTrue(env.shown("acc-chk"))
        val staleBefore = env.store.staleTicks.value

        val call = async { env.connections.setAccountShown("acc-chk", false) }
        env.connections.connections.await { l -> l.value!!.single().accounts.first { it.id == "acc-chk" }.shown.not() }
        assertEquals(0, changed)
        gate.complete(Unit)
        val r = call.await()
        assertFalse((r as ApiResult.Ok).value.shown)
        assertEquals(AccountUpdate(shown = false), QualitySpendJson.decodeFromString(AccountUpdate.serializer(), env.server.bodyOf(env.server.requests.last())))
        assertEquals(1, changed) // budgets and overview refresh
        assertTrue(env.store.staleTicks.value > staleBefore) // transaction lists and the review queue refresh
        assertFalse(env.shown("acc-chk"))
        assertTrue(env.shown("acc-visa"))
    }

    @Test fun `a failed hide rolls back`() = test { env ->
        env.serveTwoAccounts()
        val gate = CompletableDeferred<Unit>()
        env.server.on("PATCH /v1/accounts/acc-chk") {
            gate.await()
            error(HttpStatusCode.NotFound, "not_found", "Account not found")
        }
        var changed = 0
        env.coordinator.onDataChanged { changed++ }
        env.connections.refresh()
        val call = async { env.connections.setAccountShown("acc-chk", false) }
        env.connections.connections.await { l -> l.value!!.single().accounts.first { it.id == "acc-chk" }.shown.not() }
        gate.complete(Unit)
        assertIs<ApiResult.Err>(call.await())
        env.connections.connections.await { l -> l.value!!.single().accounts.all { it.shown } }
        assertEquals(0, changed)
    }

    @Test fun `paging appends pages and stops at the end`() = test { env ->
        env.server.on("GET /v1/transactions") { req ->
            when (req.url.parameters["cursor"]) {
                null -> ok(json(TransactionPage(listOf(sampleTxnDto("t5"), sampleTxnDto("t4")), "c1")))
                "c1" -> ok(json(TransactionPage(listOf(sampleTxnDto("t3")), null)))
                else -> error(HttpStatusCode.BadRequest, "bad_request")
            }
        }
        val pager = env.txns.pager(TransactionFilter(pageSize = 2))
        backgroundScope.launch { pager.state.collect {} }
        pager.refresh()
        val first = pager.state.await { it.loaded }
        assertEquals(listOf("t5", "t4"), first.items.map { it.id })
        assertEquals(false, first.endReached)
        pager.loadMore()
        val second = pager.state.await { it.endReached }
        assertEquals(listOf("t5", "t4", "t3"), second.items.map { it.id })
        pager.loadMore() // no-op at the end
        assertEquals(2, env.server.requests.size)
        assertEquals("2", env.server.requests[0].url.parameters["limit"])
    }

    @Test fun `a list reloads after a rule changed rows while nobody was watching it`() = test { env ->
        var needsReview = true
        env.server.on("GET /v1/transactions") { ok(json(TransactionPage(listOf(sampleTxnDto("dq", needsReview = needsReview)), null))) }
        val pager = env.txns.pager(TransactionFilter(), SharingStarted.WhileSubscribed())
        val watcher = backgroundScope.launch { pager.state.collect {} }
        pager.refresh()
        pager.state.await { it.loaded }
        // Off screen (the detail screen is on top), so nobody watches; a rule files the row meanwhile.
        watcher.cancel()
        advanceUntilIdle() // the list stops watching before the rule lands
        needsReview = false
        env.store.markStale()
        // Back on screen: it reloads instead of showing the old "Needs review".
        backgroundScope.launch { pager.state.collect {} }
        pager.state.await { s -> s.items.singleOrNull()?.needsReview == false }
        assertTrue(env.server.requests.size >= 2) // reloaded (a second trigger mid-reload may add one more; harmless)
    }

    @Test fun `with Always on, mark reviewed skips purchases the rule will file`() = test { env ->
        // Two Dairy Queen rows first (one picked by hand), then a Culver's.
        env.server.on("GET /v1/transactions") {
            ok(json(TransactionPage(listOf(
                sampleTxnDto("dq1", merchant = "Dairy Queen", date = "2026-11-27"),
                sampleTxnDto("dq2", merchant = "DAIRY QUEEN ", date = "2026-11-26"),
                sampleTxnDto("dq3", merchant = "Dairy Queen", date = "2026-11-25", source = "manual"),
                sampleTxnDto("culvers", merchant = "Culver's", date = "2026-11-24"),
            ), null)))
        }
        env.txns.refreshReviewQueue()
        env.txns.reviewQueue.await { it.count == 4 }
        val dq1 = env.txns.reviewQueue.value.items.first()
        // Without a rule: the next Dairy Queen. With one: skip it (same merchant, any case), but not the one picked by hand.
        assertEquals("dq2", env.txns.nextToReview("dq1")?.id)
        assertEquals("dq3", env.txns.nextToReview("dq1") { it.filedByMerchantRule(dq1.merchant) }?.id)
        assertEquals("culvers", env.txns.nextToReview("dq1") { it.filedByMerchantRule(dq1.merchant) || it.id == "dq3" }?.id)
    }

    @Test fun `categorize is instant, advances the queue, and the server row wins`() = test { env ->
        env.serveReviewQueue()
        val gate = CompletableDeferred<Unit>()
        env.server.on("PATCH /v1/transactions/chipotle") {
            gate.await()
            ok(json(sampleTxnDto("chipotle", date = "2026-11-27", categoryId = "cat-dining", source = "manual", needsReview = false)))
        }
        env.txns.refreshReviewQueue()
        env.txns.reviewQueue.await { it.count == 3 }

        val call = async { env.txns.categorize("chipotle", "cat-dining") }
        // Before the server answers: gone from the queue, and the next one is Amazon.
        env.txns.reviewQueue.await { q -> q.items.map { it.id } == listOf("amazon", "caribou") }
        assertEquals("amazon", env.txns.nextToReview("chipotle")?.id)
        assertTrue(!gate.isCompleted)
        gate.complete(Unit)
        val r = call.await()
        assertIs<ApiResult.Ok<*>>(r)
        val body = env.server.bodyOf(env.server.requests.last())
        assertEquals(TransactionUpdate(categoryId = "cat-dining", reviewed = true), QualitySpendJson.decodeFromString(TransactionUpdate.serializer(), body))
        assertEquals(2, env.txns.reviewQueue.await { it.count == 2 }.count)
    }

    @Test fun `a failed edit rolls back and returns the error`() = test { env ->
        env.serveReviewQueue()
        val gate = CompletableDeferred<Unit>()
        env.server.on("PATCH /v1/transactions/amazon") {
            gate.await()
            error(HttpStatusCode.Unauthorized, "device_signed_out")
        }
        env.txns.refreshReviewQueue()
        env.txns.reviewQueue.await { it.count == 3 }
        val call = async { env.txns.markReviewed("amazon") }
        env.txns.reviewQueue.await { q -> q.items.map { it.id } == listOf("chipotle", "caribou") }
        gate.complete(Unit)
        assertEquals(AppError.DeviceSignedOut, (call.await() as ApiResult.Err).error)
        env.txns.reviewQueue.await { q -> q.items.map { it.id } == reviewIds }
    }

    @Test fun `next to review walks down the list and ends empty`() = test { env ->
        env.serveReviewQueue()
        env.server.on("PATCH /v1/transactions/amazon") { ok(json(sampleTxnDto("amazon", date = "2026-11-26", needsReview = false))) }
        env.server.on("PATCH /v1/transactions/caribou") { ok(json(sampleTxnDto("caribou", date = "2026-11-25", needsReview = false))) }
        env.server.on("PATCH /v1/transactions/chipotle") { ok(json(sampleTxnDto("chipotle", date = "2026-11-27", needsReview = false))) }
        env.txns.refreshReviewQueue()
        env.txns.reviewQueue.await { it.count == 3 }
        env.txns.markReviewed("amazon")
        assertEquals("caribou", env.txns.nextToReview("amazon")?.id)
        env.txns.markReviewed("caribou")
        assertEquals("chipotle", env.txns.nextToReview("caribou")?.id) // wraps to the top
        env.txns.markReviewed("chipotle")
        assertNull(env.txns.nextToReview("chipotle"))
    }

    @Test fun `splits that don't add up fail locally without a request`() = test { env ->
        env.server.on("GET /v1/transactions/t1") { ok(json(sampleTxnDto("t1", cents = 6419))) }
        env.txns.get("t1")
        val r = env.txns.setSplits("t1", listOf(Split("h", Money(3820)), Split("k", Money(2500))))
        val err = (r as ApiResult.Err).error
        assertIs<AppError.SplitMismatch>(err)
        assertEquals("Split lines add up to \$63.20 but the transaction is \$64.19", err.message)
        assertEquals(1, env.server.requests.size)
    }

    @Test fun `the overview count follows edits optimistically`() = test { env ->
        env.serveReviewQueue()
        val month = BudgetMonthDto("2026-11", emptyList(), 0, 0, 0)
        env.server.on("GET /v1/overview") {
            val bank = ConnectionDto("item-1", "BCU", "connected", null, false, listOf(AccountDto("acc-1", "Visa", "4417", "credit", "credit card")))
            ok(json(OverviewDto("2026-11", month, 6, 1, reviewIds.mapIndexed { i, id -> sampleTxnDto(id, date = "2026-11-2${7 - i}") }, listOf(bank))))
        }
        val gate = CompletableDeferred<Unit>()
        env.server.on("PATCH /v1/transactions/chipotle") {
            gate.await()
            error(HttpStatusCode.ServiceUnavailable, "unavailable")
        }
        val nov = YearMonth(2026, 11)
        env.overview.refresh(nov)
        env.txns.refreshReviewQueue()
        val call = async { env.txns.markReviewed("chipotle") }
        val during = env.overview.overview(nov).await { it.value?.needsReviewCount == 5 }.value!!
        assertEquals(listOf("amazon", "caribou"), during.reviewPreview.map { it.id })
        gate.complete(Unit)
        call.await()
        val after = env.overview.overview(nov).value.value!!
        assertEquals(6, after.needsReviewCount)
        assertEquals(reviewIds, after.reviewPreview.map { it.id })
    }

    @Test fun `reviewing on an account not counted in Overview lowers the caught-up card's other count at once`() = test { env ->
        val month = BudgetMonthDto("2026-11", emptyList(), 0, 0, 0)
        val accounts = listOf(AccountDto("acc-1", "Visa", "4417", "credit", "credit card"), AccountDto("acc-2", "Checking", "0921", "depository", "checking", inOverview = false))
        env.server.on("GET /v1/overview") {
            ok(json(OverviewDto("2026-11", month, 0, 0, emptyList(), listOf(ConnectionDto("item-1", "BCU", "connected", null, false, accounts)), needsReviewElsewhereCount = 1)))
        }
        val chk = sampleTxnDto("chk", date = "2026-10-02").copy(accountId = "acc-2")
        env.server.on("GET /v1/transactions") { ok(json(TransactionPage(listOf(chk), null))) }
        env.server.on("PATCH /v1/transactions/chk") { ok(json(chk.copy(needsReview = false))) }
        val nov = YearMonth(2026, 11)
        env.overview.refresh(nov)
        env.txns.refreshReviewQueue()
        assertEquals(1, env.overview.overview(nov).value.value!!.needsReviewElsewhereCount)
        env.txns.markReviewed("chk")
        val after = env.overview.overview(nov).await { it.value?.needsReviewElsewhereCount == 0 }.value!!
        assertEquals(0, after.needsReviewCount) // October, on another account: Overview's own count is untouched
    }

    @Test fun `Overview brings the Saving card's goals, and live goals win once loaded`() = test { env ->
        val month = BudgetMonthDto("2026-11", emptyList(), 0, 0, 0)
        fun goal(id: String, position: Int, status: String = "active", saved: Long = 10_000) = com.qualityspend.shared.api.SavingsGoalDto(
            id, "Goal $id", position, 500_000, "acc-1", 20_000, "day_of_month", 1, status = status, savedCents = saved,
            scheduleStart = "2026-05-20", scheduledThrough = "2026-11-01",
        )
        env.server.on("GET /v1/overview") {
            ok(json(OverviewDto("2026-11", month, 0, 0, emptyList(), emptyList(), com.qualityspend.shared.api.GoalsSummaryDto(listOf(goal("g1", 0), goal("g2", 1, "reached")), count = 2, totalSavedCents = 20_000, totalGoalCents = 1_000_000))))
        }
        val nov = YearMonth(2026, 11)
        val o = (env.overview.refresh(nov) as ApiResult.Ok).value
        assertEquals(listOf("g1", "g2"), o.goalsSummary.goals.map { it.id })
        assertEquals(listOf("g1", "g2"), o.savingGoals(live = null).map { it.id })
        // The goals repository (an edit, a newer load) wins; closed goals never show.
        val live = listOf(goal("g2", 1, "reached"), goal("g1", 0, saved = 30_000), goal("g3", 2, "completed")).map { it.toDomain() }
        assertEquals(listOf("g1", "g2"), o.savingGoals(live).map { it.id })
        assertEquals(Money(30_000), o.savingGoals(live).first().saved)
        // Totals: the server's as sent; once goals are live (optimistic edits), recomputed on device the same way.
        val sent = o.savingSummary(live = null)
        assertEquals(2, sent.count)
        assertEquals(Money(20_000), sent.totalSaved)
        assertEquals(Money(1_000_000), sent.totalGoal)
        assertEquals("$200 saved of $10,000", sent.totalText())
        val moved = o.savingSummary(live)
        assertEquals(listOf("g1", "g2"), moved.goals.map { it.id })
        assertEquals(2, moved.count)
        assertEquals(Money(40_000), moved.totalSaved)
        assertEquals("$400 saved of $10,000", moved.totalText())
        // An older server without goalsSummary still decodes.
        env.server.on("GET /v1/overview") {
            ok("""{"month":"2026-11","budget":${json(month)},"needsReviewCount":0,"uncategorizedCount":0,"reviewPreview":[],"connections":[]}""")
        }
        val older = (env.overview.refresh(nov) as ApiResult.Ok).value
        assertEquals(emptyList(), older.goalsSummary.goals)
        assertEquals(null, older.savingSummary(live = null).totalText())
    }

    @Test fun `paying an uncategorized purchase from savings takes it out of the uncategorized count at once`() = test { env ->
        val month = BudgetMonthDto("2026-11", emptyList(), 0, 0, 0)
        env.server.on("GET /v1/overview") {
            val bank = ConnectionDto("item-1", "BCU", "connected", null, false, listOf(AccountDto("acc-1", "Visa", "4417", "credit", "credit card")))
            ok(json(OverviewDto("2026-11", month, 0, 1, emptyList(), listOf(bank))))
        }
        val nov = YearMonth(2026, 11)
        env.overview.refresh(nov)
        val odd = sampleTxnDto("odd", categoryId = null, source = "none").toDomain()
        env.store.putAll(listOf(odd))
        assertTrue(odd.countsInSpending)
        val paid = odd.copy(paidFromGoal = com.qualityspend.shared.model.PaidFromGoal("g1", "Couch", "e1", odd.amount))
        env.store.replace(odd, paid)
        assertEquals(0, env.overview.overview(nov).value.value!!.uncategorizedCount)
        env.store.replace(paid, odd)
        assertEquals(1, env.overview.overview(nov).value.value!!.uncategorizedCount)
    }

    @Test fun `undo restores a bank suggestion by letting the server decide again`() = test { env ->
        env.serveReviewQueue()
        env.server.on("PATCH /v1/transactions/chipotle") { req ->
            val u = QualitySpendJson.decodeFromString(TransactionUpdate.serializer(), env.server.bodyOf(req))
            if (u.autoCategory) ok(json(sampleTxnDto("chipotle", date = "2026-11-27", categoryId = "cat-dining", source = "plaid", needsReview = true)))
            else ok(json(sampleTxnDto("chipotle", date = "2026-11-27", categoryId = "cat-groceries", source = "manual", needsReview = false)))
        }
        env.txns.refreshReviewQueue()
        env.txns.reviewQueue.await { it.count == 3 }
        val before = env.store["chipotle"]!!
        env.txns.categorize("chipotle", "cat-groceries")
        val r = env.txns.restore(before)
        val restored = (r as ApiResult.Ok).value
        assertEquals("cat-dining", restored.suggestedCategoryId)
        assertTrue(restored.needsReview)
        val body = QualitySpendJson.decodeFromString(TransactionUpdate.serializer(), env.server.bodyOf(env.server.requests.last()))
        assertEquals(TransactionUpdate(autoCategory = true, note = "", labelIds = emptyList(), reviewed = false, excluded = false), body)
        env.txns.reviewQueue.await { it.count == 3 }
    }

    @Test fun `undo restores a hand-picked category as it was`() = test { env ->
        env.server.on("GET /v1/transactions/t1") { ok(json(sampleTxnDto("t1", categoryId = "cat-kids", source = "manual", needsReview = false))) }
        env.server.on("PATCH /v1/transactions/t1") { ok(json(sampleTxnDto("t1", categoryId = "cat-kids", source = "manual", needsReview = false))) }
        val before = (env.txns.get("t1") as ApiResult.Ok).value
        env.txns.restore(before)
        val body = QualitySpendJson.decodeFromString(TransactionUpdate.serializer(), env.server.bodyOf(env.server.requests.last()))
        assertEquals("cat-kids", body.categoryId)
        assertEquals(false, body.autoCategory)
        assertEquals(true, body.reviewed)
    }

    // ---------- Retirement ----------

    private val retirementClock = com.qualityspend.shared.fake.FakeAppClock(kotlin.time.Instant.parse("2026-12-02T18:00:00Z"), kotlinx.datetime.LocalDate(2026, 12, 2))

    private fun personDto(id: String, position: Int, name: String, balanceCents: Long = 100_000_00) = com.qualityspend.shared.api.RetirementPersonDto(
        id, position, name, "1979-09", 18_219_900, 0, 10_000, 0, 0, balanceCents, "2026-11-03T18:00:00Z", "2035-09", 60, 40,
    )

    private fun Env.retirementRepo(people: List<com.qualityspend.shared.api.RetirementPersonDto>): com.qualityspend.shared.repo.RetirementRepositoryImpl {
        server.on("GET /v1/retirement") {
            ok(json(com.qualityspend.shared.api.RetirementDto(com.qualityspend.shared.api.RetirementSettingsDto(700, 500, 2800), people)))
        }
        return com.qualityspend.shared.repo.RetirementRepositoryImpl(api, retirementClock, coordinator)
    }

    @Test fun `retirement edits are instant, send only what changed, and roll back on failure`() = test { env ->
        val repo = env.retirementRepo(listOf(personDto("p1", 0, "Matt")))
        repo.refresh()
        val gate = CompletableDeferred<Unit>()
        env.server.on("PATCH /v1/retirement/people/p1") {
            gate.await()
            error(HttpStatusCode.ServiceUnavailable, "internal")
        }
        val before = repo.person("p1")!!
        val call = async { repo.updatePerson("p1", before.toDraft().copy(stopWorkMonth = YearMonth(2037, 9))) }
        repo.retirement.await { it.value!!.people.single().stopWorkMonth == YearMonth(2037, 9) }
        gate.complete(Unit)
        assertIs<ApiResult.Err>(call.await())
        assertEquals(before, repo.person("p1"))
        val body = QualitySpendJson.decodeFromString(
            com.qualityspend.shared.api.UpdateRetirementPersonRequest.serializer(), env.server.bodyOf(env.server.requests.last()),
        )
        assertEquals(com.qualityspend.shared.api.UpdateRetirementPersonRequest(stopWorkMonth = "2037-09"), body)

        // The balance sheet always sends the balance (so "updated" moves) and stamps it now, optimistically.
        env.server.on("PATCH /v1/retirement/people/p1") { ok(json(personDto("p1", 0, "Matt", 100_000_00).copy(balanceUpdatedAt = "2026-12-02T18:00:01Z"))) }
        assertIs<ApiResult.Ok<*>>(repo.setBalance("p1", before.balance))
        assertEquals(
            com.qualityspend.shared.api.UpdateRetirementPersonRequest(balanceCents = 100_000_00),
            QualitySpendJson.decodeFromString(com.qualityspend.shared.api.UpdateRetirementPersonRequest.serializer(), env.server.bodyOf(env.server.requests.last())),
        )
        assertEquals(kotlin.time.Instant.parse("2026-12-02T18:00:01Z"), repo.person("p1")!!.balanceUpdatedAt)

        // Settings: optimistic, then back on failure; out of range fails without a request.
        env.server.on("PATCH /v1/retirement/settings") { error(HttpStatusCode.ServiceUnavailable, "internal") }
        val settings = repo.retirement.value.value!!.settings
        assertIs<ApiResult.Err>(repo.updateSettings(settings.copy(roiBeforeBp = 900)))
        assertEquals(settings, repo.retirement.value.value!!.settings)
        val sent = env.server.requests.size
        assertIs<AppError.Validation>((repo.updateSettings(settings.copy(roiAfterBp = 1250)) as ApiResult.Err).error)
        assertEquals(sent, env.server.requests.size)
    }

    @Test fun `adding a person waits for the server, a third fails locally, and a failed delete restores the person`() = test { env ->
        val repo = env.retirementRepo(listOf(personDto("p1", 0, "Matt")))
        repo.refresh()
        env.server.on("POST /v1/retirement/people") { ok(json(personDto("p2", 1, "Kelly")), HttpStatusCode.Created) }
        val kelly = com.qualityspend.shared.model.RetirementPersonDraft(
            "Kelly", YearMonth(1981, 7), Money(10_294_800), 400, 7_500, 400, 0, Money(41_667_281), YearMonth(2037, 7), 60, 40,
        )
        assertIs<ApiResult.Ok<*>>(repo.addPerson(kelly))
        assertEquals(listOf("Matt", "Kelly"), repo.retirement.value.value!!.people.map { it.name })

        val sent = env.server.requests.size
        assertEquals("Two people max.", (repo.addPerson(kelly.copy(name = "Sam")) as ApiResult.Err).error.message)
        assertEquals(sent, env.server.requests.size)

        val gate = CompletableDeferred<Unit>()
        env.server.on("DELETE /v1/retirement/people/p1") {
            gate.await()
            error(HttpStatusCode.ServiceUnavailable, "internal")
        }
        val call = async { repo.deletePerson("p1") }
        repo.retirement.await { it.value!!.people.map { p -> p.id } == listOf("p2") }
        gate.complete(Unit)
        assertIs<ApiResult.Err>(call.await())
        assertEquals(listOf("p1", "p2"), repo.retirement.value.value!!.people.map { it.id })
    }

    // ---------- Retirement: linked accounts (design/retirement-balances) ----------

    private fun accountDto(id: String, label: String, mask: String, cents: Long?, personId: String? = null) =
        com.qualityspend.shared.api.RetirementAccountDto(id, label, mask, "Fidelity", false, cents, "2026-12-02T15:00:00Z", false, personId)

    @Test fun `ticking an account is instant, takes the server's plan, and rolls back on failure`() = test { env ->
        val settings = com.qualityspend.shared.api.RetirementSettingsDto(700, 500, 2800)
        val matt = personDto("p1", 0, "Matt", 1_000_00)
        val kelly = personDto("p2", 1, "Kelly", 2_000_00).copy(balanceSource = "linked", accountIds = listOf("a2"), balanceCents = 500_00)
        val accounts = listOf(accountDto("a1", "401(k)", "3318", 612_400_12), accountDto("a2", "IRA", "5521", 500_00, personId = "p2"))
        env.server.on("GET /v1/retirement") { ok(json(com.qualityspend.shared.api.RetirementDto(settings, listOf(matt, kelly), null, accounts))) }
        val repo = com.qualityspend.shared.repo.RetirementRepositoryImpl(api = env.api, clock = retirementClock, coordinator = env.coordinator)
        repo.refresh()

        // A failure puts the tick and the totals back.
        val gate = CompletableDeferred<Unit>()
        env.server.on("PUT /v1/retirement/people/p1/accounts/a1") {
            gate.await()
            error(HttpStatusCode.ServiceUnavailable, "internal")
        }
        val before = repo.retirement.value.value!!
        val call = async { repo.link("p1", "a1") }
        repo.retirement.await { it.value!!.person("p1")!!.isBalanceLinked }
        assertEquals(Money(612_400_12), repo.person("p1")!!.balance)
        assertEquals("p1", repo.retirement.value.value!!.eligibleAccounts.first { it.accountId == "a1" }.personId)
        gate.complete(Unit)
        assertIs<ApiResult.Err>(call.await())
        assertEquals(before, repo.retirement.value.value)

        // A move: optimistic (Kelly typed again with a note), then the server's plan and the change for the snackbar.
        val mattLinked = matt.copy(balanceSource = "linked", accountIds = listOf("a2"), balanceCents = 500_00)
        val kellyReleased = kelly.copy(
            balanceSource = "typed", accountIds = emptyList(),
            released = com.qualityspend.shared.api.RetirementReleasedDto("2026-12-02T18:00:00Z", "moved", "IRA ••5521"),
        )
        val moveGate = CompletableDeferred<Unit>()
        env.server.on("PUT /v1/retirement/people/p1/accounts/a2") {
            moveGate.await()
            ok(json(com.qualityspend.shared.api.RetirementLinkResultDto(
                settings, listOf(mattLinked, kellyReleased), null, accounts.map { if (it.accountId == "a2") it.copy(personId = "p1") else it },
                com.qualityspend.shared.api.RetirementLinkChangeDto(movedFrom = "p2", releasedPersonId = "p2"),
            )))
        }
        val move = async { repo.link("p1", "a2") }
        repo.retirement.await { it.value!!.person("p2")!!.released != null }
        assertEquals(com.qualityspend.shared.model.RetirementReleaseKind.Moved, repo.person("p2")!!.released!!.kind)
        assertEquals(Money(500_00), repo.person("p2")!!.balance, "typed again at the total it showed")
        moveGate.complete(Unit)
        val change = (move.await() as ApiResult.Ok).value
        assertEquals(com.qualityspend.shared.model.RetirementLinkChange("p2", "p2"), change)
        assertEquals(listOf("a2"), repo.person("p1")!!.accountIds)
        assertEquals(
            "IRA ••5521 moved to Matt. Kelly's balance is typed in again.",
            com.qualityspend.shared.display.RetirementBalanceDisplay.snackbar(repo.retirement.value.value!!, "p1", "a2", change),
        )

        // A linked balance can't be typed: refused before sending.
        val sent = env.server.requests.size
        assertEquals("This balance syncs from linked accounts.", (repo.setBalance("p1", Money(1)) as ApiResult.Err).error.message)
        assertEquals(sent, env.server.requests.size)

        // Unticking the last account: typed again at once; the server's answer replaces it.
        env.server.on("DELETE /v1/retirement/people/p1/accounts/a2") {
            ok(json(com.qualityspend.shared.api.RetirementLinkResultDto(
                settings, listOf(mattLinked.copy(balanceSource = "typed", accountIds = emptyList()), kellyReleased), null, accounts.map { it.copy(personId = null) },
                com.qualityspend.shared.api.RetirementLinkChangeDto(releasedPersonId = "p1"),
            )))
        }
        val off = (repo.unlink("p1", "a2") as ApiResult.Ok).value
        assertEquals("p1", off.releasedPersonId)
        assertEquals(com.qualityspend.shared.model.RetirementBalanceSource.Typed, repo.person("p1")!!.balanceSource)
        assertEquals(Money(500_00), repo.person("p1")!!.balance)
    }

    @Test fun `ticks run one at a time - a failed first tick rolls back without touching the second`() = test { env ->
        val settings = com.qualityspend.shared.api.RetirementSettingsDto(700, 500, 2800)
        val matt = personDto("p1", 0, "Matt", 1_000_00)
        val accounts = listOf(accountDto("a1", "401(k)", "3318", 612_400_12), accountDto("a3", "IRA", "0912", 300_00))
        env.server.on("GET /v1/retirement") { ok(json(com.qualityspend.shared.api.RetirementDto(settings, listOf(matt), null, accounts))) }
        val repo = com.qualityspend.shared.repo.RetirementRepositoryImpl(api = env.api, clock = retirementClock, coordinator = env.coordinator)
        repo.refresh()
        val gate = CompletableDeferred<Unit>()
        env.server.on("PUT /v1/retirement/people/p1/accounts/a1") {
            gate.await()
            error(HttpStatusCode.ServiceUnavailable, "internal")
        }
        env.server.on("PUT /v1/retirement/people/p1/accounts/a3") {
            ok(json(com.qualityspend.shared.api.RetirementLinkResultDto(
                settings, listOf(matt.copy(balanceSource = "linked", accountIds = listOf("a3"), balanceCents = 300_00)), null,
                accounts.map { if (it.accountId == "a3") it.copy(personId = "p1") else it },
                com.qualityspend.shared.api.RetirementLinkChangeDto(),
            )))
        }
        val first = async { repo.link("p1", "a1") }
        val second = async { repo.link("p1", "a3") }
        repo.retirement.await { it.value!!.person("p1")!!.accountIds == listOf("a1") }
        gate.complete(Unit)
        assertIs<ApiResult.Err>(first.await())
        assertIs<ApiResult.Ok<*>>(second.await())
        assertEquals(listOf("a3"), repo.person("p1")!!.accountIds, "no phantom a1, and a3 survived the rollback")
        assertEquals(null, repo.retirement.value.value!!.eligibleAccounts.first { it.accountId == "a1" }.personId)
    }

    @Test fun `a 409 account_taken says who has it and refetches the plan`() = test { env ->
        val settings = com.qualityspend.shared.api.RetirementSettingsDto(700, 500, 2800)
        val people = listOf(personDto("p1", 0, "Matt", 1_000_00), personDto("p2", 1, "Kelly", 2_000_00))
        var accounts = listOf(accountDto("a1", "401(k)", "3318", 612_400_12))
        env.server.on("GET /v1/retirement") { ok(json(com.qualityspend.shared.api.RetirementDto(settings, people, null, accounts))) }
        val repo = com.qualityspend.shared.repo.RetirementRepositoryImpl(api = env.api, clock = retirementClock, coordinator = env.coordinator)
        repo.refresh()
        // Kelly's phone linked it a moment ago.
        accounts = listOf(accountDto("a1", "401(k)", "3318", 612_400_12, personId = "p2"))
        env.server.on("PUT /v1/retirement/people/p1/accounts/a1") { error(HttpStatusCode.Conflict, "account_taken", "This account was just linked to Kelly.") }
        val gets = env.server.requests.count { it.url.encodedPath == "/v1/retirement" }
        val r = repo.link("p1", "a1")
        assertEquals("This account was just linked to Kelly.", (r as ApiResult.Err).error.message)
        assertEquals(gets + 1, env.server.requests.count { it.url.encodedPath == "/v1/retirement" })
        assertEquals("p2", repo.retirement.value.value!!.eligibleAccounts.single().personId)
        assertEquals(emptyList(), repo.person("p1")!!.accountIds)
    }
}
