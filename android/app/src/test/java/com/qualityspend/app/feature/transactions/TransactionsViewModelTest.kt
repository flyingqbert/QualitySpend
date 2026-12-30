package com.qualityspend.app.feature.transactions

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.model.Category
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.qualityspend.shared.display.TxnView
import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GROCERIES
import com.qualityspend.shared.repo.BulkChange
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.BulkTarget
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionSummary
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.YearMonth
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TransactionsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(needsReview: Boolean = false) = TransactionsViewModel(
        SavedStateHandle(mapOf("needsReview" to needsReview)),
        backend.transactions, backend.categories, backend.labelsRepo, backend.connectionsRepo, backend.clock,
    )

    @Test fun `all view groups by day like m-transactions`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals("Today · Sat, Nov 28", s.groups.first().header)
        assertEquals("Yesterday · Fri, Nov 27", s.groups[1].header)
        assertEquals(listOf("Holiday Station", "Chipotle"), s.groups[1].rows.map { it.merchant })
        val target = s.groups.flatMap { it.rows }.first { it.merchant == "Target" }
        assertEquals("Household · Kids & school", target.splitCategories)
        assertEquals(2, target.splitCount)
        assertEquals(listOf("Kids"), target.labels)
        val cub = s.groups.first().rows.first()
        assertTrue(cub.pending)
        assertEquals(6, s.reviewCount)
    }

    @Test fun `needs review view and swipe to mark reviewed with undo`() = runVm {
        val vm = vm(needsReview = true); collect(vm.state)
        assertEquals(TxnView.NeedsReview, vm.state.value.filters.view)
        assertEquals(6, vm.state.value.groups.sumOf { it.rows.size })
        vm.onAction(TransactionsAction.MarkReviewed("txn-chipotle"))
        assertEquals(5, vm.state.value.groups.sumOf { it.rows.size })
        assertEquals(5, vm.state.value.reviewCount)
        val msg = assertNotNull(vm.state.value.message)
        assertEquals(UiText.res(R.string.txns_marked_reviewed, "Chipotle"), msg.text)
        vm.onAction(TransactionsAction.MessageShown)
        vm.onAction(TransactionsAction.Undo(assertNotNull(msg.undo)))
        assertEquals(6, vm.state.value.reviewCount)
    }

    @Test fun `search applies after a short pause`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.Search("cost"))
        assertEquals("cost", vm.state.value.searchText)
        advanceTimeBy(TransactionsViewModel.SEARCH_DEBOUNCE_MS + 1)
        assertEquals(listOf("Costco"), vm.state.value.groups.flatMap { it.rows }.map { it.merchant })
    }

    @Test fun `date filter picks a year, a month or a range and any time clears it`() = runVm {
        val vm = vm(); collect(vm.state)
        val all = vm.state.value.groups.sumOf { it.rows.size }
        vm.onAction(TransactionsAction.OpenSheet(FilterSheet.Date))
        assertEquals(FilterSheet.Date, vm.state.value.sheet)
        assertEquals(2026, vm.state.value.yearOptions.first())

        vm.onAction(TransactionsAction.PickDates(com.qualityspend.shared.display.DateFilter.InYear(2025)))
        assertEquals(null, vm.state.value.sheet)
        assertEquals("2025", vm.state.value.dateFilterName)
        assertTrue(vm.state.value.groups.isEmpty()) // the sample data is all November 2026

        val nov24 = kotlinx.datetime.LocalDate(2026, 11, 24)
        val nov26 = kotlinx.datetime.LocalDate(2026, 11, 26)
        vm.onAction(TransactionsAction.PickDates(com.qualityspend.shared.display.DateFilter.range(nov24, nov26)))
        assertEquals("Nov 24 – Nov 26, 2026", vm.state.value.dateFilterName)
        val rows = vm.state.value.groups.map { it.header }
        assertTrue(rows.isNotEmpty() && rows.all { "Nov 24" in it || "Nov 25" in it || "Nov 26" in it }, rows.toString())

        vm.onAction(TransactionsAction.PickDates(null))
        assertEquals(null, vm.state.value.dateFilterName)
        assertEquals(all, vm.state.value.groups.sumOf { it.rows.size })
    }

    @Test fun `a date filter shows the total of every match and clearing it hides the total`() = runVm {
        val vm = vm(); collect(vm.state)
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        assertEquals(null, vm.state.value.total) // no date filter, no total
        val nov = com.qualityspend.shared.display.DateFilter.InMonth(kotlinx.datetime.YearMonth(2026, 11))
        vm.onAction(TransactionsAction.PickDates(nov))
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        val all = backend.transactions.pager(com.qualityspend.shared.repo.TransactionFilter(month = nov.month)).state.value.items
        val total = assertNotNull(vm.state.value.total)
        assertEquals(all.count { !it.excluded }, total.count) // expenses only: payments and transfers aren't counted
        assertEquals(com.qualityspend.shared.model.Money(all.filterNot { it.excluded }.sumOf { it.amount.cents }).format(), total.amount)
        // Other filters narrow it too.
        vm.onAction(TransactionsAction.TogglePending)
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        assertEquals(all.count { it.pending && !it.excluded }, vm.state.value.total!!.count)
        vm.onAction(TransactionsAction.PickDates(null))
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        assertEquals(null, vm.state.value.total)
    }

    @Test fun `search matches label names too`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.Search("kids"))
        advanceTimeBy(TransactionsViewModel.SEARCH_DEBOUNCE_MS + 1)
        val merchants = vm.state.value.groups.flatMap { it.rows }.map { it.merchant }
        kotlin.test.assertTrue("Target" in merchants && "Wayzata Public Schools" in merchants, merchants.toString())
    }

    @Test fun `pending and category filters combine and clear`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.TogglePending)
        assertEquals(listOf("Cub Foods"), vm.state.value.groups.flatMap { it.rows }.map { it.merchant })
        vm.onAction(TransactionsAction.OpenSheet(FilterSheet.Category))
        assertEquals(FilterSheet.Category, vm.state.value.sheet)
        vm.onAction(TransactionsAction.PickCategory(CAT_DINING))
        assertEquals(null, vm.state.value.sheet)
        assertEquals("Dining out", vm.state.value.categoryFilterName)
        assertTrue(vm.state.value.isEmpty)
        vm.onAction(TransactionsAction.ClearFilters)
        assertEquals(12, vm.state.value.groups.sumOf { it.rows.size })
    }

    @Test fun `uncategorized filter`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.PickCategory(Category.UNCATEGORIZED_ID))
        assertEquals("Uncategorized", vm.state.value.categoryFilterName)
        assertEquals(listOf("Amazon"), vm.state.value.groups.flatMap { it.rows }.map { it.merchant })
    }

    // ---------- Selecting several (design/multi-select/plan.md §8) ----------

    /** The fake's rows, [size] a page, like the server's list: a new pager has page one only. */
    private inner class PagedTransactions(private val size: Int = 2) : TransactionsRepository by backend.transactions {
        val pagers = mutableListOf<PagedPager>()
        /** Rows the server no longer has. */
        val gone = MutableStateFlow(emptySet<String>())
        /** The list has reloaded by the time a save's answer arrives. */
        var goneWithSave: Set<String> = emptySet()
        override suspend fun bulkUpdate(target: BulkTarget, change: BulkChange) =
            backend.transactions.bulkUpdate(target, change).also { gone.value += goneWithSave }
        var summaries = 0
        var summaryGate: CompletableDeferred<Unit>? = null
        /** Every match, for one filter; null = the fake's own count. */
        var countFor: (TransactionFilter) -> Int? = { null }

        override fun pager(filter: TransactionFilter): TransactionPager = PagedPager(backend.transactions.pager(filter)).also { pagers += it }
        override suspend fun summary(filter: TransactionFilter): ApiResult<TransactionSummary> {
            summaries++
            summaryGate?.await()
            val r = backend.transactions.summary(filter)
            val n = countFor(filter) ?: return r
            return ApiResult.Ok((r as ApiResult.Ok).value.copy(count = n))
        }
        /** Lists reload on their own: a rule run elsewhere, a refused save. */
        suspend fun reloadAll() = pagers.forEach { it.refresh() }

        inner class PagedPager(private val all: TransactionPager) : TransactionPager {
            private val depth = MutableStateFlow(size)
            override val filter get() = all.filter
            override var keepDepth = false
            private fun cut(p: PagedState, n: Int, gone: Set<String>) = p.items.filter { it.id !in gone }
                .let { p.copy(items = it.take(n), endReached = it.size <= n) }
            override val state: StateFlow<PagedState> = combine(all.state, depth, gone, ::cut)
                .stateIn(CoroutineScope(dispatcher), SharingStarted.Eagerly, cut(all.state.value, size, gone.value))
            override suspend fun refresh() { if (!keepDepth) depth.value = size }
            override suspend fun loadMore() { depth.value += size }
        }
    }

    private val paged = PagedTransactions()
    private fun pagedVm() = TransactionsViewModel(
        SavedStateHandle(), paged, backend.categories, backend.labelsRepo, backend.connectionsRepo, backend.clock,
    )
    private fun TransactionsViewModel.rows() = state.value.groups.flatMap { it.rows }
    private fun TransactionsViewModel.view() = assertNotNull(state.value.selecting)
    private fun TransactionsViewModel.say(): String? = (state.value.message?.text as? UiText.Plain)?.text
    private fun TransactionsViewModel.tick(vararg ids: String) {
        onAction(TransactionsAction.StartSelecting(ids.first()))
        ids.drop(1).forEach { onAction(TransactionsAction.ToggleRow(it)) }
    }
    private fun TransactionsViewModel.file(category: String = CAT_GROCERIES) = onAction(TransactionsAction.ApplyBulk(BulkChange.SetCategory(category)))
    private fun TestScope.counted() = advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
    private fun row(id: String) = backend.transactions.pager(TransactionFilter()).state.value.items.first { it.id == id }

    @Test fun `a long press starts with that row, Select with none, and cancel changes nothing`() = runVm {
        val vm = vm(); collect(vm.state)
        assertTrue(vm.state.value.canSelect)
        vm.onAction(TransactionsAction.StartSelecting("txn-chipotle"))
        assertEquals("1 selected", vm.view().title)
        assertEquals(setOf("txn-chipotle"), vm.view().ticked)
        vm.onAction(TransactionsAction.ToggleRow("txn-chipotle"))
        assertEquals("0 selected", vm.view().title) // still selecting
        assertFalse(vm.view().canAct)
        vm.onAction(TransactionsAction.CancelSelecting)
        assertNull(vm.state.value.selecting)
        vm.onAction(TransactionsAction.StartSelecting())
        assertEquals("0 selected", vm.view().title)
        vm.onAction(TransactionsAction.SelectAll)
        assertEquals("12 selected", vm.view().title)
        vm.onAction(TransactionsAction.SelectAll) // Clear
        assertEquals("0 selected", vm.view().title)
        assertNull(vm.state.value.message)
    }

    @Test fun `applying ends selecting, says what happened and offers Undo`() = runVm {
        val vm = vm(); collect(vm.state)
        val before = listOf("txn-cub", "txn-chipotle", "txn-target").map(::row)
        vm.tick("txn-cub", "txn-chipotle", "txn-target")
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.Category))
        assertEquals("3 selected. Marks 1 reviewed. 1 split purchase keeps its split.", vm.view().categorySubtitle)
        assertTrue(vm.state.value.bulkCategories.isNotEmpty() && vm.state.value.bulkCategories.none { it.selected || it.id == null })
        vm.file()
        assertNull(vm.state.value.selecting)
        assertNull(vm.state.value.bulkSheet)
        assertEquals("Filed 2 as Groceries. 1 marked reviewed. 1 split purchase kept its split.", vm.say())
        assertEquals(CAT_GROCERIES, row("txn-chipotle").categoryId)
        val undo = assertNotNull(vm.state.value.message?.undo)
        vm.onAction(TransactionsAction.MessageShown)
        vm.onAction(TransactionsAction.Undo(undo))
        assertEquals("Put 2 back.", vm.say())
        assertEquals(before, before.map { row(it.id) })
        // Tapped again, just as it closed.
        vm.onAction(TransactionsAction.Undo(undo))
        assertEquals("These changed since, so there's nothing to undo.", vm.say())
    }

    @Test fun `labels are added and removed`() = runVm {
        val vm = vm(); collect(vm.state)
        val kids = backend.labelsRepo.labels.value.value!!.first { it.name == "Kids" }.id
        vm.tick("txn-cub", "txn-target")
        assertTrue(vm.view().addLabels.any { it.id == kids } && vm.view().removeLabels.any { it.id == kids })
        vm.onAction(TransactionsAction.ApplyBulk(BulkChange.AddLabel(kids)))
        assertEquals("Added Kids to 2.", vm.say())
        vm.tick("txn-cub", "txn-target")
        vm.onAction(TransactionsAction.ApplyBulk(BulkChange.RemoveLabel(kids)))
        assertEquals("Removed Kids from 2.", vm.say())
    }

    @Test fun `a failed save brings the selection back, unless he has moved on`() = runVm {
        val vm = vm(needsReview = true); collect(vm.state)
        vm.tick("txn-chipotle", "txn-amazon")
        backend.failNext = AppError.Offline
        vm.file()
        assertEquals("2 selected", vm.view().title)
        assertTrue(vm.view().canAct)
        assertEquals(AppError.Offline.message, vm.say())
        assertNull(vm.state.value.message?.undo)
        // Again, and it works.
        vm.file()
        assertNull(vm.state.value.selecting)
        assertEquals("Filed 2 as Groceries. 2 marked reviewed.", vm.say())
    }

    @Test fun `a new category and a new label apply to the selection`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-cub", "txn-chipotle")
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewCategory()))
        vm.onAction(TransactionsAction.EditNewCategory(CategoryForm(name = "Lunch", noBudget = true)))
        vm.onAction(TransactionsAction.SaveNewCategory)
        assertEquals("Filed 2 as Lunch. 1 marked reviewed.", vm.say())
        assertNull(vm.state.value.bulkSheet)

        vm.tick("txn-cub")
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewLabel()))
        vm.onAction(TransactionsAction.NewLabelText(" Work "))
        vm.onAction(TransactionsAction.SaveNewLabel)
        assertEquals("Added Work to 1.", vm.say())
        assertNull(vm.state.value.selecting)

        // It can't be created: the ticks stay.
        vm.tick("txn-cub")
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewLabel("Trip")))
        backend.failNext = AppError.Offline
        vm.onAction(TransactionsAction.SaveNewLabel)
        assertNull(vm.state.value.bulkSheet)
        assertEquals("1 selected", vm.view().title)
    }

    @Test fun `only split purchases - a message, no sheet`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-target")
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.Category))
        assertNull(vm.state.value.bulkSheet)
        assertEquals("Split purchases keep their splits. Open one to change it.", vm.say())
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.Labels))
        assertEquals(BulkSheet.Labels, vm.state.value.bulkSheet)
    }

    @Test fun `no sync while selecting`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-cub")
        vm.onAction(TransactionsAction.Sync)
        assertFalse(vm.state.value.syncing)
        assertNull(vm.state.value.message) // a sync says how it went
        vm.onAction(TransactionsAction.CancelSelecting)
        vm.onAction(TransactionsAction.Sync)
        assertNotNull(vm.state.value.message)
    }

    @Test fun `a filter that finds nothing keeps selecting, and an emptied list ends it`() = runVm {
        val vm = vm(needsReview = true); collect(vm.state)
        vm.tick("txn-chipotle")
        vm.onAction(TransactionsAction.PickDates(DateFilter.InYear(2025)))
        assertTrue(vm.state.value.isEmpty)
        assertEquals("0 selected", vm.view().title)
        vm.onAction(TransactionsAction.PickDates(null))
        assertEquals("1 selected", vm.view().title)
        // Reviewed on another screen, one after the other.
        vm.rows().map { it.id }.forEach { backend.transactions.markReviewed(it) }
        assertNull(vm.state.value.selecting)
    }

    @Test fun `a tick on page three survives another filter and back, and a reload`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        repeat(2) { vm.onAction(TransactionsAction.LoadMore) }
        assertEquals(6, vm.rows().size)
        val deep = vm.rows().last().id
        vm.tick(deep)
        vm.onAction(TransactionsAction.TogglePending)
        assertEquals("0 selected", vm.view().title)
        vm.onAction(TransactionsAction.TogglePending)
        assertEquals(6, vm.rows().size)
        assertEquals(setOf(deep), vm.view().ticked)
        // A rule run elsewhere reloads the lists.
        paged.reloadAll()
        assertEquals(setOf(deep), vm.view().ticked)
        // One row is gone: the server refuses them all.
        backend.failNext = AppError.NotFound(BulkDisplay.ROWS_GONE)
        vm.file()
        paged.reloadAll()
        assertEquals(setOf(deep), vm.view().ticked)
        assertEquals(BulkDisplay.ROWS_GONE, vm.say())
        // Over: reloads are one page again.
        vm.onAction(TransactionsAction.CancelSelecting)
        paged.reloadAll()
        assertEquals(2, vm.rows().size)
    }

    @Test fun `ticking under another filter starts over there`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        repeat(2) { vm.onAction(TransactionsAction.LoadMore) }
        vm.tick(vm.rows().last().id)
        vm.onAction(TransactionsAction.SetView(TxnView.NeedsReview))
        val here = vm.rows().first().id
        vm.onAction(TransactionsAction.ToggleRow(here))
        assertEquals(setOf(here), vm.view().ticked)
        vm.onAction(TransactionsAction.SetView(TxnView.All))
        assertEquals("0 selected", vm.view().title)
        assertNull(vm.state.value.message)
    }

    @Test fun `all matching counts every match, card payments too, and the total bar only expenses`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        val nov = DateFilter.InMonth(YearMonth(2026, 11))
        vm.onAction(TransactionsAction.PickDates(nov))
        backend.transactions.setExcluded("txn-costco", true) // a card payment, say
        val all = backend.transactions.pager(TransactionFilter(month = nov.month)).state.value.items
        counted()
        vm.onAction(TransactionsAction.StartSelecting())
        assertEquals("Select all 2 shown", vm.view().offer?.text)
        counted()
        assertEquals("Select all ${all.size} matching", vm.view().offer?.text)
        assertEquals(all.count { !it.excluded }, vm.state.value.total?.count)
        vm.onAction(TransactionsAction.SelectAll)
        assertEquals("${all.size} selected", vm.view().title)
        assertEquals(all.size, (vm.view().target as BulkTarget.Matching).expectedCount)
        val asked = paged.summaries
        vm.file()
        assertTrue(vm.say()!!.startsWith("Filed ${all.count { !it.isSplit }} as Groceries."), vm.say())
        counted()
        assertTrue(paged.summaries > asked) // the total may have changed
    }

    @Test fun `a slow count for the old filter is ignored`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        val slow = CompletableDeferred<Unit>()
        paged.summaryGate = slow
        paged.countFor = { if (it.needsReview == true) 6 else 999 }
        vm.onAction(TransactionsAction.StartSelecting())
        counted()
        vm.onAction(TransactionsAction.SetView(TxnView.NeedsReview))
        slow.complete(Unit)
        assertEquals("Select all 2 shown", vm.view().offer?.text)
        counted()
        assertEquals("Select all 6 matching", vm.view().offer?.text)
    }

    @Test fun `the count changed - it's asked for again and the selection stays`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        paged.countFor = { 11 } // the server has 12
        vm.onAction(TransactionsAction.StartSelecting())
        counted()
        vm.onAction(TransactionsAction.SelectAll)
        assertEquals("11 selected", vm.view().title)
        paged.countFor = { null }
        vm.file()
        assertEquals("The list changed: 12 transactions match now, not 11. Check it and try again.", vm.say())
        assertEquals("All matching", vm.view().title)
        assertFalse(vm.view().canAct)
        counted()
        assertEquals("12 selected", vm.view().title)
        assertTrue(vm.view().canAct)
    }

    @Test fun `unticking one of all matching says what's left`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        vm.onAction(TransactionsAction.StartSelecting())
        counted()
        vm.onAction(TransactionsAction.SelectAll)
        vm.onAction(TransactionsAction.ToggleRow(vm.rows().first().id))
        assertEquals("Only 1 loaded row is selected now.", vm.say())
    }

    @Test fun `an edit on the detail takes Undo away, an unrelated one doesn't`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-cub", "txn-chipotle")
        vm.file()
        val until = assertNotNull(vm.state.value.message?.until)
        val watch = launch { until() }
        backend.transactions.setNote("txn-amazon", "for school")
        assertTrue(watch.isActive)
        backend.transactions.categorize("txn-cub", CAT_DINING)
        assertTrue(watch.isCompleted)
    }

    @Test fun `another bulk change's Undo takes the older one away`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-cub", "txn-chipotle")
        vm.file()
        val watch = launch { assertNotNull(vm.state.value.message?.until).invoke() }
        vm.tick("txn-cub")
        vm.file(CAT_DINING)
        assertTrue(watch.isCompleted)
        assertNotNull(vm.state.value.message?.undo)
    }

    @Test fun `a hand-off from elsewhere starts without a selection`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-cub")
        // "See all to review" and notifications open a new entry, so a new ViewModel.
        val next = vm(needsReview = true); collect(next.state)
        assertNull(next.state.value.selecting)
        assertEquals("1 selected", vm.view().title) // the tab's own, for when he goes back
    }

    @Test fun `a refused save where a row is really gone unticks it and says one thing`() = runVm {
        for (reloadedFirst in listOf(false, true)) {
            val vm = pagedVm(); collect(vm.state)
            val said = mutableListOf<String>()
            val watch = launch { vm.state.collect { s -> (s.message?.text as? UiText.Plain)?.let { if (said.lastOrNull() != it.text) said += it.text } } }
            val (stays, leaves) = vm.rows().map { it.id }
            vm.tick(stays, leaves)
            backend.failNext = AppError.NotFound(BulkDisplay.ROWS_GONE)
            if (reloadedFirst) paged.goneWithSave = setOf(leaves)
            vm.file()
            if (!reloadedFirst) paged.gone.value += leaves
            advanceTimeBy(TransactionsViewModel.ROLLBACK_MS + 1)
            assertEquals(setOf(stays), vm.view().ticked)
            assertEquals(listOf(BulkDisplay.ROWS_GONE), said)
            watch.cancel()
        }
    }

    @Test fun `cancelling while the count is asked for doesn't leave the total loading`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        vm.onAction(TransactionsAction.PickDates(DateFilter.InMonth(YearMonth(2026, 11))))
        counted()
        val total = assertNotNull(vm.state.value.total)
        assertFalse(total.loading)
        val slow = CompletableDeferred<Unit>()
        paged.summaryGate = slow
        vm.onAction(TransactionsAction.StartSelecting())
        counted()
        assertTrue(vm.state.value.total!!.loading)
        vm.onAction(TransactionsAction.CancelSelecting)
        counted()
        slow.complete(Unit)
        assertEquals(total, vm.state.value.total)
    }

    @Test fun `rows that change and change back don't leave the total loading`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        vm.onAction(TransactionsAction.PickDates(DateFilter.InMonth(YearMonth(2026, 11))))
        counted()
        val total = assertNotNull(vm.state.value.total)
        val slow = CompletableDeferred<Unit>()
        paged.summaryGate = slow
        backend.transactions.setExcluded("txn-cub", true)
        counted()
        assertTrue(vm.state.value.total!!.loading)
        backend.transactions.setExcluded("txn-cub", false)
        counted()
        slow.complete(Unit)
        assertEquals(total, vm.state.value.total)
    }

    @Test fun `clearing the date filter and picking it again brings the total back`() = runVm {
        val vm = pagedVm(); collect(vm.state)
        val nov = DateFilter.InMonth(YearMonth(2026, 11))
        vm.onAction(TransactionsAction.PickDates(nov))
        counted()
        val total = assertNotNull(vm.state.value.total)
        vm.onAction(TransactionsAction.PickDates(null))
        counted()
        assertNull(vm.state.value.total)
        vm.onAction(TransactionsAction.PickDates(nov))
        counted()
        assertEquals(total, vm.state.value.total)
    }

    /** Creates wait for [gate], so a sheet can be closed meanwhile. */
    private fun slowCreates(gate: CompletableDeferred<Unit>) = TransactionsViewModel(
        SavedStateHandle(), backend.transactions,
        object : CategoriesRepository by backend.categories {
            override suspend fun create(name: String, monthlyBudget: Money?, rollover: Boolean) =
                gate.await().let { backend.categories.create(name, monthlyBudget, rollover) }
        },
        object : LabelsRepository by backend.labelsRepo {
            override suspend fun create(name: String) = gate.await().let { backend.labelsRepo.create(name) }
        },
        backend.connectionsRepo, backend.clock,
    )

    @Test fun `a create whose sheet was closed doesn't reach the selection`() = runVm {
        val form = BulkSheet.NewCategory(CategoryForm(name = "Lunch", noBudget = true))
        val cases = listOf(
            Triple(form, TransactionsAction.SaveNewCategory, BulkSheet.NewCategory()),
            Triple(BulkSheet.NewLabel("Work"), TransactionsAction.SaveNewLabel, BulkSheet.NewLabel()),
        )
        for ((sheet, save, again) in cases) {
            val gate = CompletableDeferred<Unit>()
            val vm = slowCreates(gate); collect(vm.state)
            vm.tick("txn-cub")
            vm.onAction(TransactionsAction.OpenBulkSheet(sheet))
            vm.onAction(save)
            vm.onAction(TransactionsAction.CloseBulkSheet)
            vm.onAction(TransactionsAction.OpenBulkSheet(again))
            gate.complete(Unit)
            assertEquals(again, vm.state.value.bulkSheet)
            assertEquals("1 selected", vm.view().title)
            assertNull(vm.state.value.message)
        }
    }

    @Test fun `a new category that can't be saved - offline closes the sheet, a taken name stays on it`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.tick("txn-cub")
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewCategory(CategoryForm(name = "Lunch", noBudget = true))))
        backend.failNext = AppError.Offline
        vm.onAction(TransactionsAction.SaveNewCategory)
        assertNull(vm.state.value.bulkSheet)
        assertEquals(AppError.Offline.message, vm.say())
        assertEquals("1 selected", vm.view().title)
        vm.onAction(TransactionsAction.MessageShown)
        vm.onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewCategory(CategoryForm(name = "Lunch", noBudget = true))))
        backend.failNext = AppError.DuplicateName("You already have a category named Lunch")
        vm.onAction(TransactionsAction.SaveNewCategory)
        assertNotNull((vm.state.value.bulkSheet as BulkSheet.NewCategory).form.nameError)
        assertNull(vm.state.value.message)
    }
}
