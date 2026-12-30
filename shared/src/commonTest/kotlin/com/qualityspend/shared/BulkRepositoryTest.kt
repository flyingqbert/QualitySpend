package com.qualityspend.shared

import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.BulkUpdateResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.RestoreTransactionsRequest
import com.qualityspend.shared.api.RestoreTransactionsResponse
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionFilterDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionSnapshotDto
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.repo.BulkChange
import com.qualityspend.shared.repo.BulkOutcome
import com.qualityspend.shared.repo.BulkTarget
import com.qualityspend.shared.repo.BulkUndo
import com.qualityspend.shared.repo.BulkUndone
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.CategoriesRepositoryImpl
import com.qualityspend.shared.repo.RulesRepositoryImpl
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionStore
import com.qualityspend.shared.repo.TransactionsRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Changing several purchases at once, Undo and what closes it, and lists that reload to the depth they had. */
@OptIn(ExperimentalCoroutinesApi::class)
class BulkRepositoryTest {

    private class Env(scope: CoroutineScope) {
        val server = FakeServer()
        val api = testApi(server)
        val store = TransactionStore()
        val coordinator = CacheCoordinator()
        val txns = TransactionsRepositoryImpl(api, store, coordinator, scope)
        val rules = RulesRepositoryImpl(api, store, coordinator)
        val categories = CategoriesRepositoryImpl(api, store, coordinator, scope)

        fun cache(vararg rows: TransactionDto) = store.putAll(rows.map { it.toDomain() })
        fun row(id: String) = store[id]!!
        fun sent(path: String) = server.requests.filter { it.url.encodedPath == path }.map { server.bodyOf(it) }
        fun bulkSent() = sent("/v1/transactions/bulk").map { QualitySpendJson.decodeFromString(BulkTransactionUpdate.serializer(), it) }

        /** Answers bulk calls with [previous] once [gate] opens. */
        fun serveBulk(vararg previous: TransactionDto, splitsKept: Int = 0, reviewed: Int = 0, gate: CompletableDeferred<Unit>? = null) =
            server.on("POST /v1/transactions/bulk") {
                gate?.await()
                ok(json(BulkUpdateResponse(previous.size, previous.map { it.snapshot() }, splitsKept, reviewed)))
            }

        /** An edit of one row, as the server returns it. */
        fun servePatch(row: TransactionDto) = server.on("PATCH /v1/transactions/${row.id}") { ok(json(row)) }
        fun serveRulesAndMerge() {
            server.on("POST /v1/rules/apply") { ok("""{"matched":1,"updated":1}""") }
            server.on("POST /v1/categories/cat-old/merge") { ok("", HttpStatusCode.NoContent) }
        }
    }

    private fun test(block: suspend TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) { block(Env(backgroundScope)) }

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private suspend fun until(what: () -> Boolean) = withContext(Dispatchers.Default) { withTimeout(5_000) { while (!what()) delay(5) } }

    /** Starts [call] and waits until its request is at the server (where a gate holds it), so its optimistic part is done. */
    private suspend fun <T> TestScope.saving(env: Env, call: suspend () -> T): Deferred<T> {
        val before = env.server.requests.size
        return async { call() }.also { until { env.server.requests.size > before } }
    }

    private fun <T> ApiResult<T>.value(): T = (this as ApiResult.Ok).value
    private fun ApiResult<*>.error(): AppError = (this as ApiResult.Err).error

    private val a = sampleTxnDto("a", categoryId = "cat-dining", source = "rule").copy(labelIds = listOf("lbl-trip"))
    private val b = sampleTxnDto("b", categoryId = null, source = "none", needsReview = false)
    private val c = sampleTxnDto("c")
    private val split = sampleTxnDto("s", categoryId = "cat-household").copy(splits = listOf(SplitDto("cat-household", 600), SplitDto("cat-kids", 400)))

    private val file = BulkChange.SetCategory("cat-groceries")
    private val rowsAb = BulkTarget.Rows(listOf("a", "b"))
    private fun TransactionDto.filed() = copy(categoryId = "cat-groceries", categorySource = "manual", needsReview = false)

    /** A bulk change of a and b that can be undone. */
    private suspend fun Env.filedAb(): BulkUndo {
        cache(a, b, c)
        serveBulk(a, b, reviewed = 1)
        return assertNotNull(txns.bulkUpdate(rowsAb, file).value().undo)
    }

