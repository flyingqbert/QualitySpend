package com.qualityspend.shared

import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView
import com.qualityspend.shared.display.categoryOptions
import com.qualityspend.shared.display.categoryUsage
import com.qualityspend.shared.display.inlineCategoryOptions
import com.qualityspend.shared.display.nameLookup
import com.qualityspend.shared.display.toRowModel
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TransactionRowsTest {
    private fun cat(id: String, pos: Int, archived: Boolean = false) = Category(id, id.uppercase(), pos, null, false, archived)
    private fun txn(id: String, categoryId: String? = null, splits: List<Split> = emptyList()) = Transaction(
        id, "a1", LocalDate(2026, 11, 27), "Chipotle", Money(2385), false, categoryId, CategorySource.None, null,
        false, true, null, listOf("l1", "gone"), splits,
    )
    private val cats = (1..8).map { cat("c$it", it) } + cat("old", 0, archived = true)

    @Test fun rowModel() {
        val r = txn("t", "c1").toRowModel(cats.nameLookup()) { if (it == "l1") "Trip" else null }
        assertEquals("$23.85", r.amount); assertEquals("C1", r.category); assertEquals(listOf("Trip"), r.labels)
        assertNull(r.splitCategories)
        val s = txn("s", splits = listOf(Split("c1", Money(100)), Split("zzz", Money(100)))).toRowModel(cats.nameLookup()) { null }
        assertEquals("C1 · Uncategorized", s.splitCategories); assertEquals(2, s.splitCount)
    }

    @Test fun optionsPutSuggestedFirstAndSkipArchived() {
        val o = categoryOptions(cats, selectedId = "c2", suggestedId = "c5", includeUncategorized = true)
        assertEquals(listOf("c5", "c1", "c2", "c3", "c4", "c6", "c7", "c8", null), o.map { it.id })
        assertEquals(true, o.first().suggested); assertEquals(true, o[2].selected)
    }

    @Test fun inlineKeepsSuggestedSelectedAndMostUsed() {
        val o = categoryOptions(cats, selectedId = "c8", suggestedId = "c7")
        val usage = categoryUsage(listOf(txn("1", "c3"), txn("2", "c3"), txn("3", splits = listOf(Split("c4", Money(1)), Split("c3", Money(1))))))
        assertEquals(mapOf("c3" to 3, "c4" to 1), usage)
        // c7 suggested, c3 and c4 most used, then by position (c1, c2, c5), plus selected c8.
        assertEquals(listOf("c7", "c1", "c2", "c3", "c4", "c5", "c8"), inlineCategoryOptions(o, usage, cats).map { it.id })
    }

    @Test fun filters() {
        val f = TxnFilters(view = TxnView.NeedsReview, pending = true, search = "  ").toFilter()
        assertEquals(true, f.needsReview); assertEquals(true, f.pending); assertNull(f.search)
        assertEquals(false, TxnFilters().narrowed)
    }
}

class SplitTextTest {
    @Test fun sums() {
        val s = com.qualityspend.shared.display.SplitText
        assertEquals(2599L, s.cents("25.99")); assertNull(s.cents("-1")); assertNull(s.cents("abc"))
        assertEquals("25.99", s.autoAmount(6419, listOf("38.20")))
        assertEquals("0.00", s.autoAmount(6419, listOf("70")))
        assertEquals("$1.00 over", s.balance(100, listOf("2.00")).text)
        assertEquals("Fully allocated", s.balance(6419, listOf("38.20", "25.99")).text)
    }
}
