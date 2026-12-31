package com.qualityspend.app.core.applock

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A window App lock doesn't know about would show over the lock. So only `Dialogs.kt` and `Sheets.kt` in the design system
 * may open one, and each that does calls `RegisterAppLockWindow()` (mobile.md §6.2 [M-1]).
 */
class AppLockWindowGuardTest {
    private val names = listOf(
        "Dialog", "ComponentDialog", "AlertDialog", "BasicAlertDialog", "DatePickerDialog", "TimePickerDialog", "Popup", "PopupWindow",
        "DropdownMenu", "ExposedDropdownMenu", "ExposedDropdownMenuBox", "ModalBottomSheet", "TooltipBox", "BasicTooltipBox",
    ).joinToString("|")
    private val opens = Regex("""\b(?:$names)\s*[({]""")
    /** Also catches `import ... as Other`. */
    private val imports = Regex("""(?m)^import\s+[\w.]+\.(?:$names|AlertDialog\.Builder)(?:\s+as\s+\w+)?\s*$""")
    private val allowed = setOf("Dialogs.kt", "Sheets.kt").map { "com/qualityspend/app/ui/designsystem/components/$it" }

    /** What's wrong with one source file; empty if nothing is. */
    private fun problems(path: String, source: String): List<String> {
        val code = source.replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")
        if (path !in allowed) {
            return (opens.findAll(code) + imports.findAll(code)).map { "$path: ${it.value.trim()}" }.toList()
        }
        // One top-level function at a time.
        return code.split(Regex("""(?m)^(?=(?:@\w|(?:private |internal )?fun ))""")).flatMap { part ->
            val windows = opens.findAll(part).count()
            val registers = Regex("""\bRegisterAppLockWindow\(\)""").findAll(part).count()
            if (windows > registers) listOf("$path: a window without RegisterAppLockWindow() in ${part.lineSequence().firstOrNull { "fun " in it }}") else emptyList()
        }
    }

    @Test fun `every window is known to App lock`() {
        val root = File("src/main/java")
        assertTrue(root.isDirectory, "run from android/app (Gradle's default for unit tests): ${root.absolutePath}")
        val files = root.walkTopDown().filter { it.extension == "kt" }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
        assertTrue(files.keys.containsAll(allowed), "the design system's window files moved")
        val found = files.flatMap { (path, source) -> problems(path, source) }
        if (found.isNotEmpty()) fail("Open windows through QsBottomSheet, QsConfirmDialog or QsDatePickerDialog:\n${found.joinToString("\n")}")
    }

    @Test fun `it finds a planted window`() {
        val screen = "com/qualityspend/app/feature/x/XScreen.kt"
        assertEquals(1, problems(screen, "fun X() {\n    Popup(onDismissRequest = {}) { }\n}").size)
        assertEquals(1, problems(screen, "fun X() {\n    Popup { }\n}").size)
        assertEquals(1, problems(screen, "import androidx.compose.ui.window.Dialog as Raw\n").size)
        assertEquals(0, problems(screen, "// Popup(\nfun X() {\n    QsConfirmDialog(a)\n    QsDatePickerDialog(b)\n}").size)
        val sheets = allowed.last()
        assertEquals(1, problems(sheets, "@Composable\nfun A() {\n    ModalBottomSheet(x) { }\n}\n\nfun B() {\n    Dialog(y) { RegisterAppLockWindow() }\n}").size)
        assertEquals(0, problems(sheets, "@Composable\nfun A() {\n    ModalBottomSheet(x) { RegisterAppLockWindow() }\n}").size)
    }
}
