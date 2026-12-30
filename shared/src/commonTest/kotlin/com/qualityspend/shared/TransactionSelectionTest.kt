package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.MatchingCount
import com.qualityspend.shared.display.SelectAllOffer
import com.qualityspend.shared.display.SelectionToggle
import com.qualityspend.shared.display.TransactionSelection
import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView
import com.qualityspend.shared.display.view
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.repo.BulkTarget
import com.qualityspend.shared.repo.PagedState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Selecting several purchases (design/multi-select/plan.md §2.3, §3, §6.2). */
class TransactionSelectionTest {
    private val all = TxnFilters()
    private val review = TxnFilters(view = TxnView.NeedsReview)
    private val kids = Label("kids", "Kids")
    private val trip = Label("trip", "Trip")
    private val labels = listOf(kids, trip)

    private fun txn(id: String, review: Boolean = false, split: Boolean = false, labels: List<String> = emptyList()): Transaction =
        sampleTxnDto(id, needsReview = review).toDomain()
            .copy(labelIds = labels, splits = if (split) listOf(Split("x", Money(400)), Split("y", Money(600))) else emptyList())

    private fun list(vararg rows: Transaction, end: Boolean = true) = PagedState(rows.toList(), endReached = end, loaded = true)
    private fun rows(n: Int, end: Boolean = true) = PagedState((1..n).map { txn("t$it") }, endReached = end, loaded = true)
    private val PagedState.ids get() = items.map { it.id }
    private fun selected(vararg ids: String, filters: TxnFilters = all) = TransactionSelection(filters, ids.toSet())
    private fun TransactionSelection.view(paged: PagedState, count: Int? = null, filters: TxnFilters = all) =
        view(filters, paged, count?.let { MatchingCount(filters, it) }, labels)

    @Test fun `a tap ticks and unticks, and unticking the last one keeps selecting`() {
        val loaded = listOf("a", "b")
        val one = TransactionSelection(all).toggle("a", all, loaded)
        assertEquals(SelectionToggle(selected("a"), null), one)
        assertEquals(setOf("a", "b"), one.selection.toggle("b", all, loaded).selection.ids)
        val none = one.selection.toggle("a", all, loaded).selection
        assertEquals(selected(), none)
        val v = none.view(rows(2))
        assertEquals("0 selected", v.title)
        assertFalse(v.canAct)
        assertNull(v.target)
    }

    @Test fun `another filter shows no ticks, coming back brings them back, ticking there starts over`() {
        val s = selected("t1", "t2")
        assertEquals("0 selected", s.view(rows(3), filters = review).title)
        assertTrue(s.view(rows(3), filters = review).ticked.isEmpty())
        // The other list settling, with rows or without, changes no tick.
        val there = s.settled(review, rows(1))!!.selection
        assertEquals("2 selected", there.view(rows(3)).title)
        assertEquals(TransactionSelection(review, setOf("t3"), shownFor = review), there.toggle("t3", review, listOf("t3")).selection)
        assertEquals(setOf("t3"), s.apply(SelectAllOffer.Shown(""), review, listOf("t3")).ids)
    }

    @Test fun `every match loaded - select all shown, then clear`() {
        val paged = rows(13)
        val offer = selected("t1").view(paged).offer!!
        assertEquals(SelectAllOffer.Shown("Select all 13 shown"), offer)
        val s = selected("t1").apply(offer, all, paged.ids)
        assertEquals(13, s.ids.size)
        val clear = s.view(paged).offer!!
        assertEquals(SelectAllOffer.Clear("Clear"), clear)
        assertEquals(selected(), s.apply(clear, all, paged.ids))
    }

