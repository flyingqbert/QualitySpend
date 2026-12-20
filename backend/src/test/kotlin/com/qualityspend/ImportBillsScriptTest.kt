package com.qualityspend

import com.qualityspend.support.BillsLab
import com.qualityspend.support.BillsLab.Companion.billsLab
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `backend/dev/import-bills.py` against the test database: each row of design/bills-setup/plan.md §8's table. Needs python3 and psql. */
class ImportBillsScriptTest {
    private val clock = TestClock().apply { set("2026-12-20T18:00:00Z") }

    private fun lab(block: suspend BillsLab.() -> Unit) = apiTest(clock = clock) { s -> billsLab(s).block() }

    /** Runs the script over [lines]; returns what it printed. */
    private fun import(vararg lines: String, extra: List<String> = emptyList()): String {
        val data = File.createTempFile("bills", ".txt").apply { writeText(lines.joinToString("\n")); deleteOnExit() }
        val url = URI((System.getenv("TEST_DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/qualityspend_test").removePrefix("jdbc:"))
        val script = System.getProperty("bills.import") ?: "dev/import-bills.py"
        val process = ProcessBuilder(listOf("python3", script, data.path, "dev-matt", "--db", url.path.removePrefix("/")) + extra)
            .redirectErrorStream(true)
            .apply {
                environment()["PGHOST"] = url.host; environment()["PGPORT"] = (if (url.port > 0) url.port else 5432).toString()
                environment()["PGPASSWORD"] = System.getenv("TEST_DATABASE_PASSWORD") ?: "qualityspend"
            }.start()
        val out = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue(), out)
        return out
    }

    private fun BillsLab.rows(): List<String> = s.db.txBlocking {
        query(
            """SELECT t.name, t.kind, t.position, t.end_month, l.name AS label,
                      (SELECT string_agg(to_char(e.month, 'MM') || '=' || e.amount_cents, ' ' ORDER BY e.month) FROM bill_entries e WHERE e.type_id = t.id) AS entries
               FROM bill_types t LEFT JOIN labels l ON l.id = t.label_id WHERE t.user_id = ? ORDER BY t.position, t.end_month NULLS LAST""",
            userId,
        ) { r -> listOf(r.getString("name"), r.getString("kind"), r.getInt("position"), r.getString("end_month")?.take(7), r.getString("label"), r.getString("entries")).joinToString("|") }
    }

    @Test fun `no card with the name - one is made, with its label and months, and a re-run changes nothing`() = lab {
        val data = arrayOf("2026-01|460000|Electric~b~City Power~100~1^O'Hare Fund~w~~200~0^Other~b~~5~0", "2026-02||Electric~b~~110~0^O'Hare Fund~w~~210~0")
        repeat(2) {
            import(*data)
            assertEquals(listOf("Electric|bill|0|null|Bill: Electric|01=100 02=110", "O'Hare Fund|withholding|1|null|null|01=200 02=210"), rows())
        }
        assertEquals(460_000L, month("2026-01").balanceBeforeCents)
        assertEquals(listOf("City Power", null), listOf("2026-01", "2026-02").map { month(it).cards.first().payee })
    }

    @Test fun `one live card - its order and months are updated, and a label picked or used in the app survives`() = lab {
        val mine = label("Utilities"); val taken = label("Bill: Phone")
        val electric = card("ELECTRIC ", position = 7, label = mine, start = "2026-12")
        card("Mobile", position = 8, label = taken, start = "2026-12")
        entry(electric, "2026-01", 1)
        repeat(2) {
            import("2026-01||Electric~b~~100~1^Phone~b~~50~1^Gas~b~~30~1", extra = listOf("--link", "Gas=Nothing here"))
            assertEquals(
                listOf("ELECTRIC |bill|0|null|Utilities|01=100", "Phone|bill|1|null|null|01=50", "Gas|bill|2|null|null|01=30", "Mobile|bill|8|null|Bill: Phone|null"),
                rows(),
            )
        }
        assertEquals(listOf("2026-12", null, mine.toString(), null), stored(electric))
    }

    @Test fun `only removed cards - no new one, months go to the one that ends soonest after, later ones are skipped`() = lab {
        val l = label("L")
        card("Gym", position = 3, label = l, end = "2026-02"); card("gym", position = 4, end = "2026-04")
        repeat(2) {
            val out = import(*(1..5).map { "2026-0$it||Gym~b~~${100 + it}~1" }.toTypedArray())
            assertEquals(listOf("Gym|bill|3|2026-02|L|01=101", "gym|bill|4|2026-04|null|02=102 03=103"), rows())
            assertEquals(listOf(false, true, true), listOf("2026-03 Gym", "2026-04 Gym", "2026-05 Gym").map { "Skipped $it" in out }, out)
        }
    }

    @Test fun `removed and live - months go to the removed one until it ended, then to the live one`() = lab {
        card("Gym", position = 3, end = "2026-03")
        val live = card("Gym", position = 6, start = "2026-03")
        repeat(2) {
            import("2026-02||Gym~b~~102~1", "2026-03||Gym~b~~103~1^Pool~b~~9~1")
            assertEquals(listOf("Gym|bill|0|null|Bill: Gym|03=103", "Pool|bill|1|null|Bill: Pool|03=9", "Gym|bill|3|2026-03|null|02=102"), rows())
        }
        assertEquals("2026-03", stored(live).first())
    }

    @Test fun `two live cards differing by case - the exact name wins, then the lowest position`() = lab {
        card("gas", position = 1); card("Gas", position = 2); card("WATER", position = 5); card("Water ", position = 4)
        import("2026-01||Gas~b~~100~1^Water~b~~50~1")
        assertEquals(setOf("Gas|bill|0|null|Bill: Gas|01=100", "Water |bill|1|null|Bill: Water|01=50"), rows().filter { "01=" in it }.toSet())
    }

    @Test fun `a card of the other kind is skipped and listed, and stays as it was`() = lab {
        val l = label("Mine")
        val gym = card("Gym", position = 5, label = l, start = "2026-12"); entry(gym, "2026-01", 7, typed = true)
        card("Set aside", "withholding", position = 6)
        repeat(2) {
            val out = import("2026-01||GYM~w~~100~0^set aside~b~~50~1^Gas~b~~30~1")
            assertEquals(listOf("Gas|bill|2|null|Bill: Gas|01=30", "Gym|bill|5|null|Mine|01=7", "Set aside|withholding|6|null|null|null"), rows())
            assertTrue("Skipped GYM: the card with this name is bill, the sheet says withholding" in out, out)
            assertTrue("Skipped set aside" in out, out)
        }
    }
}
