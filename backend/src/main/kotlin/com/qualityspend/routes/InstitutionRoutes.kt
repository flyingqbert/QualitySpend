package com.qualityspend.routes

import com.qualityspend.Services
import com.qualityspend.service.InstitutionService
import com.qualityspend.shared.api.ErrorResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/**
 * `GET /v1/institutions/{institutionId}/logo?v=`: a bank's logo, **public** (no sign-in, outside `authenticate`).
 * It's Plaid's public brand asset for an institution, not user data; which banks a family has is only ever in the
 * authed connections list. Never calls Plaid (only link/sync fetch logos), so it can't spend Plaid quota.
 * `v` is only a cache key: a stale one still gets the current bytes. Cached by the CDN (public, immutable).
 */
fun Route.institutionRoutes(s: Services) {
    get("/v1/institutions/{institutionId}/logo") {
        val id = call.parameters["institutionId"].orEmpty()
        val logo = if (InstitutionService.isInstitutionId(id)) s.institutions.logo(id) else null
        if (logo == null) {
            call.response.header(HttpHeaders.CacheControl, "public, max-age=300")
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not_found", "Logo not found"))
            return@get
        }
        val etag = "\"${logo.version}\""
        call.response.header(HttpHeaders.CacheControl, "public, max-age=31536000, immutable")
        call.response.header(HttpHeaders.ETag, etag)
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("Content-Security-Policy", "default-src 'none'")
        val ifNoneMatch = call.request.headers[HttpHeaders.IfNoneMatch]
        if (ifNoneMatch != null && ifNoneMatch.split(',').map { it.trim().removePrefix("W/") }.any { it == etag || it == "*" }) {
            call.respond(HttpStatusCode.NotModified)
            return@get
        }
        call.respondBytes(logo.png, ContentType.Image.PNG)
    }
}
