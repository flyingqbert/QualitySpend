package com.qualityspend.shared

import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionQuery
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.getOrNull
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondBare(status: HttpStatusCode) = respond("", status)

class ApiClientTest {

    @Test fun `sends the bearer token and device headers`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/me") { ok(json(MeResponse("u1", "matt@example.com", "Matt", "dev-1234"))) }
        val me = testApi(server).me().getOrNull()
        assertEquals("u1", me?.userId)
        val h = server.requests.single().headers
        assertEquals("Bearer tok-1", h["Authorization"])
        assertEquals("dev-1234", h["X-Device-Id"])
        assertEquals("Pixel 9", h["X-Device-Name"])
        assertEquals("android", h["X-Device-Platform"])
    }

    @Test fun `sends the client version and platform when configured`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/me") { ok(json(MeResponse("u1", null, null, "d"))) }
        com.qualityspend.shared.api.QualitySpendApi(server.engine, com.qualityspend.shared.auth.ApiConfig("http://test.local", clientVersion = "1.4.0"), CountingAuth(), testDevice).me()
        val h = server.requests.single().headers
        assertEquals("1.4.0", h["X-Client-Version"])
        assertEquals("android", h["X-Client-Platform"])
        // Without a version (tests, previews) only the platform goes.
        testApi(server).me()
        assertEquals(null, server.requests.last().headers["X-Client-Version"])
    }

    @Test fun `426 upgrade_required asks to update the app, for loads and saves alike`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/labels") { error(HttpStatusCode.UpgradeRequired, "upgrade_required", "Update the app") }
        server.on("GET /v1/me") { respondBare(HttpStatusCode.UpgradeRequired) }
        val signedOut = mutableListOf<AppError>()
        val api = testApi(server, signedOut = signedOut)
        val e = (api.labels() as ApiResult.Err).error
        assertEquals(AppError.UpgradeRequired, e)
        assertEquals(AppError.UpgradeRequired, (api.me() as ApiResult.Err).error) // status alone, no body
        assertTrue("Update the app" in e.readMessage && "Update the app" in e.message)
        assertEquals(emptyList(), signedOut)
    }

    @Test fun `a validation error keeps the field the server named`() = runTest {
        val server = FakeServer()
        server.on("POST /v1/categories") {
            ok("""{"code":"bad_request","message":"Category name must be 1–60 characters","field":"name"}""", HttpStatusCode.BadRequest)
        }
        val e = (testApi(server).createCategory(com.qualityspend.shared.api.CreateCategoryRequest("")) as ApiResult.Err).error
        assertEquals(AppError.Validation("Category name must be 1–60 characters", field = "name"), e)
    }

    @Test fun `retries once with a refreshed token after a 401`() = runTest {
        val server = FakeServer()
        val auth = CountingAuth()
        server.on("GET /v1/me") { req ->
            if (req.headers["Authorization"] == "Bearer tok-2") ok(json(MeResponse("u1", null, null, "d")))
            else error(HttpStatusCode.Unauthorized, "unauthorized")
        }
        assertIs<ApiResult.Ok<MeResponse>>(testApi(server, auth).me())
        assertEquals(1, auth.refreshes)
        assertEquals(2, server.requests.size)
    }

    @Test fun `a signed-out device reports DeviceSignedOut and tells the session`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/connections") { error(HttpStatusCode.Unauthorized, "device_signed_out") }
        val signedOut = mutableListOf<AppError>()
        val r = testApi(server, signedOut = signedOut).connections()
        assertEquals(AppError.DeviceSignedOut, (r as ApiResult.Err).error)
        assertEquals(listOf<AppError>(AppError.DeviceSignedOut), signedOut)
        assertEquals(1, server.requests.size) // no token refresh for a revoked device
    }

    @Test fun `a deleted account reports AccountDeleted and tells the session`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/connections") { error(HttpStatusCode.Unauthorized, "account_deleted") }
        val signedOut = mutableListOf<AppError>()
        val r = testApi(server, signedOut = signedOut).connections()
        assertEquals(AppError.AccountDeleted, (r as ApiResult.Err).error)
        assertEquals(listOf<AppError>(AppError.AccountDeleted), signedOut)
        assertEquals(1, server.requests.size)
    }

    @Test fun `an uninvited account reports NotInvited and tells the session`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/me") { error(HttpStatusCode.Forbidden, "not_invited") }
        val signedOut = mutableListOf<AppError>()
        val r = testApi(server, signedOut = signedOut).me()
        assertEquals(AppError.NotInvited, (r as ApiResult.Err).error)
        assertEquals(listOf<AppError>(AppError.NotInvited), signedOut)
    }

    @Test fun `maps error codes to typed errors`() = runTest {
        val server = FakeServer()
        server.on("POST /v1/connections/i1/sync") { error(HttpStatusCode.Conflict, "needs_reauth", "The bank needs you to sign in again") }
        server.on("POST /v1/categories") { error(HttpStatusCode.Conflict, "duplicate_name", "That name is already used") }
        server.on("PUT /v1/transactions/t1/splits") { error(HttpStatusCode.BadRequest, "split_mismatch", "Split lines add up to \$63.20") }
        server.on("PATCH /v1/transactions/t1") { error(HttpStatusCode.BadRequest, "bad_request", "Note is too long (500 characters max)") }
        server.on("GET /v1/labels") { error(HttpStatusCode.InternalServerError, "internal", "Something went wrong") }
        val api = testApi(server)

        assertEquals(AppError.NeedsReauth("i1"), (api.syncConnection("i1") as ApiResult.Err).error)
        assertIs<AppError.DuplicateName>((api.createCategory(com.qualityspend.shared.api.CreateCategoryRequest("Groceries")) as ApiResult.Err).error)
        val split = (api.setSplits("t1", listOf(SplitDto("c", 1))) as ApiResult.Err).error
        assertIs<AppError.SplitMismatch>(split)
        assertEquals("Split lines add up to \$63.20", split.message)
        assertEquals(AppError.Validation("Note is too long (500 characters max)"), (api.updateTransaction("t1", TransactionUpdate(note = "x")) as ApiResult.Err).error)
        assertEquals(AppError.Server("internal"), (api.labels() as ApiResult.Err).error)
    }

    @Test fun `network failure is Offline, not a crash`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/connections") { throw kotlinx.io.IOException("connection refused") }
        assertEquals(AppError.Offline, (testApi(server).connections() as ApiResult.Err).error)
    }

    @Test fun `transaction filters become query parameters and bodies are JSON`() = runTest {
        val server = FakeServer()
        server.on("GET /v1/transactions") { ok(json(TransactionPage(emptyList(), null))) }
        server.on("PATCH /v1/transactions/t1") { ok(json(sampleTxnDto("t1"))) }
        val api = testApi(server)
        api.transactions(TransactionQuery(month = "2026-11", category = "uncategorized", needsReview = true, search = " ", limit = 2, cursor = "abc"))
        val url = server.requests[0].url
        assertEquals("2026-11", url.parameters["month"])
        assertEquals("uncategorized", url.parameters["category"])
        assertEquals("true", url.parameters["needsReview"])
        assertEquals("2", url.parameters["limit"])
        assertEquals("abc", url.parameters["cursor"])
        assertEquals(null, url.parameters["search"]) // blank search is left out
        assertEquals(null, url.parameters["pending"])

        api.updateTransaction("t1", TransactionUpdate(categoryId = "c1", reviewed = true))
        val body = server.bodyOf(server.requests[1])
        assertTrue(body.contains("\"categoryId\":\"c1\"") && body.contains("\"reviewed\":true"), body)
    }

    @Test fun `204 responses map to Unit and lists decode`() = runTest {
        val server = FakeServer()
        server.on("DELETE /v1/devices/d2") { ok("", HttpStatusCode.NoContent) }
        server.on("GET /v1/connections") { ok(json(listOf(ConnectionDto("i1", "Baxter Credit Union", "needs_reauth", null, false, emptyList())))) }
        val api = testApi(server)
        assertEquals(ApiResult.Ok(Unit), api.signOutDevice("d2"))
        assertEquals("needs_reauth", api.connections().getOrNull()!!.single().status)
    }

    @Test fun `errors have separate text for failed loads and failed edits`() {
        assertEquals("You're offline. Try again.", AppError.Offline.readMessage)
        assertEquals("You're offline. Changes weren't saved.", AppError.Offline.writeMessage)
        assertEquals(AppError.Offline.writeMessage, AppError.Offline.message)
        val server = AppError.Server("internal")
        assertEquals("Couldn't load. Try again.", server.readMessage)
        assertEquals("Something went wrong. Try again.", server.writeMessage)
        // Errors that aren't about connectivity read the same either way.
        val dup = AppError.DuplicateName("You already have a category called Pets.")
        assertEquals(dup.message, dup.readMessage)
        assertEquals(dup.message, dup.writeMessage)
        assertEquals(AppError.DeviceSignedOut.message, AppError.DeviceSignedOut.readMessage)
    }
}
