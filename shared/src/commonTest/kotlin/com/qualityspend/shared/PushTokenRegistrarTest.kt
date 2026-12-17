package com.qualityspend.shared

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.prefs.MemoryPushTokenStore
import com.qualityspend.shared.prefs.PushTokenRegistration
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.PushTokenRegistrar
import com.qualityspend.shared.repo.PushTokenRegistrarImpl
import com.qualityspend.shared.repo.PushTokenSyncResult
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The register-on-start rule (delivery.md §4, §6): when a token is sent, what's stored, and sign-out. */
class PushTokenRegistrarTest {
    private class TestClock(var now: Instant) : AppClock {
        override fun now(): Instant = now
        override fun today(): LocalDate = now.toLocalDateTime(TimeZone.UTC).date
    }

    private val t0 = Instant.parse("2026-12-16T15:00:00Z")
    private fun routes(server: FakeServer) = server.requests.map { "${it.method.value} ${it.url.encodedPath}" }
    private fun okServer() = FakeServer().apply {
        on("POST /v1/devices/push-token") { ok("", HttpStatusCode.NoContent) }
        on("DELETE /v1/devices/push-token") { ok("", HttpStatusCode.NoContent) }
    }

    @Test fun `needsRegistration - nothing stored, token or device changed, or a week old`() {
        val stored = PushTokenRegistration("tok", t0, "d1")
        fun needs(s: PushTokenRegistration?, token: String = "tok", device: String = "d1", at: Instant = t0) =
            PushTokenRegistrar.needsRegistration(s, token, device, at)
        assertTrue(needs(null))
        assertFalse(needs(stored))
        assertTrue(needs(stored, token = "tok2"))
        assertTrue(needs(stored, device = "d2")) // A signed out, B signed in: B's row
        assertFalse(needs(stored, at = t0 + 7.days - 1.minutes))
        assertTrue(needs(stored, at = t0 + 7.days))
    }

    @Test fun `first sync registers and stores, the same token again sends nothing, a week later it re-registers`() = runTest {
        val server = okServer()
        val store = MemoryPushTokenStore()
        val clock = TestClock(t0)
        val reg = PushTokenRegistrarImpl(testApi(server), store, clock)

        assertEquals(PushTokenSyncResult.Registered, reg.sync("tok", "d1"))
        assertEquals(PushTokenRegistration("tok", t0, "d1"), store.value)
        assertEquals("""{"token":"tok"}""", server.bodyOf(server.requests.single()))

        clock.now = t0 + 3.days
        assertEquals(PushTokenSyncResult.UpToDate, reg.sync("tok", "d1"))
        assertEquals(1, server.requests.size)

        clock.now = t0 + 7.days
        assertEquals(PushTokenSyncResult.Registered, reg.sync("tok", "d1"))
        assertEquals(t0 + 7.days, store.value?.registeredAt)
        assertEquals(2, server.requests.size)
    }

    @Test fun `a failed registration stores nothing, so the next start tries again`() = runTest {
        val server = FakeServer()
        server.on("POST /v1/devices/push-token") { error(HttpStatusCode.Conflict, "push_token_conflict") }
        val store = MemoryPushTokenStore()
        val reg = PushTokenRegistrarImpl(testApi(server), store, TestClock(t0))

        val r = reg.sync("tok", "d1")
        assertIs<PushTokenSyncResult.Failed>(r)
        assertIs<AppError.Server>(r.error)
        assertNull(store.value)

        server.on("POST /v1/devices/push-token") { ok("", HttpStatusCode.NoContent) }
        assertEquals(PushTokenSyncResult.Registered, reg.sync("tok", "d1"))
    }

    @Test fun `a refreshed token registers only when this install is registered, for the stored device row`() = runTest {
        val server = okServer()
        val store = MemoryPushTokenStore()
        val reg = PushTokenRegistrarImpl(testApi(server), store, TestClock(t0))

        assertEquals(PushTokenSyncResult.NotRegistered, reg.tokenRefreshed("tok2"))
        assertTrue(server.requests.isEmpty())

        store.value = PushTokenRegistration("tok", t0, "d1")
        assertEquals(PushTokenSyncResult.UpToDate, reg.tokenRefreshed("tok"))
        assertEquals(PushTokenSyncResult.Registered, reg.tokenRefreshed("tok2"))
        assertEquals(PushTokenRegistration("tok2", t0, "d1"), store.value)
        assertEquals(listOf("POST /v1/devices/push-token"), routes(server))
    }

    @Test fun `signing out while a registration is in flight drops its answer`() = runTest {
        val server = FakeServer()
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        server.on("POST /v1/devices/push-token") { arrived.complete(Unit); release.await(); ok("", HttpStatusCode.NoContent) }
        val store = MemoryPushTokenStore()
        val reg = PushTokenRegistrarImpl(testApi(server), store, TestClock(t0))

        val pending = async { reg.sync("tok", "d1") }
        withTimeout(5_000) { while (!arrived.isCompleted) yield() }
        reg.signedOut()
        release.complete(Unit)
        assertEquals(PushTokenSyncResult.Superseded, pending.await())
        assertNull(store.value)
    }

    @Test fun `unregister sends DELETE only when registered, and signedOut clears the store`() = runTest {
        val server = okServer()
        val store = MemoryPushTokenStore()
        val reg = PushTokenRegistrarImpl(testApi(server), store, TestClock(t0))

        assertNull(reg.unregister())
        assertTrue(server.requests.isEmpty())

        store.value = PushTokenRegistration("tok", t0, "d1")
        assertEquals(ApiResult.Ok(Unit), reg.unregister())
        assertEquals(listOf("DELETE /v1/devices/push-token"), routes(server))

        reg.signedOut()
        assertNull(store.value)
    }
}
