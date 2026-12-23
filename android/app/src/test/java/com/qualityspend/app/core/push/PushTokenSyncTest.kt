package com.qualityspend.app.core.push

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.PushTokenRegistrar
import com.qualityspend.shared.repo.PushTokenSyncResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Android's push-token plumbing (delivery.md §6.1): what reaches the shared registrar, and sign-out's order. */
@OptIn(ExperimentalCoroutinesApi::class)
class PushTokenSyncTest {
    private val calls = mutableListOf<String>()

    private inner class FakeRegistrar : PushTokenRegistrar {
        override suspend fun sync(token: String, deviceId: String): PushTokenSyncResult {
            calls += "sync $token $deviceId"; return PushTokenSyncResult.Registered
        }
        override suspend fun tokenRefreshed(token: String): PushTokenSyncResult {
            calls += "refreshed $token"; return PushTokenSyncResult.Registered
        }
        override suspend fun unregister(): ApiResult<Unit>? { calls += "unregister"; return ApiResult.Ok(Unit) }
        override suspend fun signedOut() { calls += "store cleared" }
    }

    private inner class FakeSource(private val token: String?) : PushTokenSource {
        override suspend fun token(): String? { calls += "getToken"; return token }
        override suspend fun deleteToken() { calls += "deleteToken" }
    }

    private fun TestScope.sync(source: PushTokenSource?) = PushTokenSync(FakeRegistrar(), source, this, logLine = {})

    @Test fun `signed in - reads the token and syncs it for the server's device row`() = runTest {
        assertEquals(PushTokenSyncResult.Registered, sync(FakeSource("tok")).signedIn("row-1"))
        assertEquals(listOf("getToken", "sync tok row-1"), calls)
    }

    @Test fun `no token, or no Firebase - nothing is registered`() = runTest {
        assertNull(sync(FakeSource(null)).signedIn("row-1"))
        assertNull(sync(null).signedIn("row-1"))
        assertEquals(listOf("getToken"), calls)
    }

    @Test fun `a new token goes to the registrar, and not at all without Firebase`() = runTest {
        sync(null).onNewToken("tok2")
        sync(FakeSource("tok")).onNewToken("tok2")
        advanceUntilIdle()
        assertEquals(listOf("refreshed tok2"), calls)
    }

    @Test fun `sign-out clears the store before deleting the token at FCM`() = runTest(StandardTestDispatcher()) {
        sync(FakeSource("tok")).signedOut()
        assertEquals(listOf("store cleared"), calls) // the store is clear before sign-out goes on
        advanceUntilIdle()
        assertEquals(listOf("store cleared", "deleteToken"), calls)
    }

    @Test fun `sign-out removes the shown notifications right after the store is cleared`() = runTest(StandardTestDispatcher()) {
        PushTokenSync(FakeRegistrar(), FakeSource("tok"), this, logLine = {}, clearNotifications = { calls += "notifications cleared" }).signedOut()
        assertEquals(listOf("store cleared", "notifications cleared"), calls)
    }

    @Test fun `unregister calls DELETE through the registrar`() = runTest {
        assertEquals(ApiResult.Ok(Unit), sync(FakeSource("tok")).unregister())
        assertEquals(listOf("unregister"), calls)
    }
}
