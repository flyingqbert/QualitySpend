package com.qualityspend

import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillContinuesOnDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.support.BillsLab
import com.qualityspend.support.BillsLab.Companion.billsLab
import com.qualityspend.support.TestClock
import com.qualityspend.support.amounts
import com.qualityspend.support.apiTest
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A card's chart goes by its label (design/bills-setup/plan.md §2.8 and §9). */
class BillsChartTest {
    private val clock = TestClock().apply { set("2026-12-20T18:00:00Z") }

    private fun lab(block: suspend BillsLab.() -> Unit) = apiTest(clock = clock) { s -> billsLab(s).block() }

    private suspend fun BillsLab.names(card: Any, m: String): Map<String, String?> =
        chart(card, m).points.filter { it.amountCents != null }.associate { it.month to it.cardName }

    /** Cable (removed from December) with an imported, a posted and a typed month, and TV on its label since. */
    private suspend fun BillsLab.cableThenTv(tvName: String = "TV"): Triple<UUID, String, UUID> {
        val l = label("Bill: Cable")
        val cable = card("Cable", label = l, start = "2026-01")
        entry(cable, "2026-09", 9_000); txn(l, "2026-09-03", 1) // imported beats posted
        txn(l, "2026-10-03", 8_000, "Metro Media"); entry(cable, "2026-10", 2, typed = true) // posted beats typed
        entry(cable, "2026-11", 7_000, typed = true)
        removed(cable, "2026-12")
        val tv = added("2026-12", tvName)
        return Triple(cable, tv, l)
    }

    @Test fun `a card on an old card's label shows its months, with the old card's amounts`() = lab {
        val (cable, tv, l) = cableThenTv()
        val before = views("2026-01", "2026-11")
        assertEquals(emptyMap(), chart(tv, "2026-12").amounts())
        picked(tv, l, "2026-12")
        txn(l, "2026-12-03", 6_000)
        val chart = chart(tv, "2026-12")
        assertEquals(mapOf("2026-09" to 9_000L, "2026-10" to 8_000L, "2026-11" to 7_000L, "2026-12" to 6_000L), chart.amounts())
        assertEquals("Metro Media", chart.points.single { it.month == "2026-10" }.payee)
        assertEquals(listOf("Cable", "Cable", "Cable", null), names(tv, "2026-12").values.toList())
        assertEquals(listOf<Long?>(7_500, 9_000, 6_000), listOf(chart.averageCents, chart.highCents, chart.lowCents))
        assertEquals(chart.points, http.get("/v1/bill-types/$tv/history?month=2026-12").body<List<BillPointDto>>())
        assertNull(chart.continuesOn)
        // Only the chart: no month's cards, totals or Left changed. The old card's own chart stops at its end.
        assertEquals(before, views("2026-01", "2026-11"))
        assertEquals(setOf("2026-09", "2026-10", "2026-11"), chart(cable, "2026-12").amounts().keys)
        assertEquals(BillContinuesOnDto("TV", "2026-12"), chart(cable, "2026-12").continuesOn)
    }

    @Test fun `the label changed, cleared, picked again and deleted`() = lab {
        val (cable, tv, l) = cableThenTv()
        val other = label("Other"); txn(other, "2026-06-01", 500)
        picked(tv, l, "2026-12")
        val long = chart(tv, "2026-12")
        assertEquals(3, long.amounts().size)
        // Another label, never held by an ended card: it counts from the start, and none of Cable's months are left.
        picked(tv, other, "2026-12")
        assertEquals(mapOf("2026-06" to 500L), chart(tv, "2026-12").amounts())
        assertNull(chart(cable, "2026-12").continuesOn)
        ok<BillCardDto>(patch(tv, BillTypeUpdate(clearLabel = true)))
        assertEquals(emptyMap(), chart(tv, "2026-12").amounts())
        picked(tv, l, "2026-12")
        assertEquals(long, chart(tv, "2026-12"))
        assertEquals("TV", chart(cable, "2026-12").continuesOn?.cardName)
        // Deleted: only the card's own typed and imported amounts are left.
        ok<BillMonthDto>(amount(tv, "2026-12", 100))
        http.delete("/v1/labels/$l")
        assertEquals(mapOf("2026-12" to 100L), chart(tv, "2026-12").amounts())
        assertNull(chart(cable, "2026-12").continuesOn)
    }

