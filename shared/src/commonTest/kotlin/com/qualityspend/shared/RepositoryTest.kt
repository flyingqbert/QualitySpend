package com.qualityspend.shared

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
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.model.toDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryTest {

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
        val connections = ConnectionsRepositoryImpl(api, store, coordinator)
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
        withContext(Dispatchers.Default) { delay(200) }
        assertEquals(1, env.server.requests.size) // nothing reloads while unwatched
        // Back on screen: it reloads instead of showing the old "Needs review".
        backgroundScope.launch { pager.state.collect {} }
        pager.state.await { s -> s.items.singleOrNull()?.needsReview == false }
        assertEquals(2, env.server.requests.size)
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
}