    @Test fun `more to load - all matching in one tap`() {
        val paged = rows(50, end = false)
        val offer = selected("t1").view(paged, 214).offer!!
        assertEquals(SelectAllOffer.Matching("Select all 214 matching"), offer)
        val s = selected("t1").apply(offer, all, paged.ids)
        val v = s.view(paged, 214)
        assertEquals("214 selected", v.title)
        assertEquals("All matching", v.caption)
        assertEquals(SelectAllOffer.Clear("Clear"), v.offer)
        assertEquals(50, v.ticked.size)
        assertEquals("All 214 matching selected. Marks them reviewed. Split purchases keep their splits.", v.categorySubtitle)
        assertEquals("All 214 matching selected", v.labelsSubtitle)
        assertEquals(BulkTarget.Matching(all.toFilter(), 214, paged.ids), v.target)
        // The next page arrives ticked.
        assertEquals(100, s.view(rows(100, end = false), 214).ticked.size)
    }

    @Test fun `the count isn't known, is for another filter, or is behind the list - the loaded rows`() {
        val paged = rows(50, end = false)
        val shown = SelectAllOffer.Shown("Select all 50 shown")
        assertEquals(shown, selected().view(paged).offer)
        assertEquals(shown, selected().view(all, paged, MatchingCount(review, 214), labels).offer)
        assertEquals(shown, selected().view(paged, 40).offer)
        assertEquals(SelectAllOffer.Clear("Clear"), selected(*paged.ids.toTypedArray()).view(paged).offer)
    }

    @Test fun `over 1,000 match - the loaded rows, then a note`() {
        val paged = rows(50, end = false)
        val offer = selected().view(paged, 1214).offer!!
        assertEquals(SelectAllOffer.Shown("Select all 50 shown"), offer)
        val s = selected().apply(offer, all, paged.ids)
        val note = s.view(paged, 1214).offer!!
        assertEquals(SelectAllOffer.Note("1,214 match. Narrow the filters to change up to 1,000 at once."), note)
        assertEquals(s, s.apply(note, all, paged.ids))
        assertTrue(s.view(paged, 1214).canAct)
        assertEquals(SelectAllOffer.Matching("Select all 1,000 matching"), s.view(paged, 1000).offer)
    }

    @Test fun `over 1,000 ticked by hand can't act`() {
        val paged = rows(1001)
        val v = selected(*paged.ids.toTypedArray()).view(paged)
        assertFalse(v.canAct)
        assertNull(v.target)
        assertEquals("Select up to 1,000 at once.", v.caption)
        assertTrue(selected(*paged.ids.drop(1).toTypedArray()).view(paged).canAct)
    }

    @Test fun `unticking one of all matching leaves the loaded rows and says so`() {
        val paged = rows(50, end = false)
        val s = TransactionSelection(all, allMatching = true)
        val t = s.toggle("t7", all, paged.ids)
        assertEquals("Only the 49 loaded rows are selected now.", t.message)
        assertFalse(t.selection.allMatching)
        assertEquals("49 selected", t.selection.view(paged, 214).title)
        assertFalse("t7" in t.selection.ids)
    }

    @Test fun `all matching without a count waits, and still offers a way on`() {
        val paged = rows(50, end = false)
        val s = TransactionSelection(all, allMatching = true)
        val v = s.view(paged) // refused: the count is being asked again, or that failed
        assertEquals("All matching", v.title)
        assertFalse(v.canAct)
        assertNull(v.target)
        assertEquals(SelectAllOffer.Shown("Select all 50 shown"), v.offer)
        val loaded = s.apply(v.offer!!, all, paged.ids).view(paged)
        assertEquals("50 selected", loaded.title)
        assertTrue(loaded.canAct)
        // Asked again, and now it's too many: the same way on.
        assertEquals(SelectAllOffer.Shown("Select all 50 shown"), s.view(paged, 1001).offer)
        assertFalse(s.view(paged, 1001).canAct)
        assertEquals("215 selected", s.view(paged, 215).title)
    }

    @Test fun `ticks survive loading and errors, and can't be used meanwhile`() {
        val s = selected("t1", "t9")
        val states = listOf(
            PagedState(loading = true), rows(3).copy(loading = true), rows(3).copy(error = AppError.Offline), PagedState(error = AppError.Offline),
        )
        for (paged in states) {
            assertEquals(SelectionToggle(s, null), s.settled(all, paged))
            assertEquals("2 selected", s.view(paged).title)
            assertFalse(s.view(paged).canAct)
        }
        assertNull(s.view(PagedState(loading = true)).offer)
    }

