package com.qualityspend.shared

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.Plan529Dto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.ConnectionsRepositoryImpl
import com.qualityspend.shared.repo.TransactionStore
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.YearMonth
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 529 plan saves (projection.md §7.2): full plan each time, optimistic, serialized per account, latest wins. */
class Plan529RepositoryTest {
    private val p0 = Plan529(600, 25_000, YearMonth(2031, 8), 4)
    private val p1 = p0.copy(drawYears = 5)
    private val p2 = p0.copy(drawYears = 6)
    private val p3 = p0.copy(drawYears = 7)

    private fun Plan529.dto() = Plan529Dto(growthBp, monthlyContributionCents, drawStartMonth.toString(), drawYears)

    private class Env {
        val server = FakeServer()
        val connections = ConnectionsRepositoryImpl(testApi(server), TransactionStore(), CacheCoordinator(), CoroutineScope(SupervisorJob()))
        /** Each PATCH, in order: what to answer (true = ok with the body's plan) and the gate it waits for first. */
        val answers = ArrayList<Pair<Boolean, CompletableDeferred<Unit>?>>()
        val arrived = ArrayList<CompletableDeferred<Unit>>()
        @Volatile var calls = 0
    }

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private fun Env.plan() = connections.connections.value.value!!.single().accounts.single().plan529

    private fun Env.bodies() = server.requests.filter { it.method.value == "PATCH" }
        .map { QualitySpendJson.decodeFromString(AccountUpdate.serializer(), server.bodyOf(it)) }

    private fun test(start: Plan529?, block: suspend kotlinx.coroutines.test.TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val env = Env()
        repeat(4) { env.arrived += CompletableDeferred() }
        env.server.on("GET /v1/connections") {
            ok(json(listOf(ConnectionDto("item-529", "Plan", "connected", null, false, listOf(AccountDto("acc-529", "Kids 529", "5521", "investment", "529", plan529 = start?.dto()))))))
        }
        env.server.on("PATCH /v1/accounts/acc-529") { req ->
            val i = env.calls++
            env.arrived[i].complete(Unit)
            val (succeed, gate) = env.answers[i]
            gate?.await()
            if (succeed) {
                val body = QualitySpendJson.decodeFromString(AccountUpdate.serializer(), env.server.bodyOf(req))
                ok(json(AccountDto("acc-529", "Kids 529", "5521", "investment", "529", plan529 = body.plan529)))
            } else {
                error(HttpStatusCode.ServiceUnavailable, "unavailable", "Couldn't save. Try again.")
            }
        }
        env.connections.refresh()
        block(env)
    }

    /** Every distinct plan the flow showed, in order. */
    private fun kotlinx.coroutines.test.TestScope.record(env: Env): MutableStateFlow<List<Plan529?>> {
        val seen = MutableStateFlow<List<Plan529?>>(emptyList())
        backgroundScope.launch(Dispatchers.Default) {
            env.connections.connections.collect { l ->
                val p = l.value?.single()?.accounts?.single()?.plan529
                seen.update { if (it.isNotEmpty() && it.last() == p) it else it + p }
            }
        }
        return seen
    }

