package com.qualityspend.auth

import com.qualityspend.ClientPlatform
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.request.ApplicationRequest
import io.ktor.server.request.httpMethod
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Answers one question on production: do the two headers a page script can't remove or change (`Origin`, `Sec-Fetch-Site`)
 * reach us through Firebase Hosting, and do the phone apps really send neither? App lock on the web needs to know
 * (design/app-lock/web.md §8.3, the "browser headers" check).
 *
 * Logs each combination once per server instance, yes/no only, never a header's value. Every part comes from a fixed
 * list, so callers can't grow [seen] or write their own text into the log.
 */
class BrowserHeaderLog(private val write: (String) -> Unit = LoggerFactory.getLogger("BrowserHeaders")::info) {
    private val seen = ConcurrentHashMap.newKeySet<String>()

    fun note(request: ApplicationRequest) = note(
        platform = request.headers["X-Device-Platform"],
        deviceName = request.headers["X-Device-Name"],
        read = request.httpMethod == HttpMethod.Get,
        origin = request.headers[HttpHeaders.Origin] != null,
        secFetchSite = request.headers["Sec-Fetch-Site"] != null,
    )

    fun note(platform: String?, deviceName: String?, read: Boolean, origin: Boolean, secFetchSite: Boolean) {
        val from = ClientPlatform.parse(platform)?.wire ?: "none"
        // The website names itself "Chrome on Mac"; a phone's name can be personal, so only a known browser is logged.
        val browser = BROWSERS.firstOrNull { deviceName?.trim()?.startsWith("$it on ") == true } ?: "-"
        val line = "browser-headers platform=$from browser=$browser method=${if (read) "read" else "write"} " +
            "origin=${yesNo(origin)} sec-fetch-site=${yesNo(secFetchSite)}"
        if (seen.add(line)) write(line)
    }

    private fun yesNo(b: Boolean) = if (b) "yes" else "no"

    private companion object {
        /** `web/src/api/device.ts` deviceName. */
        val BROWSERS = listOf("Chrome", "Safari", "Firefox", "Edge", "Opera")
    }
}