    @Test fun `ticked rows that are really gone lose the tick and are counted`() {
        val two = selected("t1", "t8", "t9").settled(all, rows(3))!!
        assertEquals("2 selected purchases are no longer in this list.", two.message)
        assertEquals(TransactionSelection(all, setOf("t1"), shownFor = all), two.selection)
        assertEquals("1 selected purchase is no longer in this list.", selected("t1", "t9").settled(all, rows(3))!!.message)
        assertNull(two.selection.settled(all, rows(3))!!.message, "said once")
        assertNull(TransactionSelection(all, allMatching = true).settled(all, rows(3))!!.message)
        // Another filter's list never drops them.
        assertEquals(setOf("t1", "t9"), selected("t1", "t9").settled(review, rows(1))!!.selection.ids)
    }

    @Test fun `its own list emptying ends selecting, a chip or search that finds nothing doesn't`() {
        val shown = selected("t1").settled(all, rows(1))!!.selection
        assertNull(shown.settled(all, list()))
        assertNotNull(shown.settled(all, list(end = false)), "more to load")
        assertNotNull(shown.settled(all, PagedState(loading = true)))
        val elsewhere = shown.settled(review, list())!!.selection
        assertEquals(setOf("t1"), elsewhere.ids)
        assertFalse(elsewhere.view(list(), filters = review).canAct)
        // Never had rows here: keep selecting.
        assertNotNull(selected().settled(all, list()))
    }

    @Test fun `subtitles count what will be reviewed and the splits that stay`() {
        val paged = list(txn("a", review = true), txn("b"), txn("s", review = true, split = true), txn("z", review = true))
        val v = selected("a", "b", "s").view(paged)
        assertEquals("3 selected. Marks 1 reviewed. 1 split purchase keeps its split.", v.categorySubtitle)
        assertEquals("3 selected", v.labelsSubtitle)
        assertFalse(v.onlySplits)
        assertEquals(BulkTarget.Rows(listOf("a", "b", "s")), v.target)
        assertEquals("1 selected", selected("b").view(paged).categorySubtitle)
    }

    @Test fun `only split purchases, never known with all matching`() {
        val paged = list(txn("s", split = true), txn("a"), end = false)
        assertTrue(selected("s").view(paged).onlySplits)
        assertTrue(selected("s").view(paged).canAct, "labels still work")
        assertFalse(selected("s", "a").view(paged).onlySplits)
        assertFalse(selected().view(paged).onlySplits)
        val splits = list(txn("s", split = true), end = false)
        assertFalse(TransactionSelection(all, allMatching = true).view(splits, 20).onlySplits)
    }

    @Test fun `labels - one that every row has is only under Remove`() {
        val paged = list(txn("a", labels = listOf("kids")), txn("b", labels = listOf("kids", "trip")), txn("c"))
        val both = selected("a", "b").view(paged)
        assertEquals(listOf(trip), both.addLabels)
        assertEquals(labels, both.removeLabels)
        val none = selected("c").view(paged)
        assertEquals(labels, none.addLabels)
        assertTrue(none.removeLabels.isEmpty())
        val everything = TransactionSelection(all, allMatching = true).view(paged, 3)
        assertEquals(labels, everything.addLabels)
        assertEquals(labels, everything.removeLabels)
    }

    @Test fun `the search is named at the row's end`() {
        val costco = TxnFilters(search = " costco ")
        assertEquals("Search: costco", selected(filters = costco).view(rows(2), filters = costco).caption)
        assertEquals("All matching “costco”", TransactionSelection(costco, allMatching = true).view(rows(2, end = false), 9, costco).caption)
        assertNull(selected("t1").view(rows(2)).caption)
        assertEquals(BulkDisplay.CLEAR, selected("t1", "t2").view(rows(2)).offer?.text)
    }
}
