package com.qualityspend

import com.qualityspend.shared.api.ErrorResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.request.path
import io.ktor.server.response.respond

const val CLIENT_VERSION_HEADER = "X-Client-Version"
const val CLIENT_PLATFORM_HEADER = "X-Client-Platform"

/**
 * X-Client-Platform as an open enum: `ios`, `android`, `web`, and [Other] for anything else (a newer client, a
 * script). An unknown platform is never rejected: it just has no minimum version.
 */
enum class ClientPlatform(val wire: String) {
    Ios("ios"), Android("android"), Web("web"), Other("other");

    companion object {
        /** Null when the header is missing or blank; an unknown value is [Other]. */
        fun parse(raw: String?): ClientPlatform? {
            val v = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it != Other && it.wire == v } ?: Other
        }
    }
}

/**
 * Turns away app builds older than the minimum for their platform (`MIN_CLIENT_VERSION_ANDROID`, `_IOS`, `_WEB`) with
 * 426 `upgrade_required`, before sign-in is checked. The platform is X-Client-Platform, else X-Device-Platform
 * (builds from before the version header send only that one, and count as too old when a minimum is set).
 * A request with neither header, or an unknown platform ([ClientPlatform.Other]), is never checked.
 * Only `/v1` is checked: webhooks and /health never are.
 */
fun Application.installMinClientVersion(minimums: Map<String, String>) {
    if (minimums.isEmpty()) return
    intercept(ApplicationCallPipeline.Plugins) {
        if (!call.request.path().startsWith("/v1/")) return@intercept
        val headers = call.request.headers
        val platform = ClientPlatform.parse(headers[CLIENT_PLATFORM_HEADER] ?: headers["X-Device-Platform"]) ?: return@intercept
        if (platform == ClientPlatform.Other) return@intercept
        val min = minimums[platform.wire] ?: return@intercept
        val version = headers[CLIENT_VERSION_HEADER]?.trim()
        if (version == null || isOlderVersion(version, min)) {
            call.respond(
                HttpStatusCode.UpgradeRequired,
                ErrorResponse("upgrade_required", "This version of QualitySpend is no longer supported. Update the app to keep going."),
            )
            finish()
        }
    }
}

/**
 * Compares dotted versions number by number ("1.10.0" is newer than "1.9.2"; a missing part is 0). Anything after
 * the numbers ("-debug", "+42") is ignored; a version with no leading number counts as older.
 */
internal fun isOlderVersion(version: String, min: String): Boolean {
    fun parts(v: String): List<Int>? {
        val core = Regex("""^\d+(\.\d+)*""").find(v.trim())?.value ?: return null
        return core.split('.').map { it.toIntOrNull() ?: Int.MAX_VALUE }
    }
    val a = parts(version) ?: return true
    val b = parts(min) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x < y
    }
    return false
}
