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
        val missing = root.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { it.name != "RobolectricCategoryGuardTest.kt" }
            .filter { val code = withoutComments(it.readText()); usesRobolectric.containsMatchIn(code) && !category.containsMatchIn(code) }
            .map { it.relativeTo(root).path }
            .toList()
        if (missing.isNotEmpty()) fail("Add @Category(RobolectricTest::class) to: $missing")
    }

    /** Anything that boots Robolectric: its runner, AndroidJUnit4 (Robolectric on the JVM) or a Compose rule. */
    private val usesRobolectric = Regex("""RobolectricTestRunner|AndroidJUnit4\b|createComposeRule|createAndroidComposeRule""")

    /** `@Category(RobolectricTest::class)` in Kotlin or `@Category(RobolectricTest.class)` in Java. */
    private val category = Regex("""@(?:org\.junit\.experimental\.categories\.)?Category\(\s*(?:[\w.]+\.)?RobolectricTest(?:::class|\.class)\s*\)""")

    /** Drops comments, so a commented-out annotation doesn't count. */
    private fun withoutComments(code: String) = code.replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")
}
