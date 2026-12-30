package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_BCU
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_ENTERTAINMENT
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_HOUSEHOLD
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_KIDS
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_SHOPPING
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.DismissedSeries
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.UpcomingCadence
import com.qualityspend.shared.model.UpcomingCharge
import com.qualityspend.shared.model.UpcomingDateKind
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.model.UpcomingSection
import com.qualityspend.shared.model.UpcomingSource
import com.qualityspend.shared.model.UpcomingStatus
import com.qualityspend.shared.repo.UpcomingRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * Upcoming's sample series: the mockup's examples (design/upcoming-expenses/mockups.html, drawn on Fri, Dec 11) moved
 * 13 days earlier to the fake "today", Sat, Nov 28, 2026. As the server would send them: Spotify late (card), Little
 * Sprouts Daycare tomorrow (weekly), Netflix Tue, Dec 1, Xcel Energy Dec 3–6 (about $84), AT&T around Dec 9, State Farm
 * Dec 21 (every 3 months), Amazon Prime later (around Feb 17), Costco Membership date unknown; Venmo and YMCA hidden.
 * The total is the mockup's: about $2,356 (Daycare ×5 + Netflix + Xcel + AT&T + State Farm).
 */
object FakeUpcoming {
    const val SPOTIFY = "s_sampleSpotify00"
    const val DAYCARE = "s_sampleDaycare00"
    const val NETFLIX = "s_sampleNetflix00"
    const val XCEL = "s_sampleXcel00000"
    const val ATT = "s_sampleATT000000"
    const val STATE_FARM = "s_sampleStateFarm"
    const val AMAZON_PRIME = "s_sampleAmazonPri"
    const val COSTCO = "s_sampleCostco000"
    const val VENMO = "s_sampleVenmo0000"
    const val YMCA = "s_sampleYmca00000"

    private fun d(y: Int, m: Int, day: Int) = LocalDate(y, m, day)

    private fun item(
        id: String, merchant: String, status: UpcomingStatus, section: UpcomingSection, cadence: UpcomingCadence?,
        expected: LocalDate?, earliest: LocalDate?, latest: LocalDate?, kind: UpcomingDateKind, usual: Long,
        last: LocalDate, varies: Boolean = false, min: Long = usual, max: Long = usual, dropAfter: LocalDate? = null,
        source: UpcomingSource = UpcomingSource.Detected, onCard: Boolean = false, recent: Int = 6,
    ) = UpcomingCharge(
        id = id, merchant = merchant, status = status, section = section, onCard = onCard, cadence = cadence, stepDays = null,
        expectedOn = expected, earliest = earliest, latest = latest, dateKind = kind, dropAfter = dropAfter,
        usual = Money(usual), amountVaries = varies, min = Money(min), max = Money(max), recentCount = recent, lastChargedOn = last,
        last = Money(if (id == XCEL) 9112 else usual), lastPending = false, source = source,
    )

