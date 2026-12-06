package com.qualityspend.shared

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Keeps [HIDDEN_CHECKED_FUNCTIONS] complete: a new function taking AmountVisibility must get a leak check. */
class HiddenFunctionsRegistryTest {

    @Test fun `every non-private function taking AmountVisibility is leak-checked`() {
        val sources = File("src/commonMain").walkTopDown().filter { it.extension == "kt" }.toList()
        check(sources.isNotEmpty()) { "commonMain not found from ${File(".").absolutePath}" }
        val found = sources.flatMap { functionsTakingVisibility(it.readText()) }.toSet()
        assertEquals(HIDDEN_CHECKED_FUNCTIONS, found, "List the new function in HIDDEN_CHECKED_FUNCTIONS and test it Hidden")
    }

    private val declaration = Regex("""(?m)^[^\n]*?\bfun\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+?\.)?(\w+)\s*\(""")

    private fun functionsTakingVisibility(source: String): List<String> = declaration.findAll(source).mapNotNull { m ->
        if (Regex("""\bprivate\b""").containsMatchIn(m.value.substringBefore("fun "))) return@mapNotNull null
        var depth = 0
        var end = m.range.last
        while (end < source.length) {
            when (source[end]) {
                '(' -> depth++
                ')' -> if (--depth == 0) break
            }
            end++
        }
        m.groupValues[1].takeIf { "AmountVisibility" in source.substring(m.range.last, end) }
    }.toList()
}
