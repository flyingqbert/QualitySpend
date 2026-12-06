package com.qualityspend.app

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Robolectric tests must carry `@Category(RobolectricTest::class)`: without it they run in the Paparazzi JVM
 * (testDebugUnitTest) and fail there, or quietly break Paparazzi. Checks every test source (the unit-test working
 * directory is the module).
 */
class RobolectricCategoryGuardTest {
    @Test fun `every Robolectric test is in the RobolectricTest category`() {
        val root = File("src/test/java")
        assertTrue(root.isDirectory, "run from android/app (Gradle's default for unit tests): ${root.absolutePath}")
        val runner = "Robolectric" + "TestRunner"
        val category = "@Category(" + "RobolectricTest::class)"
        val missing = root.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { it.name != "RobolectricCategoryGuardTest.kt" }
            .filter { runner in it.readText() && category !in it.readText() }
            .map { it.relativeTo(root).path }
            .toList()
        if (missing.isNotEmpty()) fail("Add @Category(RobolectricTest::class) to: $missing")
    }
}
