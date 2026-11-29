package com.qualityspend.shared

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.fakeSharedModule
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FakeRepositoriesTest {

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