    @Test fun `a bulk category shows at once, reviews, skips split purchases, and passes the server's numbers on`() = test { env ->
        env.cache(a, b, split)
        val gate = CompletableDeferred<Unit>()
        env.serveBulk(a, b, splitsKept = 1, reviewed = 1, gate = gate)
        var changed = 0
        env.coordinator.onDataChanged { changed++ }
        val call = saving(env) { env.txns.bulkUpdate(BulkTarget.Rows(listOf("a", "b", "s")), file) }
        assertEquals(listOf(a, b).map { it.filed().toDomain() }, listOf(env.row("a"), env.row("b")))
        assertEquals(split.toDomain(), env.row("s"), "never un-split, filed or reviewed")
        assertEquals(0, changed)
        gate.complete(Unit)
        val done = call.await().value()
        assertEquals(BulkOutcome(updated = 2, reviewed = 1, splitsKept = 1, undo = done.undo), done)
        assertSame(done.undo, env.txns.openBulkUndo.value)
        assertEquals(1, changed)
        assertEquals(split.toDomain(), env.row("s"))
        assertEquals(BulkTransactionUpdate(ids = listOf("a", "b", "s"), categoryId = "cat-groceries", markReviewed = true), env.bulkSent().single())
    }

    @Test fun `labels are added and removed on every row, split ones too, and nothing is reviewed`() = test { env ->
        env.cache(a, split)
        env.serveBulk(a, split)
        val target = BulkTarget.Rows(listOf("a", "s"))
        env.txns.bulkUpdate(target, BulkChange.AddLabel("lbl-kids")).value()
        assertEquals(listOf("lbl-trip", "lbl-kids"), env.row("a").labelIds)
        assertEquals(split.copy(labelIds = listOf("lbl-kids")).toDomain(), env.row("s"))
        env.txns.bulkUpdate(target, BulkChange.RemoveLabel("lbl-trip")).value()
        assertEquals(listOf("lbl-kids"), env.row("a").labelIds)
        assertTrue(env.row("a").needsReview)
        assertEquals(
            listOf(BulkTransactionUpdate(ids = target.ids, addLabelIds = listOf("lbl-kids")), BulkTransactionUpdate(ids = target.ids, removeLabelIds = listOf("lbl-trip"))),
            env.bulkSent(),
        )
    }

    @Test fun `only split purchases - nothing to undo, and one split only on the server goes back`() = test { env ->
        env.cache(a)
        env.serveBulk(splitsKept = 1) // split on the web since this copy was loaded
        val done = env.txns.bulkUpdate(BulkTarget.Rows(listOf("a")), file).value()
        assertEquals(BulkOutcome(0, 0, 1, null), done)
        assertNull(env.txns.openBulkUndo.value)
        assertEquals(a.toDomain(), env.row("a"))
    }

    @Test fun `a failed bulk change rolls back, but a newer edit stays`() = test { env ->
        env.cache(a, b)
        val gate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/transactions/bulk") { gate.await(); error(HttpStatusCode.InternalServerError, "internal") }
        val noted = b.filed().copy(note = "mine")
        env.servePatch(noted)
        val call = saving(env) { env.txns.bulkUpdate(rowsAb, file) }
        env.txns.setNote("b", "mine").value()
        gate.complete(Unit)
        assertIs<AppError.Server>(call.await().error())
        assertEquals(a.toDomain(), env.row("a"))
        assertEquals(noted.toDomain(), env.row("b"))
        assertNull(env.txns.openBulkUndo.value)
    }

    @Test fun `a reload while saving doesn't leave the old rows`() = test { env ->
        env.cache(a, b)
        val gate = CompletableDeferred<Unit>()
        env.serveBulk(a, b, gate = gate)
        val call = saving(env) { env.txns.bulkUpdate(rowsAb, file) }
        env.cache(a, b) // a reload read them before the change landed
        gate.complete(Unit)
        call.await().value()
        assertEquals(listOf(a, b).map { it.filed().toDomain() }, listOf(env.row("a"), env.row("b")))
    }

