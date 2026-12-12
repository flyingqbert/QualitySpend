package com.qualityspend.app.feature.upcoming

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.UpcomingRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.datetime.LocalDate

/** A date ticker a test moves by hand ("midnight"); null = it hasn't emitted yet. */
class TestDateTicker(start: LocalDate?) : LocalDateTicker {
    val date = MutableStateFlow(start)
    override val dates: Flow<LocalDate> = date.filterNotNull()
}

/** Counts the refetches a view model asks for. */
class CountingUpcoming(private val real: UpcomingRepository) : UpcomingRepository by real {
    var refreshIfStaleCalls = 0
    var refreshCalls = 0

    override suspend fun refreshIfStale(): ApiResult<UpcomingList>? {
        refreshIfStaleCalls++
        return real.refreshIfStale()
    }

    override suspend fun refresh(): ApiResult<UpcomingList> {
        refreshCalls++
        return real.refresh()
    }
}
