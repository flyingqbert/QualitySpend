package com.qualityspend

import com.qualityspend.support.apiTest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The web app's CORS contract (web/PLAN.md §7): a preflight from an allowed origin with every header the web sends
 * succeeds for each method it uses; another origin gets no CORS headers.
 */
class CorsTest {
    private val web = "http://localhost:3000"

    /** Every header the web client sends (web/src/api/client.ts). */
    private val webHeaders = listOf(
        "Authorization", "Content-Type", "X-Device-Id", "X-Device-Name", "X-Device-Platform", "X-Time-Zone",
        "X-Client-Version", "X-Client-Platform",
    )

    @Test fun `preflight from the web origin allows every method and header the web uses`() = apiTest(corsOrigins = listOf(web)) {
        for (method in listOf("GET", "POST", "PUT", "PATCH", "DELETE")) {
            val res = client.options("/v1/devices") {
                header(HttpHeaders.Origin, web)
                header(HttpHeaders.AccessControlRequestMethod, method)
                header(HttpHeaders.AccessControlRequestHeaders, webHeaders.joinToString(",").lowercase())
            }
            assertEquals(HttpStatusCode.OK, res.status, "preflight $method")
            assertEquals(web, res.headers[HttpHeaders.AccessControlAllowOrigin])
            val allowed = res.headers[HttpHeaders.AccessControlAllowHeaders].orEmpty().lowercase().split(",").map { it.trim() }
            webHeaders.forEach { assertTrue(it.lowercase() in allowed, "$it missing from $allowed") }
            val methods = res.headers[HttpHeaders.AccessControlAllowMethods].orEmpty()
            if (method != "GET") assertTrue(method in methods, "$method missing from $methods")
        }
        // The actual request carries the allow-origin header too, so the browser can read the response (a 401 here).
        val real = client.get("/v1/devices") { header(HttpHeaders.Origin, web) }
        assertEquals(web, real.headers[HttpHeaders.AccessControlAllowOrigin])
    }

    @Test fun `another origin gets no CORS headers`() = apiTest(corsOrigins = listOf(web)) {
        val res = client.options("/v1/devices") {
            header(HttpHeaders.Origin, "https://evil.example")
            header(HttpHeaders.AccessControlRequestMethod, "GET")
            header(HttpHeaders.AccessControlRequestHeaders, "authorization")
        }
        assertTrue(res.status != HttpStatusCode.OK || res.headers[HttpHeaders.AccessControlAllowOrigin] == null)
        assertNull(res.headers[HttpHeaders.AccessControlAllowOrigin])
        val real = client.get("/v1/devices") { header(HttpHeaders.Origin, "https://evil.example") }
        assertNull(real.headers[HttpHeaders.AccessControlAllowOrigin])
    }

    @Test fun `a header the contract doesn't list is refused`() = apiTest(corsOrigins = listOf(web)) {
        val res = client.options("/v1/devices") {
            header(HttpHeaders.Origin, web)
            header(HttpHeaders.AccessControlRequestMethod, "GET")
            header(HttpHeaders.AccessControlRequestHeaders, "x-something-else")
        }
        assertNull(res.headers[HttpHeaders.AccessControlAllowOrigin])
    }
}
