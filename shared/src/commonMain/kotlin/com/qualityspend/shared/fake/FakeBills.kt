package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.BillsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
}

/** Budgets › Bills over [FakeBills] (November has the sample; other months are empty). */
class FakeBillsRepository(private val failNext: () -> AppError? = { null }) : BillsRepository {
    private val months = HashMap<YearMonth, MutableStateFlow<Loadable<BillMonth>>>()
    private fun flow(m: YearMonth) = months.getOrPut(m) { MutableStateFlow(Loadable()) }
    private fun data(m: YearMonth) = if (m == FakeBills.month) current else BillMonth(m, emptyList(), null)
    private var current = FakeBills.november

    override fun month(month: YearMonth): StateFlow<Loadable<BillMonth>> = flow(month).asStateFlow()

    override suspend fun refresh(month: YearMonth): ApiResult<BillMonth> {
        failNext()?.let { flow(month).value = Loadable(error = it); return ApiResult.Err(it) }
        return ApiResult.Ok(data(month)).also { flow(month).value = Loadable(it.value) }
    }

    override suspend fun history(typeId: String, month: YearMonth): ApiResult<com.qualityspend.shared.model.BillHistory> =
        ApiResult.Ok(com.qualityspend.shared.model.BillHistory(FakeBills.history(typeId, month)))

    override suspend fun setAmount(typeId: String, month: YearMonth, amount: Money): ApiResult<BillMonth> {
        if (month == FakeBills.month) current = current.copy(cards = current.cards.map { if (it.typeId == typeId) it.copy(amount = amount, carried = false, manual = it.kind == BillKind.Bill, paid = it.kind != BillKind.Bill && it.paid) else it })
        return ApiResult.Ok(data(month)).also { flow(month).value = Loadable(it.value) }
    }

    override suspend fun removeAmount(typeId: String, month: YearMonth): ApiResult<BillMonth> {
        if (month == FakeBills.month) current = current.copy(cards = current.cards.map { if (it.typeId == typeId && it.manual) it.copy(amount = null, manual = false, paid = false, payee = null) else it })
        return ApiResult.Ok(data(month)).also { flow(month).value = Loadable(it.value) }
    }

    override suspend fun setBalanceBefore(month: YearMonth, balance: Money?): ApiResult<BillMonth> {
        if (month == FakeBills.month) current = current.copy(balanceBefore = balance)
        return ApiResult.Ok(data(month)).also { flow(month).value = Loadable(it.value) }
    }

    override suspend fun setLabel(typeId: String, labelId: String?): ApiResult<Unit> {
        current = current.copy(cards = current.cards.map { if (it.typeId == typeId) it.copy(labelId = labelId, labelName = labelId?.let { id -> "Label $id" }) else it })
        flow(FakeBills.month).value = Loadable(current)
        return ApiResult.Ok(Unit)
    }
}
