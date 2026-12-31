package com.qualityspend

import com.qualityspend.auth.BrowserHeaderLog
import kotlin.test.Test
import kotlin.test.assertEquals

/** The "browser headers" check for App lock on the web (design/app-lock/web.md §8.3). */
class BrowserHeaderLogTest {
    private val lines = mutableListOf<String>()
    private val log = BrowserHeaderLog(lines::add)

    @Test fun `each combination is logged once`() {
        repeat(3) { log.note("web", "Safari on Mac", read = true, origin = false, secFetchSite = true) }
        log.note("web", "Safari on Mac", read = false, origin = true, secFetchSite = true)
        assertEquals(
            listOf(
                "browser-headers platform=web browser=Safari method=read origin=no sec-fetch-site=yes",
                "browser-headers platform=web browser=Safari method=write origin=yes sec-fetch-site=yes",
            ),
            lines,
        )
    }

    @Test fun `names and unknown platforms never reach the log`() {
        log.note("android", "Matt's Pixel", read = true, origin = false, secFetchSite = false)
        log.note("evil platform=web", "Chrome", read = true, origin = false, secFetchSite = false)
        log.note(null, null, read = true, origin = false, secFetchSite = false)
        assertEquals(
            listOf("android", "other", "none").map { "browser-headers platform=$it browser=- method=read origin=no sec-fetch-site=no" },
            lines,
        )
    }
}