    @Test fun `all matching sends the filter and count, changes only the loaded rows first, then reloads`() = test { env ->
        val otherAccount = sampleTxnDto("other").copy(accountId = "acc-2")
        val otherSearch = sampleTxnDto("cub", merchant = "Cub")
        val unloaded = sampleTxnDto("far")
        env.cache(a, otherAccount, otherSearch, unloaded)
        val gate = CompletableDeferred<Unit>()
        env.serveBulk(a, unloaded, sampleTxnDto("never-seen"), reviewed = 3, gate = gate)
        val filter = TransactionFilter(accountId = "acc-1", search = "store", needsReview = true, overviewOnly = true)
        val stale = env.store.staleTicks.value
        val call = saving(env) { env.txns.bulkUpdate(BulkTarget.Matching(filter, expectedCount = 3, loadedIds = listOf("a")), file) }
        assertEquals(a.filed().toDomain(), env.row("a"))
        for (row in listOf(otherAccount, otherSearch, unloaded)) assertEquals(row.toDomain(), env.row(row.id), "not known to match")
        gate.complete(Unit)
        assertEquals(3, call.await().value().updated)
        assertEquals(unloaded.filed().toDomain(), env.row("far"), "named by the server")
        for (row in listOf(otherAccount, otherSearch)) assertEquals(row.toDomain(), env.row(row.id))
        assertEquals(stale + 1, env.store.staleTicks.value)
        assertEquals(
            BulkTransactionUpdate(
                filter = TransactionFilterDto(accountId = "acc-1", search = "store", needsReview = true, overview = true),
                categoryId = "cat-groceries", markReviewed = true, expectedCount = 3,
            ),
            env.bulkSent().single(),
        )
    }

    @Test fun `a changed count is typed, rolls back and reloads the lists`() = test { env ->
        env.cache(a)
        val sentence = "The list changed: 215 transactions match now, not 214. Check it and try again."
        env.server.on("POST /v1/transactions/bulk") { error(HttpStatusCode.Conflict, "count_changed", sentence) }
        val stale = env.store.staleTicks.value
        val e = env.txns.bulkUpdate(BulkTarget.Matching(TransactionFilter(), 214, listOf("a")), file).error()
        assertEquals(AppError.CountChanged(sentence), e)
        assertEquals(a.toDomain(), env.row("a"))
        assertEquals(stale + 1, env.store.staleTicks.value)
    }

    @Test fun `a row that's gone is said in our words and the lists reload`() = test { env ->
        env.cache(a, b)
        env.server.on("POST /v1/transactions/bulk") { ok("""{"code":"bad_request","message":"Unknown transaction in ids","field":"ids"}""", HttpStatusCode.BadRequest) }
        val stale = env.store.staleTicks.value
        assertEquals(AppError.NotFound(BulkDisplay.ROWS_GONE), env.txns.bulkUpdate(rowsAb, file).error())
        assertEquals(listOf(a.toDomain(), b.toDomain()), listOf(env.row("a"), env.row("b")))
        assertEquals(stale + 1, env.store.staleTicks.value)
    }

    // ---------- Undo ----------

    @Test fun `Undo puts category, source, review and labels back at once, then the server's rows win`() = test { env ->
        val undo = env.filedAb()
        val gate = CompletableDeferred<Unit>()
        val fresh = b.copy(note = "from the server")
        env.server.on("POST /v1/transactions/restore") { gate.await(); ok(json(RestoreTransactionsResponse(2, 0, listOf(a, fresh)))) }
        val stale = env.store.staleTicks.value
        val call = saving(env) { env.txns.undoBulk(undo) }
        assertEquals(a.toDomain(), env.row("a"))
        assertEquals(CategorySource.Rule, env.row("a").categorySource)
        assertEquals(b.toDomain(), env.row("b"))
        gate.complete(Unit)
        assertEquals(BulkUndone(2, 0), call.await().value())
        assertEquals(fresh.toDomain(), env.row("b"))
        assertEquals(stale, env.store.staleTicks.value, "every row is still in its lists")
        val sent = QualitySpendJson.decodeFromString(RestoreTransactionsRequest.serializer(), env.sent("/v1/transactions/restore").single())
        assertEquals(listOf(a.snapshot(), b.snapshot()), sent.items)
        // Once only.
        assertEquals(AppError.NotFound(BulkDisplay.UNDO_CLOSED), env.txns.undoBulk(undo).error())
        assertEquals(1, env.sent("/v1/transactions/restore").size)
    }

    @Test fun `Undo - a skipped row keeps the change and lists reload, a failed one keeps it all`() = test { env ->
        val undo = env.filedAb()
        env.server.on("POST /v1/transactions/restore") { ok(json(RestoreTransactionsResponse(1, 1, listOf(a)))) }
        val stale = env.store.staleTicks.value
        assertEquals(BulkUndone(1, 1), env.txns.undoBulk(undo).value())
        assertEquals(a.toDomain(), env.row("a"))
        assertEquals(b.filed().toDomain(), env.row("b"))
        assertEquals(stale + 1, env.store.staleTicks.value)

        val again = env.filedAb()
        env.server.on("POST /v1/transactions/restore") { error(HttpStatusCode.InternalServerError, "internal") }
        assertIs<AppError.Server>(env.txns.undoBulk(again).error())
        assertEquals(listOf(a, b).map { it.filed().toDomain() }, listOf(env.row("a"), env.row("b")))
    }