    @Test fun `the worked example - Dish, Cable, TV, month by month`() = lab {
        val l = label("L")
        val dish = card("Dish", label = l, end = "2026-01")
        val cable = card("Cable", position = 1, label = l, labelFrom = "2026-01", start = "2026-01", end = "2026-03")
        val tv = card("TV", position = 2, start = "2026-07")
        val months = (8..12).map { "2025-%02d".format(it) } + (1..7).map { "2026-%02d".format(it) }
        months.forEachIndexed { i, m -> txn(l, "$m-10", 100L + i) }
        val before = views("2025-08", "2026-06")
        assertEquals("2026-07", picked(tv, l, "2026-07").labelFrom)
        assertEquals(before, views("2025-08", "2026-06"))
        val chart = chart(tv, "2026-07")
        assertEquals(
            months.map { m ->
                when {
                    m < "2026-01" -> "Dish"
                    m < "2026-03" -> "Cable"
                    m < "2026-07" -> "nobody"
                    else -> "TV"
                }
            },
            chart.points.map { if (it.amountCents == null) "nobody" else it.cardName ?: "TV" },
        )
        assertEquals(months, chart.points.map { it.month })
        // The middle of the chain: Dish's months and its own, never TV's; the next card, not the newest.
        assertEquals(setOf("Dish", null), names(cable, "2026-07").values.toSet())
        assertEquals("2026-02", chart(cable, "2026-07").amounts().keys.max())
        assertEquals(BillContinuesOnDto("TV", "2026-07"), chart(cable, "2026-07").continuesOn)
        assertEquals(BillContinuesOnDto("Cable", "2026-01"), chart(dish, "2026-07").continuesOn)
        assertNull(chart(tv, "2026-07").continuesOn)
    }

    @Test fun `the card's own typed amount beats the old card's in the same month`() = lab {
        val l = label("L")
        val old = card("Old", label = l, start = "2026-01"); val new = card("New", position = 1, start = "2026-01")
        entry(old, "2026-10", 900); entry(old, "2026-11", 1_000); entry(new, "2026-11", 50, typed = true)
        removed(old, "2026-12")
        picked(new, l, "2026-12")
        assertEquals(mapOf("2026-10" to 900L, "2026-11" to 50L), chart(new, "2026-12").amounts())
        assertEquals(mapOf("2026-10" to "Old", "2026-11" to null), names(new, "2026-12"))
    }

    @Test fun `the same name isn't marked, whatever its case, and a hidden import's months show too`() = lab {
        val (_, again, l) = cableThenTv("CABLE")
        picked(again, l, "2026-12")
        assertEquals(listOf<String?>(null, null, null), names(again, "2026-12").values.toList())
        // Hidden rather than removed: it ends as the label moves.
        val l2 = label("Trash")
        val trash = card("Trash", position = 9, label = l2); entry(trash, "2026-04", 700)
        val garbage = added("2026-12", "Garbage")
        picked(garbage, l2, "2026-12")
        assertEquals(mapOf<String, String?>("2026-04" to "Trash"), names(garbage, "2026-12"))
        assertEquals(BillContinuesOnDto("Garbage", "2026-12"), chart(trash, "2026-12").continuesOn)
    }

    @Test fun `no label, and withholding - the card's own amounts only`() = lab {
        val l = label("L")
        val old = card("Old", label = l, start = "2026-01"); entry(old, "2026-10", 900); removed(old, "2026-12")
        val plain = added("2026-12", "Old")
        assertEquals(emptyMap(), chart(plain, "2026-12").amounts())
        val held = card("Held", "withholding", position = 3, start = "2026-01"); entry(held, "2026-10", 5)
        removed(held, "2026-12")
        assertEquals(setOf("2026-12"), chart(added("2026-12", "Held", "withholding", 9), "2026-12").amounts().keys)
        assertEquals(setOf("2026-10", "2026-11"), chart(held, "2026-12").amounts().keys)
        assertNull(chart(held, "2026-12").continuesOn)
    }

    @Test fun `two cards that ended together - the lowest position supplies the months`() = lab {
        val l = label("L")
        // Shared since before: one removed from December, the other a hidden import that ends as the label moves.
        val a = card("Removed", position = 4, label = l, start = "2026-01"); val b = card("Import", position = 2, label = l)
        entry(a, "2026-08", 100); entry(b, "2026-08", 200); entry(a, "2026-07", 300)
        removed(a, "2026-12")
        val new = added("2026-12", "New")
        picked(new, l, "2026-12")
        assertEquals(mapOf("2026-08" to 200L), chart(new, "2026-12").amounts())
        assertEquals("Import", names(new, "2026-12")["2026-08"])
    }

    @Test fun `a middle card with only typed amounts, and one renamed then removed`() = lab {
        val l = label("L")
        val first = card("First", label = l, start = "2026-01"); entry(first, "2026-05", 500); entry(first, "2026-06", 600)
        val middle = card("Middle", position = 1, start = "2026-01")
        entry(middle, "2026-06", 66, typed = true); entry(middle, "2026-09", 99, typed = true)
        removed(first, "2026-08")
        assertEquals("2026-08", picked(middle, l, "2026-08").labelFrom)
        ok<BillCardDto>(patch(middle, BillTypeUpdate(name = "Center", month = "2026-09")))
        removed(middle, "2026-11")
        val last = added("2026-12", "Last")
        picked(last, l, "2026-12")
        assertEquals(mapOf("2026-05" to 500L, "2026-06" to 66L, "2026-09" to 99L), chart(last, "2026-12").amounts())
        assertEquals(mapOf<String, String?>("2026-05" to "First", "2026-06" to "Center", "2026-09" to "Center"), names(last, "2026-12"))
        assertEquals(BillContinuesOnDto("Center", "2026-08"), chart(first, "2026-12").continuesOn)
        assertEquals(BillContinuesOnDto("Last", "2026-12"), chart(middle, "2026-12").continuesOn)
    }
}
