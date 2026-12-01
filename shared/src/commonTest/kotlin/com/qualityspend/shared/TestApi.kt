package com.qualityspend.shared

import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.auth.ApiConfig
import com.qualityspend.shared.auth.AuthProvider
import com.qualityspend.shared.auth.DeviceInfo
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.AppError
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.serializer

/**
 * A Ktor MockEngine with simple routing ("PATCH /v1/transactions/t1") and a request log. Requests are handled
 * on Ktor's threads while tests register routes on theirs, so both lists are swapped atomically (a plain list
 * gave no visibility guarantee: a request could still see a route replaced just before it).
 */
class FakeServer {
    private val log = MutableStateFlow<List<HttpRequestData>>(emptyList())
    val requests: List<HttpRequestData> get() = log.value
    private val routes = MutableStateFlow<List<Pair<String, suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData>>>(emptyList())

    fun on(route: String, handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) {
        routes.update { listOf(route to handler) + it } // newest wins
    }

    val engine = MockEngine { req ->
        log.update { it + req }
        val key = "${req.method.value} ${req.url.encodedPath}"
        val h = routes.value.firstOrNull { (r, _) -> r == key }?.second
            ?: return@MockEngine respond("""{"code":"not_found","message":"No route $key"}""", HttpStatusCode.NotFound, jsonHeaders)
        h(this, req)
    }

    fun bodyOf(req: HttpRequestData): String = (req.body as? TextContent)?.text.orEmpty()
}

val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

inline fun <reified T> json(value: T): String = QualitySpendJson.encodeToString(serializer<T>(), value)

fun MockRequestHandleScope.ok(body: String, status: HttpStatusCode = HttpStatusCode.OK) = respond(body, status, jsonHeaders)
fun MockRequestHandleScope.error(status: HttpStatusCode, code: String, message: String = code) =
    respond("""{"code":"$code","message":"$message"}""", status, jsonHeaders)

class CountingAuth(var token: String = "tok-1", val refreshed: String = "tok-2") : AuthProvider {
    var refreshes = 0
    override suspend fun token(forceRefresh: Boolean): String {
        if (forceRefresh) { refreshes++; token = refreshed }
        return token
    }
}

val testDevice = DeviceInfo("dev-1234", "Pixel 9", DevicePlatform.Android)

fun testApi(server: FakeServer, auth: AuthProvider = CountingAuth(), signedOut: MutableList<AppError> = mutableListOf()) =
    QualitySpendApi(server.engine, ApiConfig("http://test.local/"), auth, testDevice, onSignedOut = { signedOut += it })

fun sampleTxnDto(
    id: String,
    merchant: String = "Store $id",
    date: String = "2026-11-20",
    cents: Long = 1000,
    categoryId: String? = "cat-dining",
    source: String = "plaid",
    needsReview: Boolean = true,
) = com.qualityspend.shared.api.TransactionDto(
    id = id, accountId = "acc-1", date = date, merchant = merchant, amountCents = cents, pending = false,
    categoryId = categoryId, categorySource = source, plaidCategory = null, excluded = false,
    needsReview = needsReview, note = null, labelIds = emptyList(), splits = emptyList(),
)