    @Test fun `Undo of all matching, or after a list reloaded without its rows, reloads the lists`() = test { env ->
        env.server.on("POST /v1/transactions/restore") { ok(json(RestoreTransactionsResponse(1, 0, listOf(a)))) }
        env.cache(a)
        env.serveBulk(a)
        val all = env.txns.bulkUpdate(BulkTarget.Matching(TransactionFilter(), 1, listOf("a")), file).value().undo!!
        var stale = env.store.staleTicks.value
        env.txns.undoBulk(all).value()
        assertEquals(stale + 1, env.store.staleTicks.value)

        // Needs review reloads after the change: a is reviewed, so it isn't in it. Undo brings it back.
        var queue = listOf(a)
        env.server.on("GET /v1/transactions") { ok(json(TransactionPage(queue, null))) }
        val pager = env.watched(TransactionFilter(needsReview = true))
        val undo = env.txns.bulkUpdate(BulkTarget.Rows(listOf("a")), file).value().undo!!
        queue = emptyList()
        pager.refresh()
        assertTrue(pager.state.await { it.loaded && !it.loading && it.items.isEmpty() }.endReached)
        stale = env.store.staleTicks.value
        queue = listOf(a)
        env.txns.undoBulk(undo).value()
        assertEquals(stale + 1, env.store.staleTicks.value)
        pager.state.await { s -> s.items.map { it.id } == listOf("a") }
    }

    @Test fun `Undo closes at the next edit of one of its rows, even one that fails, not at an unrelated edit or a sync`() = test { env ->
        val undo = env.filedAb()
        env.servePatch(c)
        env.txns.setNote("c", "unrelated").value()
        env.store.markStale() // a sync
        assertSame(undo, env.txns.openBulkUndo.value)
        env.server.on("PATCH /v1/transactions/a") { error(HttpStatusCode.InternalServerError, "internal") }
        env.txns.setNote("a", "x").error()
        assertNull(env.txns.openBulkUndo.value)
        assertEquals(AppError.NotFound(BulkDisplay.UNDO_CLOSED), env.txns.undoBulk(undo).error())
        assertTrue(env.sent("/v1/transactions/restore").isEmpty(), "nothing is sent")
    }

    @Test fun `a second bulk change, a rule run, a merge and sign-out close Undo`() = test { env ->
        env.serveRulesAndMerge()
        val first = env.filedAb()
        env.serveBulk(a.filed())
        val second = env.txns.bulkUpdate(BulkTarget.Rows(listOf("a")), BulkChange.AddLabel("lbl-kids")).value().undo
        assertSame(second, env.txns.openBulkUndo.value)
        assertEquals(AppError.NotFound(BulkDisplay.UNDO_CLOSED), env.txns.undoBulk(first).error())

        env.filedAb()
        env.rules.applyAll().value()
        assertNull(env.txns.openBulkUndo.value)
        env.filedAb()
        env.categories.merge("cat-old", "cat-groceries").value()
        assertNull(env.txns.openBulkUndo.value)
        env.filedAb()
        env.coordinator.clearAll()
        assertNull(env.txns.openBulkUndo.value)
    }

    @Test fun `an edit while the bulk change is saving stays, and there's no Undo`() = test { env ->
        env.cache(a, b)
        val gate = CompletableDeferred<Unit>()
        env.serveBulk(a, b, gate = gate)
        val mine = b.copy(categoryId = "cat-kids", categorySource = "manual", needsReview = false)
        env.servePatch(mine)
        val call = saving(env) { env.txns.bulkUpdate(rowsAb, file) }
        env.txns.categorize("b", "cat-kids").value()
        gate.complete(Unit)
        val done = call.await().value()
        assertEquals(2, done.updated)
        assertNull(done.undo)
        assertNull(env.txns.openBulkUndo.value)
        assertEquals(mine.toDomain(), env.row("b"))
        assertEquals(a.filed().toDomain(), env.row("a"))
    }

