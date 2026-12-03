package com.qualityspend

import com.qualityspend.openapi.OpenApi
import com.qualityspend.routes.API_ENDPOINTS
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.testServices
import io.ktor.server.application.plugin
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot
import io.ktor.server.testing.testApplication
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Keeps `api/openapi.yaml` (what the web app generates its types from) in step with the server. */
class OpenApiSpecTest {

    @Test fun `checked-in spec matches a fresh generation`() {
        val file = File(System.getProperty("openapi.spec") ?: "../${OpenApi.SPEC_PATH}")
        if (!file.exists()) fail("${OpenApi.SPEC_PATH} is missing: run `${OpenApi.REGENERATE}`")
        val fresh = OpenApi.generate()
        if (file.readText() != fresh) {
            val firstDiff = file.readLines().zip(fresh.lines()).indexOfFirst { (a, b) -> a != b }.let { if (it < 0) "the end" else "line ${it + 1}" }
            fail("${OpenApi.SPEC_PATH} is out of date (first difference at $firstDiff): run `${OpenApi.REGENERATE}` and commit it")
        }
    }

    @Test fun `every registered v1 route is in the spec and every spec route is registered`() {
        var root: RoutingRoot? = null
        // Dev sign-in is on in tests, so the local-only /v1/dev/reset is registered too.
        testApplication {
            application {
                module(testServices(FakePlaid()))
                root = plugin(RoutingRoot)
            }
            startApplication()
        }
        val registered = root!!.descendants().filterIsInstance<RoutingNode>().filter { it.hasHandler() }
            .mapNotNull(::endpointKey)
            .filter { it.substringAfter(' ').startsWith("/v1/") }
            .toSortedSet()
        val listed = API_ENDPOINTS.map { it.key }.toSortedSet()

        val missing = registered - listed
        val stale = listed - registered
        assertTrue(missing.isEmpty(), "Routes missing from routes/ApiSpec.kt (add them, then run `${OpenApi.REGENERATE}`): $missing")
        assertTrue(stale.isEmpty(), "routes/ApiSpec.kt lists routes the server doesn't have: $stale")
        assertEquals(registered, listed)
    }

    /** "GET /v1/goals/{id}" for a route node, from its path and method selectors. */
    private fun endpointKey(node: RoutingNode): String? {
        val chain = generateSequence(node) { it.parent }.toList().asReversed()
        val method = chain.firstNotNullOfOrNull { (it.selector as? HttpMethodRouteSelector)?.method?.value } ?: return null
        val path = chain.mapNotNull {
            when (val s = it.selector) {
                is PathSegmentConstantRouteSelector -> s.value
                is PathSegmentParameterRouteSelector -> "{${s.name}}"
                else -> null
            }
        }.joinToString("/", prefix = "/")
        return "$method $path"
    }
}
