package com.qualityspend.shared

import com.qualityspend.shared.api.UpcomingDismissResult
import com.qualityspend.shared.api.UpcomingListDto
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeUpcoming
import com.qualityspend.shared.model.DismissedSeries
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.TransactionStore
import com.qualityspend.shared.repo.UpcomingRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.yield
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class UpcomingRepositoryTest {
    private val data = FakeQualitySpendData()

    private class TestClock(var date: LocalDate) : AppClock {
        override fun now(): Instant = Instant.parse("${date}T18:00:00Z")
        override fun today(): LocalDate = date
    }

    private class TestTicker(start: LocalDate) : LocalDateTicker {
        val day = MutableStateFlow(start)
        override val dates = day
    }

    private inner class Env(scope: CoroutineScope) {
        val server = FakeServer()
        val clock = TestClock(data.today)
        val ticker = TestTicker(data.today)
        val coordinator = CacheCoordinator()
        val store = TransactionStore()
        val repo = UpcomingRepositoryImpl(testApi(server), clock, ticker, store, coordinator, scope)

        /** GET /v1/upcoming answers the sample list for whatever `today` it was asked for. */
        var listFor: (String) -> UpcomingListDto = { today -> data.upcoming.copy(today = LocalDate.parse(today)).toDto() }
        val gets get() = server.requests.filter { it.method.value == "GET" && it.url.encodedPath == "/v1/upcoming" }

        init {
            server.on("GET /v1/upcoming") { req -> ok(json(listFor(req.url.parameters["today"]!!))) }
        }
    }

    private fun test(block: suspend TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) { block(Env(backgroundScope)) }

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    /** Like [await] but polls [StateFlow.value], so it doesn't count as someone watching the list. */
    private suspend fun <T> StateFlow<T>.poll(predicate: (T) -> Boolean): T = withContext(Dispatchers.Default) {
        withTimeout(5_000) {
            while (!predicate(value)) delay(5)
            value
        }
    }

    /** The sample list as the server sends it once Xcel Energy is hidden. */
    private fun withoutXcel(today: String) = FakeUpcoming.list(LocalDate.parse(today)).let { l ->
        l.copy(
            items = l.items.filterNot { it.id == FakeUpcoming.XCEL },
            dismissed = (l.dismissed + DismissedSeries(FakeUpcoming.XCEL, "Xcel Energy")).sortedBy { it.merchant },
        )
    }

    private fun Env.ids() = repo.list.value.value!!.items.map { it.id }
    private fun Env.hidden() = repo.list.value.value!!.dismissed.map { it.id }

    @Test fun `refresh sends the device's date and keeps the server's answer`() = test { env ->
        val r = env.repo.refresh()
        assertIs<ApiResult.Ok<*>>(r)
        assertEquals("2026-11-28", env.gets.single().url.parameters["today"])
        assertEquals(data.upcoming, env.repo.list.value.value)
        assertFalse(env.repo.isStale(data.today))
        assertTrue(env.repo.isStale(LocalDate(2026, 11, 29)))
        assertNull(env.repo.refreshIfStale())
        assertEquals(1, env.gets.size)
    }

    @Test fun `nothing cached is never stale, and refreshIfStale loads it`() = test { env ->
        assertFalse(env.repo.isStale(LocalDate(2030, 1, 1)))
        assertIs<ApiResult.Ok<*>>(env.repo.refreshIfStale())
        assertEquals(1, env.gets.size)
    }

    @Test fun `a failed refresh keeps the cached list with the error`() = test { env ->
        env.repo.refresh()
        env.server.on("GET /v1/upcoming") { error(HttpStatusCode.InternalServerError, "server", "boom") }
        assertIs<ApiResult.Err>(env.repo.refresh())
        val state = env.repo.list.value
        assertEquals(data.upcoming, state.value)
        assertEquals("Couldn't load. Try again.", state.error!!.readMessage)
        assertFalse(state.loading)
    }

    @Test fun `Not recurring hides the row at once, then refetches the server's total and card`() = test { env ->
        env.repo.refresh()
        val gate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/upcoming/${FakeUpcoming.XCEL}/dismiss") { gate.await(); ok(json(UpcomingDismissResult(FakeUpcoming.XCEL, true))) }
        // After the dismiss, the server leaves Xcel out and promotes AT&T to the card.
        env.listFor = { today ->
            withoutXcel(today).let { l -> l.copy(items = l.items.map { if (it.id == FakeUpcoming.ATT) it.copy(onCard = true) else it }) }.toDto()
        }

        val call = async { env.repo.dismiss(FakeUpcoming.XCEL) }
        env.repo.list.await { FakeUpcoming.XCEL !in it.value!!.items.map { i -> i.id } }
        assertTrue(FakeUpcoming.XCEL in env.hidden())
        assertEquals(listOf("Venmo", "Xcel Energy", "YMCA"), env.repo.list.value.value!!.dismissed.map { it.merchant })
        assertEquals(1, env.gets.size)

        gate.complete(Unit)
        assertEquals(ApiResult.Ok(Unit), call.await())
        assertEquals(2, env.gets.size)
        assertTrue(env.repo.list.value.value!!.item(FakeUpcoming.ATT)!!.onCard)
    }

    @Test fun `a failed Not recurring puts the row back where it was`() = test { env ->
        env.repo.refresh()
        val before = env.ids()
        val gate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/upcoming/${FakeUpcoming.NETFLIX}/dismiss") { gate.await(); error(HttpStatusCode.ServiceUnavailable, "server", "down") }
        val call = async { env.repo.dismiss(FakeUpcoming.NETFLIX) }
        env.repo.list.await { FakeUpcoming.NETFLIX !in it.value!!.items.map { i -> i.id } }
        gate.complete(Unit)
        val r = call.await()
        assertIs<ApiResult.Err>(r)
        assertEquals(before, env.ids())
        assertFalse(FakeUpcoming.NETFLIX in env.hidden())
        assertEquals(1, env.gets.size) // no refetch for a plain failure
    }

    @Test fun `a stale id refetches after rolling back`() = test { env ->
        env.repo.refresh()
        env.server.on("POST /v1/upcoming/${FakeUpcoming.NETFLIX}/dismiss") { error(HttpStatusCode.NotFound, "not_found", "Recurring charge not found") }
        assertIs<AppError.NotFound>((env.repo.dismiss(FakeUpcoming.NETFLIX) as ApiResult.Err).error)
        assertEquals(2, env.gets.size)
    }

    @Test fun `Undo puts the row back in place at once, a failed one hides it again`() = test { env ->
        env.repo.refresh()
        val before = env.ids()
        env.server.on("POST /v1/upcoming/${FakeUpcoming.XCEL}/dismiss") { ok(json(UpcomingDismissResult(FakeUpcoming.XCEL, true))) }
        env.listFor = { today -> withoutXcel(today).toDto() }
        env.repo.dismiss(FakeUpcoming.XCEL)
        assertFalse(FakeUpcoming.XCEL in env.ids())

        val gate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/upcoming/${FakeUpcoming.XCEL}/restore") { gate.await(); error(HttpStatusCode.ServiceUnavailable, "server", "down") }
        val call = async { env.repo.restore(FakeUpcoming.XCEL) }
        env.repo.list.await { FakeUpcoming.XCEL in it.value!!.items.map { i -> i.id } }
        assertEquals(before, env.ids())
        assertFalse(FakeUpcoming.XCEL in env.hidden())
        gate.complete(Unit)
        assertIs<ApiResult.Err>(call.await())
        assertFalse(FakeUpcoming.XCEL in env.ids())
        assertTrue(FakeUpcoming.XCEL in env.hidden())
    }

    @Test fun `Bring back drops the hidden merchant at once and refetches to show it`() = test { env ->
        env.repo.refresh()
        val staleTicks = env.store.staleTicks.value
        env.server.on("POST /v1/upcoming/${FakeUpcoming.VENMO}/restore") { ok(json(UpcomingDismissResult(FakeUpcoming.VENMO, false))) }
        assertEquals(ApiResult.Ok(Unit), env.repo.restore(FakeUpcoming.VENMO))
        assertEquals(2, env.gets.size)
        assertTrue(env.store.staleTicks.value > staleTicks) // its charges were labeled Recurring on the server
    }

    @Test fun `a refetch that started before an edit doesn't undo it`() = test { env ->
        env.repo.refresh()
        val getGate = CompletableDeferred<Unit>()
        env.server.on("GET /v1/upcoming") { req -> getGate.await(); ok(json(FakeUpcoming.list(LocalDate.parse(req.url.parameters["today"]!!)).toDto())) }
        val refetch = async { env.repo.refresh() }
        val dismissGate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/upcoming/${FakeUpcoming.XCEL}/dismiss") { dismissGate.await(); ok(json(UpcomingDismissResult(FakeUpcoming.XCEL, true))) }
        val dismiss = async { env.repo.dismiss(FakeUpcoming.XCEL) }
        env.repo.list.await { FakeUpcoming.XCEL !in it.value!!.items.map { i -> i.id } }

        getGate.complete(Unit) // the old list (with Xcel) arrives while the dismiss is in flight
        refetch.await()
        assertFalse(FakeUpcoming.XCEL in env.ids())
        env.server.on("GET /v1/upcoming") { req ->
            ok(json(withoutXcel(req.url.parameters["today"]!!).toDto()))
        }
        dismissGate.complete(Unit)
        dismiss.await()
        assertFalse(FakeUpcoming.XCEL in env.ids())
    }

    @Test fun `a date change refetches while the list is shown`() = test { env ->
        env.repo.refresh()
        val watcher = launch { env.repo.list.collect {} }
        assertEquals(1, env.gets.size) // fresh: subscribing alone doesn't fetch

        env.clock.date = LocalDate(2026, 11, 29)
        env.ticker.day.value = env.clock.date
        env.repo.list.poll { it.value?.today == LocalDate(2026, 11, 29) && !it.loading }
        assertEquals("2026-11-29", env.gets.last().url.parameters["today"])
        assertEquals(2, env.gets.size)
        watcher.cancelAndJoin()
        yield() // let the repository see that nobody watches any more

        // Nobody watching: the date moves, nothing is fetched until someone shows the list again.
        env.clock.date = LocalDate(2026, 11, 30)
        env.ticker.day.value = env.clock.date
        assertEquals(2, env.gets.size)
        assertTrue(env.repo.isStale(env.clock.date))
        val again = launch { env.repo.list.collect {} }
        val second = launch { env.repo.list.collect {} } // a second screen doesn't fetch again
        env.repo.list.poll { it.value?.today == LocalDate(2026, 11, 30) && !it.loading }
        assertEquals(3, env.gets.size)
        again.cancel()
        second.cancel()
    }

    @Test fun `data changes refetch a loaded list`() = test { env ->
        env.coordinator.dataChanged()
        assertEquals(0, env.gets.size) // nothing loaded yet: nothing to refresh
        env.repo.refresh()
        env.coordinator.dataChanged()
        env.repo.list.await { !it.loading }
        assertEquals(2, env.gets.size)
    }

    @Test fun `sign-out clears the list`() = test { env ->
        env.repo.refresh()
        env.coordinator.clearAll()
        assertNull(env.repo.list.value.value)
    }

    @Test fun `charges go into the shared transaction cache`() = test { env ->
        env.server.on("GET /v1/upcoming/${FakeUpcoming.NETFLIX}/charges") { req ->
            assertEquals("2026-11-28", req.url.parameters["today"])
            ok(json(listOf(sampleTxnDto("n1", merchant = "Netflix", date = "2026-11-01", cents = 1549))))
        }
        val r = env.repo.charges(FakeUpcoming.NETFLIX) as ApiResult.Ok
        assertEquals(listOf("n1"), r.value.map { it.id })
        assertEquals("Netflix", env.store["n1"]!!.merchant)
    }

    @Test fun `the fake hides and brings back like the server`() = runTest {
        val b = FakeBackend(data)
        val repo = b.upcoming
        assertEquals(listOf(FakeUpcoming.SPOTIFY, FakeUpcoming.DAYCARE, FakeUpcoming.NETFLIX, FakeUpcoming.XCEL), repo.list.value.value!!.cardItems.map { it.id })
        repo.dismiss(FakeUpcoming.XCEL)
        val l = repo.list.value.value!!
        assertEquals(listOf(FakeUpcoming.SPOTIFY, FakeUpcoming.DAYCARE, FakeUpcoming.NETFLIX, FakeUpcoming.ATT), l.cardItems.map { it.id })
        assertEquals(235649L - 8400L, l.total.cents)
        assertEquals(listOf("Venmo", "Xcel Energy", "YMCA"), l.dismissed.map { it.merchant })
        repo.restore(FakeUpcoming.XCEL)
        assertEquals(data.upcoming, repo.list.value.value)
        b.failNext = AppError.Offline
        assertIs<ApiResult.Err>(repo.dismiss(FakeUpcoming.XCEL))
        assertEquals(data.upcoming, repo.list.value.value)
        repo.restore(FakeUpcoming.VENMO)
        assertEquals(listOf("YMCA"), repo.list.value.value!!.dismissed.map { it.merchant })
    }

    @Test fun `bringing a merchant back labels its charges, so an open bulk Undo closes - hiding one doesn't`() = test { env ->
        val undo = com.qualityspend.shared.repo.BulkUndo(emptyList(), reload = false)
        env.store.bulk.finish(env.store.bulk.begin(emptyList()), undo)
        env.server.on("POST /v1/upcoming/${FakeUpcoming.XCEL}/dismiss") { ok(json(UpcomingDismissResult(FakeUpcoming.XCEL, dismissed = true))) }
        env.server.on("POST /v1/upcoming/${FakeUpcoming.XCEL}/restore") { ok(json(UpcomingDismissResult(FakeUpcoming.XCEL, dismissed = false))) }
        assertIs<ApiResult.Ok<*>>(env.repo.dismiss(FakeUpcoming.XCEL))
        assertEquals(undo, env.store.bulk.open.value)
        assertIs<ApiResult.Ok<*>>(env.repo.restore(FakeUpcoming.XCEL))
        assertNull(env.store.bulk.open.value)
    }
}
