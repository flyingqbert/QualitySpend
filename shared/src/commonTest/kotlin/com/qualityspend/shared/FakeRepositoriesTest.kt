package com.qualityspend.shared

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.fakeSharedModule
import com.qualityspend.shared.repo.BulkChange
import com.qualityspend.shared.repo.BulkOutcome
import com.qualityspend.shared.repo.BulkTarget
import com.qualityspend.shared.repo.BulkUndone
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.matches
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.qualityspend.shared.model.Money

class FakeRepositoriesTest {

    @Test fun `search matches merchant, note and label names, and server lists trust the server`() {
        val t = FakeQualitySpendData().wayzataSchools.copy(note = "field trip")
        val names = mapOf(FakeQualitySpendData.LABEL_KIDS to "Kids")
        fun hit(q: String) = com.qualityspend.shared.repo.TransactionFilter(search = q).matches(t) { names[it] }
        assertTrue(hit("wayzata"))
        assertTrue(hit("KIDS"))
        assertTrue(hit("trip"))
        kotlin.test.assertFalse(hit("costco"))
        // Server-paged lists (no lookup) keep whatever the server's search returned.
        assertTrue(com.qualityspend.shared.repo.TransactionFilter(search = "spring break").matches(t))
    }

    @Test fun `always categorize updates an existing merchant-is rule instead of duplicating it`() = runTest {
        val b = FakeBackend()
        val before = b.rulesRepo.rules.value.value!!
        val schools = before.first { it.value == "Wayzata Public Schools" }
        val r = b.rulesRepo.alwaysCategorize("wayzata public schools", FakeQualitySpendData.CAT_HOUSEHOLD)
        assertIs<ApiResult.Ok<*>>(r)
        val after = b.rulesRepo.rules.value.value!!
        assertEquals(before.size, after.size)
        val updated = after.first { it.id == schools.id }
        assertEquals(FakeQualitySpendData.CAT_HOUSEHOLD, updated.categoryId)
        assertEquals(schools.labelIds, updated.labelIds) // labels kept
    }

    @Test fun `fake review flow advances and the overview follows`() = runTest {
        val b = FakeBackend()
        val overview = b.overview.overview(b.data.month)
        assertEquals(6, overview.value.value!!.needsReviewCount)
        assertEquals(6, b.transactions.reviewQueue.value.count)
        b.transactions.categorize("txn-chipotle", FakeQualitySpendData.CAT_DINING)
        assertEquals(5, b.transactions.reviewQueue.value.count)
        assertEquals("txn-amazon", b.transactions.nextToReview("txn-chipotle")?.id)
        assertEquals(5, overview.value.value!!.needsReviewCount)

        b.failNext = AppError.Offline
        assertIs<ApiResult.Err>(b.transactions.markReviewed("txn-amazon"))
        assertEquals(5, b.transactions.reviewQueue.value.count)
    }

    @Test fun `fake budgets match the brief and follow category edits`() = runTest {
        val b = FakeBackend()
        val nov = b.budgets.month(b.data.month)
        assertEquals(b.data.budget, nov.value.value)
        assertEquals(b.data.budget, b.overview.overview(b.data.month).value.value!!.budget)

        b.categories.setBudget(FakeQualitySpendData.CAT_DINING, Money(40000))
        val dining = nov.value.value!!.lines.first { it.categoryId == FakeQualitySpendData.CAT_DINING }
        assertEquals(Money(1060), dining.remaining)
        assertEquals(Money(285000), nov.value.value!!.totalBudget)

        b.categories.setRollover(FakeQualitySpendData.CAT_SHOPPING, true)
        assertTrue(nov.value.value!!.lines.first { it.categoryId == FakeQualitySpendData.CAT_SHOPPING }.rollover)

        b.categories.create("Pets", Money(5000), false)
        assertEquals("Pets", nov.value.value!!.lines.last().categoryName)

        b.budgets.setMonthOverride(b.data.month, FakeQualitySpendData.CAT_GAS, null)
        assertEquals(null, nov.value.value!!.lines.first { it.categoryId == FakeQualitySpendData.CAT_GAS }.budget)
        b.budgets.clearMonthOverride(b.data.month, FakeQualitySpendData.CAT_GAS)
        assertEquals(Money(25000), nov.value.value!!.lines.first { it.categoryId == FakeQualitySpendData.CAT_GAS }.budget)

        b.categories.merge(FakeQualitySpendData.CAT_ENTERTAINMENT, FakeQualitySpendData.CAT_SHOPPING)
        assertEquals(Money(28914 + 9748), nov.value.value!!.lines.first { it.categoryId == FakeQualitySpendData.CAT_SHOPPING }.spent)
        assertEquals(b.data.budget.totalSpent, nov.value.value!!.totalSpent)
    }

    @Test fun `fake undo puts the row back exactly`() = runTest {
        val b = FakeBackend()
        val before = b.data.chipotle
        b.transactions.categorize(before.id, FakeQualitySpendData.CAT_GROCERIES)
        b.transactions.restore(before)
        assertEquals(before, b.transactions.get(before.id).let { (it as ApiResult.Ok).value })
        assertEquals(6, b.transactions.reviewQueue.value.count)
    }

