package com.qualityspend.shared

import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.prefs.MemoryPendingGuidesStore
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.SessionEvents
import com.qualityspend.shared.repo.SessionRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** `SessionRepository.markGuideSeen` under design/onboarding/plan.md §1.3 and §7.1. */
class GuideSeenTest {
    private val welcome = Me.GUIDE_WELCOME

    private inner class Env(val pending: MemoryPendingGuidesStore = MemoryPendingGuidesStore(), seen: List<String>? = emptyList()) {
        val server = FakeServer().apply { on("GET /v1/me") { ok(json(MeResponse("u", null, null, "d", seenGuides = seen))) } }
        val coordinator = CacheCoordinator()
        val session = SessionRepositoryImpl(testApi(server), coordinator, SessionEvents(), pendingGuides = pending)
        fun puts() = server.requests.count { it.method.value == "PUT" && it.url.encodedPath == "/v1/me/guides/$welcome" }
        fun seen() = session.me.value.value!!.seenGuides
        fun answer(status: HttpStatusCode, code: String = "oops") =
            server.on("PUT /v1/me/guides/$welcome") { if (status.value < 300) ok("", status) else error(status, code) }
    }

    @Test fun `2xx saves and clears pending`() = runTest {
        val env = Env()
        env.session.refreshMe()
        env.answer(HttpStatusCode.NoContent)
        assertIs<ApiResult.Ok<Unit>>(env.session.markGuideSeen(welcome))
        assertEquals(listOf(welcome), env.seen())
        assertEquals(emptyMap(), env.pending.all.value)
        env.session.refreshMe()
        assertEquals(1, env.puts())
    }

    @Test fun `pending is on disk before the PUT is sent`() = runTest {
        val env = Env()
        env.session.refreshMe()
        var pendingAtPut: Set<String>? = null
        env.server.on("PUT /v1/me/guides/$welcome") { pendingAtPut = env.pending.pending("u").first(); ok("", HttpStatusCode.NoContent) }
        env.session.markGuideSeen(welcome)
        assertEquals(setOf(welcome), pendingAtPut)
    }

    @Test fun `400 from an older server counts as seen and is never retried`() = runTest {
        val env = Env()
        env.session.refreshMe()
        env.answer(HttpStatusCode.BadRequest, "bad_request")
        assertIs<ApiResult.Ok<Unit>>(env.session.markGuideSeen(welcome))
        assertEquals(listOf(welcome), env.seen())
        assertEquals(emptyMap(), env.pending.all.value)
        env.session.refreshMe()
        assertEquals(1, env.puts())
    }

    @Test fun `5xx, offline and 401 keep it pending and seen, and the next me load sends it again`() = runTest {
        val failures: List<Pair<String, (Env) -> Unit>> = listOf(
            "5xx" to { e -> e.answer(HttpStatusCode.InternalServerError) },
            "offline" to { e -> e.server.on("PUT /v1/me/guides/$welcome") { throw kotlinx.io.IOException("connection refused") } },
            "401" to { e -> e.answer(HttpStatusCode.Unauthorized, "unauthorized") },
        )
        for ((name, failWith) in failures) {
            val env = Env()
            env.session.refreshMe()
            failWith(env)
            assertIs<ApiResult.Err>(env.session.markGuideSeen(welcome), name)
            assertEquals(listOf(welcome), env.seen(), name)
            assertEquals(mapOf("u" to setOf(welcome)), env.pending.all.value, name)
            val before = env.puts()
            env.answer(HttpStatusCode.NoContent)
            env.session.refreshMe()
            assertEquals(before + 1, env.puts(), name)
            assertEquals(emptyMap(), env.pending.all.value, name)
        }
    }

    @Test fun `pending survives a restart and is seen at once after it`() = runTest {
        val disk = MemoryPendingGuidesStore()
        val first = Env(disk)
        first.session.refreshMe()
        first.answer(HttpStatusCode.ServiceUnavailable)
        first.session.markGuideSeen(welcome)

        // A new process: the server still says it isn't seen.
        val second = Env(disk)
        second.answer(HttpStatusCode.ServiceUnavailable)
        second.session.refreshMe()
        assertEquals(listOf(welcome), second.seen())
        assertEquals(1, second.puts())
        assertEquals(mapOf("u" to setOf(welcome)), disk.all.value)
    }

    @Test fun `an older server's null seenGuides stays null, and pending stays to retry`() = runTest {
        val env = Env(MemoryPendingGuidesStore(mapOf("u" to setOf(welcome))), seen = null)
        env.answer(HttpStatusCode.InternalServerError)
        env.session.refreshMe()
        assertEquals(null, env.seen())
        assertEquals(mapOf("u" to setOf(welcome)), env.pending.all.value)
    }

    @Test fun `another person's pending guides are not sent`() = runTest {
        val env = Env(MemoryPendingGuidesStore(mapOf("someone-else" to setOf(welcome))))
        env.session.refreshMe()
        assertEquals(0, env.puts())
        assertEquals(emptyList(), env.seen())
    }

    @Test fun `the fake backend records PUTs and keeps a failed one pending`() = runTest {
        val backend = FakeBackend().apply { setSeenGuides(emptyList()) }
        val person = backend.session.me.value.value!!.userId
        backend.failNext = AppError.Offline
        assertIs<ApiResult.Err>(backend.session.markGuideSeen(welcome))
        assertEquals(listOf(welcome), backend.session.me.value.value!!.seenGuides)
        assertEquals(mapOf(person to setOf(welcome)), backend.pendingGuides.all.value)
        backend.session.refreshMe()
        assertEquals(listOf(welcome), backend.guidePuts)
        assertTrue(backend.pendingGuides.all.value.isEmpty())
    }
}