    @Test fun `first setup sends the full default plan and shows it at once`() = test(start = null) { env ->
        val gate = CompletableDeferred<Unit>()
        env.answers += true to gate
        val call = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p0) }
        env.connections.connections.await { it.value!!.single().accounts.single().plan529 == p0 }
        gate.complete(Unit)
        assertIs<ApiResult.Ok<Unit>>(call.await())
        assertEquals(listOf(AccountUpdate(plan529 = p0.dto())), env.bodies())
        assertEquals(p0, env.plan())
    }

    @Test fun `two rapid saves, the first fails - ends on the second with no rollback flash`() = test(start = p0) { env ->
        val seen = record(env)
        val gate = CompletableDeferred<Unit>()
        env.answers += false to gate
        env.answers += true to null
        val a = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p1) }
        env.arrived[0].await()
        val b = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p2) }
        env.connections.connections.await { it.value!!.single().accounts.single().plan529 == p2 }
        gate.complete(Unit)
        // The first failure is settled by the newer save: no error of its own.
        assertIs<ApiResult.Ok<Unit>>(a.await())
        assertIs<ApiResult.Ok<Unit>>(b.await())
        assertEquals(p2, env.plan())
        assertEquals(listOf(p1, p2), env.bodies().map { it.plan529 }.map { d -> d?.let { Plan529(it.growthBp, it.monthlyContributionCents, YearMonth.parse(it.drawStartMonth), it.drawYears) } })
        val shown = seen.value
        assertEquals(p2, shown.last())
        assertTrue(shown.indexOf(p2) == shown.lastIndex, "rolled back after p2: $shown")
    }

    @Test fun `the second fails after the first succeeded - rolls back to the first`() = test(start = p0) { env ->
        val gate = CompletableDeferred<Unit>()
        env.answers += true to gate
        env.answers += false to null
        val a = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p1) }
        env.arrived[0].await()
        val b = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p2) }
        env.connections.connections.await { it.value!!.single().accounts.single().plan529 == p2 }
        gate.complete(Unit)
        assertIs<ApiResult.Ok<Unit>>(a.await())
        val r = b.await()
        assertIs<ApiResult.Err>(r)
        assertEquals(p1, env.plan())
    }

    @Test fun `both fail - rolls back to the original`() = test(start = p0) { env ->
        val gate = CompletableDeferred<Unit>()
        env.answers += false to gate
        env.answers += false to null
        val a = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p1) }
        env.arrived[0].await()
        val b = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p2) }
        env.connections.connections.await { it.value!!.single().accounts.single().plan529 == p2 }
        gate.complete(Unit)
        assertIs<ApiResult.Ok<Unit>>(a.await())
        assertIs<ApiResult.Err>(b.await())
        assertEquals(p0, env.plan())
    }

    @Test fun `an edit made while one is queued replaces it - only the newest is sent next`() = test(start = p0) { env ->
        val gate = CompletableDeferred<Unit>()
        env.answers += true to gate
        env.answers += true to null
        val a = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p1) }
        env.arrived[0].await()
        val b = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p2) }
        env.connections.connections.await { it.value!!.single().accounts.single().plan529 == p2 }
        val c = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p3) }
        env.connections.connections.await { it.value!!.single().accounts.single().plan529 == p3 }
        gate.complete(Unit)
        listOf(a, b, c).forEach { assertIs<ApiResult.Ok<Unit>>(it.await()) }
        assertEquals(listOf(p1.dto(), p3.dto()), env.bodies().map { it.plan529 })
        assertEquals(p3, env.plan())
    }

    @Test fun `a refresh while a save is pending keeps the optimistic plan`() = test(start = p0) { env ->
        val gate = CompletableDeferred<Unit>()
        env.answers += true to gate
        val a = async(Dispatchers.Default) { env.connections.setPlan529("acc-529", p1) }
        env.arrived[0].await()
        env.connections.refresh()
        assertEquals(p1, env.plan())
        gate.complete(Unit)
        assertIs<ApiResult.Ok<Unit>>(a.await())
        assertEquals(p1, env.plan())
    }

    private fun Env.serveConnections(plan: Plan529?, gate: CompletableDeferred<Unit>? = null, arrived: CompletableDeferred<Unit>? = null) {
        server.on("GET /v1/connections") {
            arrived?.complete(Unit)
            gate?.await()
            ok(json(listOf(ConnectionDto("item-529", "Plan", "connected", null, false, listOf(AccountDto("acc-529", "Kids 529", "5521", "investment", "529", plan529 = plan?.dto()))))))
        }
    }

    @Test fun `a refresh fetched before a save confirmed doesn't bring back the older plan`() = test(start = p0) { env ->
        // The server answers with p0 (read before the save), but that answer lands after p1 was confirmed.
        val getGate = CompletableDeferred<Unit>()
        val getArrived = CompletableDeferred<Unit>()
        env.serveConnections(p0, getGate, getArrived)
        val refresh = async(Dispatchers.Default) { env.connections.refresh() }
        getArrived.await()
        env.answers += true to null
        assertIs<ApiResult.Ok<Unit>>(env.connections.setPlan529("acc-529", p1))
        assertEquals(p1, env.plan())
        getGate.complete(Unit)
        assertIs<ApiResult.Ok<*>>(refresh.await())
        assertEquals(p1, env.plan())
    }

    @Test fun `a refresh started after a save completed takes the server's plan`() = test(start = p0) { env ->
        env.answers += true to null
        assertIs<ApiResult.Ok<Unit>>(env.connections.setPlan529("acc-529", p1))
        // Changed on another device since.
        env.serveConnections(p2)
        env.connections.refresh()
        assertEquals(p2, env.plan())
    }

    @Test fun `saving a plan for an account that isn't there is NotFound`() = test(start = p0) { env ->
        val r = env.connections.setPlan529("acc-gone", p1)
        assertIs<ApiResult.Err>(r)
        assertIs<com.qualityspend.shared.core.AppError.NotFound>(r.error)
        assertTrue(env.bodies().isEmpty())
        assertEquals(p0, env.plan())
    }

    @Test fun `clearing sends clearPlan529`() = test(start = p0) { env ->
        env.answers += true to null
        assertIs<ApiResult.Ok<Unit>>(env.connections.setPlan529("acc-529", null))
        assertEquals(listOf(AccountUpdate(clearPlan529 = true)), env.bodies())
        assertNull(env.plan())
    }
}