    @Test fun `fake lists page, reload to page one or as deep as they were, and lose dropped rows`() = runTest {
        val b = FakeBackend().apply { txnPageSize = 2 }
        val p = b.transactions.pager(TransactionFilter())
        fun loaded() = p.state.value.items.size
        assertEquals(2, loaded())
        kotlin.test.assertFalse(p.state.value.endReached)
        repeat(2) { p.loadMore() }
        assertEquals(6, loaded())
        p.keepDepth = true
        b.reloadLists()
        assertEquals(6, loaded())
        val first = p.state.value.items.first().id
        b.dropTransaction(first)
        assertTrue(p.state.value.items.none { it.id == first })
        p.keepDepth = false
        p.refresh()
        assertEquals(2, loaded())
        repeat(9) { p.loadMore() }
        assertEquals(b.data.transactions.size - 1, loaded())
        assertTrue(p.state.value.endReached)
    }

    @Test fun `a failed create makes nothing`() = runTest {
        val b = FakeBackend()
        b.failNext = AppError.Offline
        assertIs<ApiResult.Err>(b.categories.create("Lunch", null, false))
        b.failNext = AppError.Offline
        assertIs<ApiResult.Err>(b.labelsRepo.create("Trip"))
        assertTrue(b.categories.categories.value.value!!.none { it.name == "Lunch" })
        assertTrue(b.labelsRepo.labels.value.value!!.none { it.name == "Trip" })
    }

    @Test fun `fake bulk files and reviews, keeps splits, and one Undo puts it back until something else edits a row`() = runTest {
        val b = FakeBackend()
        val repo = b.transactions
        fun row(id: String) = b.data.transactions.first { it.id == id }
        suspend fun now(id: String) = (repo.get(id) as ApiResult.Ok).value
        val ids = listOf("txn-chipotle", "txn-cub", "txn-target") // needs review, reviewed, split
        val file = BulkChange.SetCategory(FakeQualitySpendData.CAT_HOUSEHOLD)

        val done = (repo.bulkUpdate(BulkTarget.Rows(ids), file) as ApiResult.Ok).value
        assertEquals(listOf(2, 1, 1), listOf(done.updated, done.reviewed, done.splitsKept))
        assertEquals(done.undo, repo.openBulkUndo.value)
        assertEquals(FakeQualitySpendData.CAT_HOUSEHOLD, now("txn-chipotle").categoryId)
        assertEquals(row("txn-target"), now("txn-target"))
        assertEquals(5, repo.reviewQueue.value.count)
        assertEquals(BulkUndone(2, 0), (repo.undoBulk(done.undo!!) as ApiResult.Ok).value)
        ids.forEach { assertEquals(row(it), now(it)) }

        // Only a split purchase: nothing changed, nothing to undo.
        assertEquals(BulkOutcome(0, 0, 1, null), (repo.bulkUpdate(BulkTarget.Rows(listOf("txn-target")), file) as ApiResult.Ok).value)

        // An edit of one of them closes Undo; so do a rule run and a merge.
        suspend fun label() = (repo.bulkUpdate(BulkTarget.Rows(ids), BulkChange.AddLabel(FakeQualitySpendData.LABEL_KIDS)) as ApiResult.Ok).value.undo!!
        val first = label()
        repo.setNote("txn-amazon", "unrelated")
        assertEquals(first, repo.openBulkUndo.value)
        repo.setNote("txn-cub", "edited")
        assertEquals(null, repo.openBulkUndo.value)
        assertEquals(BulkDisplay.UNDO_CLOSED, (repo.undoBulk(first) as ApiResult.Err).error.message)
        label()
        b.rulesRepo.applyAll()
        assertEquals(null, repo.openBulkUndo.value)
        label()
        b.categories.merge(FakeQualitySpendData.CAT_SHOPPING, FakeQualitySpendData.CAT_HOUSEHOLD)
        assertEquals(null, repo.openBulkUndo.value)
    }

    @Test fun `fake bulk refuses a changed count, gone rows and a queued failure without changing anything`() = runTest {
        val b = FakeBackend()
        val before = b.data.transactions
        val label = BulkChange.AddLabel(FakeQualitySpendData.LABEL_KIDS)
        val filter = TransactionFilter(needsReview = true)
        val changed = (b.transactions.bulkUpdate(BulkTarget.Matching(filter, 5, emptyList()), label) as ApiResult.Err).error
        assertEquals(AppError.CountChanged("The list changed: 6 transactions match now, not 5. Check it and try again."), changed)
        val gone = (b.transactions.bulkUpdate(BulkTarget.Rows(listOf("txn-cub", "txn-gone")), label) as ApiResult.Err).error
        assertEquals(AppError.NotFound(BulkDisplay.ROWS_GONE), gone)
        b.failNext = AppError.Offline
        assertEquals(AppError.Offline, (b.transactions.bulkUpdate(BulkTarget.Rows(listOf("txn-cub")), label) as ApiResult.Err).error)
        before.forEach { assertEquals(it, (b.transactions.get(it.id) as ApiResult.Ok).value) }
        val all = (b.transactions.bulkUpdate(BulkTarget.Matching(filter, 6, emptyList()), label) as ApiResult.Ok).value
        assertEquals(6, all.updated)
    }

    @Test fun `fake categories reject duplicate names`() = runTest {
        val b = FakeBackend()
        assertIs<AppError.DuplicateName>((b.categories.create("groceries", null, false) as ApiResult.Err).error)
        assertIs<ApiResult.Ok<*>>(b.categories.create("Pets", null, false))
        assertEquals(8, b.categories.categories.value.value!!.size)
    }

    @Test fun `fake Koin module resolves every repository`() {
        val koin = startKoin { modules(fakeSharedModule()) }.koin
        try {
            assertEquals(6, koin.get<TransactionsRepository>().reviewQueue.value.count)
            koin.get<OverviewRepository>()
        } finally {
            stopKoin()
        }
    }
}
