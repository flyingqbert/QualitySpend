package com.qualityspend.shared.fake

import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.RestoreBillTypeRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BillsApi
import com.qualityspend.shared.repo.BillsRepository
import com.qualityspend.shared.repo.BillsRepositoryImpl
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.SeenGuides
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minusMonth
import kotlinx.datetime.plusMonth

/** Sample Budgets › Bills (previews, snapshots, tests): a made-up November with a year of history. */
object FakeBills {
    val month = YearMonth(2026, 11)
    private val electric = listOf(11000L, 20500, 22000, 13000, 12500, 13500, 19000, 32000, 45500, 38000, 34000, 14210)
    private val phone = listOf(9500L, 30000, 30000, 25000, null, 31000, 26500, 26500, 26500, 0, 0, 15500)

    private fun card(id: String, name: String, cents: Long?, payee: String? = null, label: String? = "Bill: $name", kind: BillKind = BillKind.Bill, posted: Boolean = false) =
        BillCard(id, name, kind, cents?.let(::Money), payee, cents != null, fromLabel = posted, labelId = label?.let { "label-$id" }, labelName = label)

    val november = BillMonth(
        month,
        listOf(
            card("bill-electric", "Electric", 14210, "City Power", posted = true),
            card("bill-gas", "Gas", 3850, "Metro Gas"),
            card("bill-internet", "Internet", 6000, "Fiber Net"),
            card("bill-phone", "Phone", 15500, "AT&T"),
            card("bill-trash", "Trash", 0, "Waste Co"),
            card("bill-insurance", "Insurance", 16500),
            card("bill-water", "Water & sewer", 0, "City Water"),
            card("bill-credit", "Credit card", 180000),
            card("bill-hoa", "HOA", 9500),
            card("bill-citi", "Citi", 4000),
            card("bill-target", "Target Card", 12000),
            card("bill-min", "Account Min Balance", 20000, label = null, kind = BillKind.Withholding),
            card("bill-mortgage", "Mortgage holdout", 85000, label = null, kind = BillKind.Withholding),
            card("bill-loan", "Loan Payment", 45000, label = null, kind = BillKind.Withholding),
        ),
        Money(460000),
    )

    fun history(typeId: String, to: YearMonth): List<BillPoint> {
        val values: List<Long?> = when (typeId) {
            "bill-electric" -> electric
            "bill-phone" -> phone
            else -> List(12) { november.cards.firstOrNull { it.typeId == typeId }?.amount?.cents }
        }
        var m = to
        repeat(11) { m = m.minusMonth() }
        return values.mapIndexed { i, v ->
            val month = m.also { m = m.plusMonth() }
            val payee = when (typeId) {
                "bill-phone" -> if (i == 11) "AT&T" else "Verizon"
                "bill-electric" -> "City Power"
                else -> null
            }
            BillPoint(month, v?.let(::Money), payee)
        }
    }

    /**
     * [november] as a household imported it: no card was added by hand, Electric's transaction has posted, and the
     * suggestions are hidden. October has the amounts [history] gives it, so a card keeps its place in November when its
     * amount is removed. Months before that and from January on are empty (December has a withholding set of its own with nothing on
     * the screen, so November's doesn't carry).
     */
    fun sample(): FakeBillsServer {
        val old = FakeBillCard("bill-old-holdout", "Old holdout", BillKind.Withholding, position = november.cards.size, end = month.plusMonth())
        return FakeBillsServer(
            cards = november.cards.mapIndexed { i, c -> FakeBillCard(c.typeId, c.name, c.kind, i, c.labelId) } + old,
            labels = november.cards.mapNotNull { c -> c.labelId?.let { Label(it, c.labelName!!) } },
            entries = november.cards.filterNot { it.fromLabel }.map { FakeBillEntry(it.typeId, month, it.amount!!.cents, it.payee, paid = it.paid) } +
                november.cards.mapNotNull { c ->
                    history(c.typeId, month)[10].let { p -> p.amount?.let { FakeBillEntry(c.typeId, p.month, it.cents, p.payee, paid = true) } }
                } + FakeBillEntry(old.id, month.plusMonth(), 0),
            sums = november.cards.filter { it.fromLabel }.map { FakeLabeledSum(it.labelId!!, month, it.amount!!.cents, it.payee) },
            balances = mapOf(month to november.balanceBefore!!.cents),
            hidden = FakeBillsServer.SUGGESTION_KEYS,
            chartExtras = { typeId, to -> if (november.cards.any { it.typeId == typeId }) history(typeId, to) else null },
        )
    }
}