    @Test fun `a rule run or a merge while saving means no Undo, an unrelated edit keeps it`() = test { env ->
        env.serveRulesAndMerge()
        env.servePatch(c)
        suspend fun undoAfter(meanwhile: suspend () -> Unit): BulkUndo? {
            env.cache(a, b, c)
            val gate = CompletableDeferred<Unit>()
            env.serveBulk(a, b, gate = gate)
            val call = saving(env) { env.txns.bulkUpdate(rowsAb, file) }
            meanwhile()
            gate.complete(Unit)
            return call.await().value().undo.also { assertSame(it, env.txns.openBulkUndo.value) }
        }
        assertNull(undoAfter { env.rules.applyAll().value() })
        assertNull(undoAfter { env.categories.merge("cat-old", "cat-groceries").value() })
        assertNotNull(undoAfter { env.txns.setNote("c", "unrelated").value() })
    }

    // ---------- keepDepth ----------

    /** A server list of [ids] (newest first), any page size, the cursor being the offset. [failAt]: that offset fails. */
    private class ServerList(var ids: List<String>, var failAt: Int? = null)

    private fun txnAt(n: Int) = "t" + n.toString().padStart(4, '0')

    private fun Env.serveList(list: ServerList) = server.on("GET /v1/transactions") { req ->
        val from = req.url.parameters["cursor"]?.toInt() ?: 0
        val limit = req.url.parameters["limit"]!!.toInt()
        if (list.failAt == from) return@on error(HttpStatusCode.InternalServerError, "internal")
        ok(json(TransactionPage(list.ids.drop(from).take(limit).map { sampleTxnDto(it) }, (from + limit).takeIf { it < list.ids.size }?.toString())))
    }

    private suspend fun Env.watched(filter: TransactionFilter): TransactionPager {
        val pager = txns.pager(filter)
        pager.refresh()
        return pager
    }

    @Test fun `keepDepth reloads as deep as the list was, new rows on top included, and swaps once`() = test { env ->
        val list = ServerList((900 downTo 1).map(::txnAt)) // same day: newest id first
        env.serveList(list)
        val pager = env.watched(TransactionFilter(pageSize = 150))
        backgroundScope.launch { pager.state.collect {} }
        pager.loadMore()
        pager.loadMore()
        assertEquals(450, pager.state.await { it.items.size == 450 }.items.size)

        pager.keepDepth = true
        val sizes = mutableListOf<Int>()
        backgroundScope.launch { pager.state.collect { sizes += it.items.size } }
        val before = env.server.requests.size
        list.ids = listOf(txnAt(902), txnAt(901)) + list.ids
        pager.refresh()
        val deep = pager.state.await { it.items.firstOrNull()?.id == txnAt(902) }
        assertEquals(listOf("200", "200", "200"), env.server.requests.drop(before).map { it.url.parameters["limit"] })
        assertEquals(600, deep.items.size)
        assertTrue(deep.items.any { it.id == txnAt(451) }, "the oldest row loaded before")
        assertFalse(deep.endReached)
        until { sizes.last() == 600 }
        assertEquals(setOf(450, 600), sizes.toSet(), "never the first page alone")
        // Paging goes on from there, in the list's own page size.
        pager.loadMore()
        assertEquals(750, pager.state.await { it.items.size > 600 }.items.size)

        pager.keepDepth = false
        pager.refresh()
        assertEquals(150, pager.state.await { it.items.size < 750 }.items.size)
    }

    @Test fun `keepDepth keeps the old list when a later page fails, and stops at the end of a shorter one`() = test { env ->
        val list = ServerList((450 downTo 1).map(::txnAt))
        env.serveList(list)
        val pager = env.watched(TransactionFilter(pageSize = 150))
        backgroundScope.launch { pager.state.collect {} }
        pager.loadMore()
        pager.loadMore()
        val old = pager.state.await { it.items.size == 450 }.items
        pager.keepDepth = true

        list.failAt = 200
        pager.refresh()
        val failed = pager.state.await { it.error != null }
        assertEquals(old, failed.items)
        assertTrue(failed.loaded)

        list.failAt = null
        list.ids = list.ids.filterIndexed { i, _ -> i % 2 == 0 }.dropLast(5) // the oldest is gone too
        pager.refresh()
        val shorter = pager.state.await { it.error == null && !it.loading && it.items.size < 450 }
        assertEquals(list.ids, shorter.items.map { it.id })
        assertTrue(shorter.endReached)
    }
}

private fun TransactionDto.snapshot() = TransactionSnapshotDto(id, categoryId, categorySource, "rule-1".takeIf { categorySource == "rule" }, excluded, needsReview, labelIds)