    /** Every series, as listed with nothing hidden (onCard as the server marks it). */
    val items: List<UpcomingCharge> = listOf(
        item(SPOTIFY, "Spotify", UpcomingStatus.Late, UpcomingSection.Late, UpcomingCadence.Monthly, d(2026, 11, 20), d(2026, 11, 20), d(2026, 11, 20), UpcomingDateKind.Single, 1199, d(2026, 10, 20), dropAfter = d(2026, 12, 20), onCard = true),
        item(DAYCARE, "Little Sprouts Daycare", UpcomingStatus.Upcoming, UpcomingSection.Next30, UpcomingCadence.Weekly, d(2026, 11, 29), d(2026, 11, 29), d(2026, 11, 29), UpcomingDateKind.Single, 31000, d(2026, 11, 22), onCard = true),
        item(NETFLIX, "Netflix", UpcomingStatus.Upcoming, UpcomingSection.Next30, UpcomingCadence.Monthly, d(2026, 12, 1), d(2026, 12, 1), d(2026, 12, 1), UpcomingDateKind.Single, 1549, d(2026, 11, 1), onCard = true),
        item(XCEL, "Xcel Energy", UpcomingStatus.Upcoming, UpcomingSection.Next30, UpcomingCadence.Monthly, d(2026, 12, 4), d(2026, 12, 3), d(2026, 12, 6), UpcomingDateKind.Range, 8400, d(2026, 11, 4), varies = true, min = 7140, max = 9712, onCard = true),
        item(ATT, "AT&T", UpcomingStatus.Upcoming, UpcomingSection.Next30, UpcomingCadence.Monthly, d(2026, 12, 9), d(2026, 12, 3), d(2026, 12, 14), UpcomingDateKind.Around, 9500, d(2026, 11, 9)),
        item(STATE_FARM, "State Farm", UpcomingStatus.Upcoming, UpcomingSection.Next30, UpcomingCadence.Quarterly, d(2026, 12, 21), d(2026, 12, 21), d(2026, 12, 21), UpcomingDateKind.Single, 61200, d(2026, 9, 21), recent = 4),
        item(AMAZON_PRIME, "Amazon Prime", UpcomingStatus.Upcoming, UpcomingSection.Later, UpcomingCadence.Yearly, d(2027, 2, 17), d(2027, 2, 17), d(2027, 2, 17), UpcomingDateKind.Around, 13900, d(2026, 2, 17), recent = 2),
        UpcomingCharge(
            id = COSTCO, merchant = "Costco Membership", status = UpcomingStatus.Unknown, section = UpcomingSection.Unknown,
            onCard = false, cadence = null, stepDays = null, expectedOn = null, earliest = null, latest = null,
            dateKind = UpcomingDateKind.Unknown, dropAfter = null, usual = Money(6500), amountVaries = false,
            min = Money(6500), max = Money(6500), recentCount = 1, lastChargedOn = d(2026, 2, 9), last = Money(6500), lastPending = false,
            source = UpcomingSource.Labeled,
        ),
    )

    /** What each series adds to the next 30 days' total (the server's count: Daycare falls in it 5 times). */
    private val windowCents: Map<String, Long> = mapOf(DAYCARE to 5 * 31000L, NETFLIX to 1549L, XCEL to 8400L, ATT to 9500L, STATE_FARM to 61200L)

    val dismissed: List<DismissedSeries> = listOf(DismissedSeries(VENMO, "Venmo"), DismissedSeries(YMCA, "YMCA"))

    fun list(today: LocalDate): UpcomingList = listWithout(today, emptySet(), dismissed)

    /** The list as the server would send it with [hidden] series hidden too: card rows and the total follow. */
    internal fun listWithout(today: LocalDate, hidden: Set<String>, baseDismissed: List<DismissedSeries>, base: List<UpcomingCharge> = items, total: Money? = null): UpcomingList {
        val shown = base.filterNot { it.id in hidden }
        val late = shown.filter { it.section == UpcomingSection.Late }.take(1)
        val card = (late + shown.filter { it.section == UpcomingSection.Next30 }).take(4).map { it.id }.toSet()
        val totalCents = total?.cents?.let { t -> t - hidden.sumOf { windowCents[it] ?: 0L } }
            ?: shown.sumOf { windowCents[it.id] ?: 0L }
        return UpcomingList(
            today = today,
            horizonDays = 30,
            items = shown.map { it.copy(onCard = it.id in card) },
            total = Money(totalCents),
            totalApprox = true,
            dismissed = (baseDismissed + base.filter { it.id in hidden }.map { DismissedSeries(it.id, it.merchant) }).sortedBy { it.merchant.lowercase() },
        )
    }