/** [FakeBillsServer] behind the app's own calls. Calls take turns, as on the server (iOS makes them from several threads). */
internal class FakeBillsApi(
    private val server: FakeBillsServer,
    private val clock: AppClock,
    private val failNext: () -> AppError?,
) : BillsApi {
    private val turn = Mutex()
    private val today get() = clock.today()

    private suspend fun <T> call(line: String, write: Boolean = true, canFail: Boolean = true, block: () -> T): ApiResult<T> {
        if (canFail) failNext()?.let { return ApiResult.Err(it) }
        return turn.withLock {
            try { ApiResult.Ok(server.call(line, write, block)) } catch (e: FakeBillsError) { ApiResult.Err(AppError.fromCode(e.status, e.code, e.message, field = e.field)) }
        }
    }

    override suspend fun month(month: YearMonth) = call("GET /v1/bills/$month", write = false) { server.month(month, today) }
    override suspend fun chart(typeId: String, month: YearMonth) =
        call("GET /v1/bill-types/$typeId/chart", write = false, canFail = false) { server.chart(typeId, month) }
    override suspend fun create(month: YearMonth, req: CreateBillTypeRequest) = call("POST /v1/bills/$month/types") { server.create(month, req, today).first }
    override suspend fun update(typeId: String, req: BillTypeUpdate) = call("PATCH /v1/bill-types/$typeId") { server.update(typeId, req, today) }
    override suspend fun remove(typeId: String, month: YearMonth) = call("POST /v1/bill-types/$typeId/remove") { server.remove(typeId, month, today) }
    override suspend fun restore(typeId: String, req: RestoreBillTypeRequest) = call("POST /v1/bill-types/$typeId/restore") { server.restore(typeId, req, today) }
    override suspend fun dismissSuggestions(req: BillSuggestionsRequest) = call("POST /v1/bill-suggestions/dismiss") { server.dismiss(req) }
    override suspend fun restoreSuggestions(req: BillSuggestionsRequest) = call("POST /v1/bill-suggestions/restore") { server.showAgain(req) }
    override suspend fun setAmount(typeId: String, month: YearMonth, cents: Long) = call("PUT /v1/bills/$month/types/$typeId") { server.setAmount(typeId, month, cents, today) }
    override suspend fun removeAmount(typeId: String, month: YearMonth) = call("DELETE /v1/bills/$month/types/$typeId") { server.removeAmount(typeId, month, today) }
    override suspend fun setBalance(month: YearMonth, cents: Long?) = call("PUT /v1/bills/$month/balance") { server.setBalance(month, cents, today) }
    override suspend fun markGuideSeen(guide: String) = call("PUT /v1/me/guides/$guide") { }
}

/**
 * Budgets › Bills over a [FakeBillsServer]: the app's own repository, so adds, removes and hidden suggestions show at once
 * and roll back as they do on the real server. [failNext] is asked before each load and change; an add that's `Offline`
 * is sent twice, so it fails only when both are.
 */
class FakeBillsRepository private constructor(private val real: BillsRepository) : BillsRepository by real {
    constructor(
        failNext: () -> AppError? = { null },
        server: FakeBillsServer = FakeBills.sample(),
        clock: AppClock = FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), LocalDate(2026, 11, 28)),
    ) : this(BillsRepositoryImpl(FakeBillsApi(server, clock, failNext), CacheCoordinator(), CoroutineScope(Dispatchers.Unconfined)))

    internal constructor(backend: FakeBackend, guides: SeenGuides, coordinator: CacheCoordinator) : this(
        BillsRepositoryImpl(
            FakeBillsApi(backend.billsServer, backend.clock, backend::takeFailure), coordinator, CoroutineScope(Dispatchers.Unconfined), backend.labelsRepo, guides,
        ),
    )
}
