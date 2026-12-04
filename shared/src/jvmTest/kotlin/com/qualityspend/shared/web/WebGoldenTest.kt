package com.qualityspend.shared.web

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The web's golden files are up to date: what [WebGolden] produces now equals what's checked in under web/test/.
 * A display, error-message or fake-data change in `:shared` fails here until `./gradlew :shared:exportWebGolden`
 * (or `pnpm golden` in web/) is rerun and the web's parity tests pass with the new words.
 */
class WebGoldenTest {
    @Test fun `checked-in web golden files match shared`() {
        val root = repoRoot()
        WebGolden.files().forEach { (path, expected) ->
            val file = File(root, path)
            assertTrue(file.exists(), "$path is missing: run ./gradlew :shared:exportWebGolden")
            assertEquals(expected, file.readText(), "$path is stale: run ./gradlew :shared:exportWebGolden and review the diff")
        }
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return dir ?: error("repo root (settings.gradle.kts) not found")
    }
}