    /** Each series' newest charges (up to 6, newest first), as the sheet's "Recent charges" shows them. */
    val charges: Map<String, List<Transaction>> by lazy {
        fun series(id: String, merchant: String, category: String?, last: LocalDate, step: DatePeriod, amounts: List<Long>) =
            id to amounts.mapIndexed { i, cents ->
                var date = last
                repeat(i) { date = date.minus(step) }
                Transaction(
                    id = "txn-$id-$i", accountId = ACCOUNT_BCU, date = date, merchant = merchant, amount = Money(cents),
                    pending = false, categoryId = category, categorySource = CategorySource.Plaid, plaidCategory = null,
                    excluded = false, needsReview = false, note = null, labelIds = emptyList(), splits = emptyList(),
                )
            }
        val month = DatePeriod(months = 1)
        mapOf(
            series(SPOTIFY, "Spotify", CAT_ENTERTAINMENT, d(2026, 10, 20), month, List(6) { 1199L }),
            series(DAYCARE, "Little Sprouts Daycare", CAT_KIDS, d(2026, 11, 22), DatePeriod(days = 7), List(6) { 31000L }),
            series(NETFLIX, "Netflix", CAT_ENTERTAINMENT, d(2026, 11, 1), month, List(6) { 1549L }),
            series(XCEL, "Xcel Energy", CAT_HOUSEHOLD, d(2026, 11, 4), month, listOf(9112L, 7140L, 9712L, 8400L, 7820L, 8155L)),
            series(ATT, "AT&T", CAT_HOUSEHOLD, d(2026, 11, 9), month, List(6) { 9500L }),
            series(STATE_FARM, "State Farm", CAT_HOUSEHOLD, d(2026, 9, 21), DatePeriod(months = 3), List(4) { 61200L }),
            series(AMAZON_PRIME, "Amazon Prime", CAT_SHOPPING, d(2026, 2, 17), DatePeriod(years = 1), List(2) { 13900L }),
            series(COSTCO, "Costco Membership", CAT_SHOPPING, d(2026, 2, 9), month, listOf(6500L)),
        )
    }
}

/**
 * Upcoming in memory: Not recurring and Bring back work (card rows and the total follow), [FakeBackend.failNext] makes
 * the next one fail. [FakeBackend.setUpcoming] swaps in the empty, loading, error or stale states.
 */
internal class FakeUpcomingRepository(private val b: FakeBackend) : UpcomingRepository {
    override val list: StateFlow<Loadable<UpcomingList>> = b.upcomingState.asStateFlow()

    override fun isStale(localToday: LocalDate): Boolean = list.value.value?.let { !it.isFreshFor(localToday) } ?: false
    override suspend fun refresh(): ApiResult<UpcomingList> = list.value.value?.let { ok(it) } ?: ApiResult.Err(list.value.error ?: AppError.Offline)
    override suspend fun refreshIfStale(): ApiResult<UpcomingList>? = if (isStale(b.clock.today())) refresh() else null

    override suspend fun charges(id: String): ApiResult<List<Transaction>> =
        FakeUpcoming.charges[id]?.let { ok(it) } ?: ApiResult.Err(AppError.NotFound())

    override suspend fun dismiss(id: String): ApiResult<Unit> = edit(id, restore = false)
    override suspend fun restore(id: String): ApiResult<Unit> = edit(id, restore = true)

    private fun edit(id: String, restore: Boolean): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val base = b.upcomingBase ?: return ApiResult.Err(AppError.NotFound())
        if (base.items.none { it.id == id } && base.dismissed.none { it.id == id }) return ApiResult.Err(AppError.NotFound())
        if (restore) b.bulk.allEdited()
        // A sample hidden merchant (Venmo, YMCA) brought back has no plan to show: it just leaves the hidden list.
        val next = if (restore) base.copy(dismissed = base.dismissed.filterNot { it.id == id }) else base
        b.upcomingBase = next
        b.upcomingHidden = (if (restore) b.upcomingHidden - id else b.upcomingHidden + id).filter { h -> next.items.any { it.id == h } }.toSet()
        b.upcomingState.value = Loadable(FakeUpcoming.listWithout(next.today, b.upcomingHidden, next.dismissed, next.items, next.total))
        return ok(Unit)
    }
}
