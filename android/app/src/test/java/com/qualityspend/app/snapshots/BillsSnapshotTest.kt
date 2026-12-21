package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import com.qualityspend.app.feature.bills.BillSheetState
import com.qualityspend.app.feature.bills.BillsContent
import com.qualityspend.app.feature.bills.BillsGuide
import com.qualityspend.app.feature.bills.BillsLocal
import com.qualityspend.app.feature.bills.BillsOver
import com.qualityspend.app.feature.bills.BillsSheets
import com.qualityspend.app.feature.bills.BillsUiState
import com.qualityspend.app.feature.bills.FieldProblem
import com.qualityspend.app.feature.bills.LabelSave
import com.qualityspend.app.feature.bills.billsUiState
import com.qualityspend.app.feature.budgets.BudgetsScreen
import com.qualityspend.app.feature.budgets.BudgetsView
import com.qualityspend.app.feature.budgets.previewBudgetsState
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.fake.FakeAppClock
import com.qualityspend.shared.fake.FakeBillCard
import com.qualityspend.shared.fake.FakeBillEntry
import com.qualityspend.shared.fake.FakeBills
import com.qualityspend.shared.fake.FakeBillsRepository
import com.qualityspend.shared.fake.FakeBillsServer
import com.qualityspend.shared.fake.FakeLabeledSum
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.Label
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

private val december = YearMonth(2026, 12)
private val today = LocalDate(2026, 12, 20)
private val plainLabels = listOf(Label("car", "Car"), Label("kids", "Kids"), Label("utilities", "Utilities"))

/** Cards, suggestions and charts as the server (the fake one, which follows its rules) sends them. */
private class Household(private val server: FakeBillsServer, private val labels: List<Label>, private val date: LocalDate = today) {
    private val repo = FakeBillsRepository(server = server, clock = FakeAppClock(Instant.parse("${date}T18:00:00Z"), date))
    private fun <T> ok(r: ApiResult<T>): T = (r as ApiResult.Ok).value
    private fun month(m: YearMonth) = runBlocking { ok(repo.refresh(m)) }

    fun state(m: YearMonth = december, local: BillsLocal = BillsLocal()): BillsUiState =
        billsUiState(Loadable(month(m)), labels, local, m, thisMonth = YearMonth(date.year, date.month))

    /** [m] with a card's sheet open: its chart, or (with [setup]) as it opens right after Add. */
    fun sheet(card: String, m: YearMonth = december, setup: BillAddResult? = null, over: BillsOver? = null, saving: LabelSave? = null): BillsUiState {
        val s = BillSheetState(month(m).cards.first { it.name == card }, m, setup = setup, loading = false, labelSave = saving)
        return state(m, BillsLocal(sheet = if (setup != null) s else s.copy(loading = true).withHistory(runBlocking { ok(repo.history(s.typeId, m)) }), over = over))
    }
}

private fun bill(id: String, position: Int, label: String? = null, name: String = id, start: YearMonth? = december) =
    FakeBillCard(id, name, position = position, labelId = label, start = start)

private fun firstVisit() = Household(FakeBillsServer(), plainLabels)

/** Phone's transaction has posted, Electricity has a label but nothing has posted, and Gas has no label. */
private fun someAdded(): Household {
    val labels = plainLabels + Label("l-phone", "Bill: Phone") + Label("l-electricity", "Bill: Electricity")
    return Household(
        FakeBillsServer(
            listOf(bill("Phone", 0, "l-phone"), bill("Electricity", 1, "l-electricity"), bill("Gas", 2)), labels,
            sums = listOf(FakeLabeledSum("l-phone", december, 15500, "AT&T")),
        ),
        labels,
    )
}

/** The sample November, as a household imported it. */
private fun imported(date: LocalDate = LocalDate(2026, 11, 28)) =
    Household(FakeBills.sample(), FakeBills.november.cards.mapNotNull { c -> c.labelId?.let { Label(it, c.labelName!!) } } + Label("label-kids", "Kids"), date)

/** Dish held the label until January, then Cable until December, then TV. */
private fun oldCards(): Household {
    val labels = listOf(Label("l-cable", "Bill: Cable"), Label("l-phone", "Bill: Phone"), Label("kids", "Kids"))
    val months = (1..11).map { YearMonth(2026, it) }
    return Household(
        FakeBillsServer(
            listOf(
                bill("Dish", 0, "l-cable").copy(start = null, end = YearMonth(2026, 1)),
                bill("Cable", 1, "l-cable").copy(start = null, labelFrom = YearMonth(2026, 1), end = december),
                bill("TV", 2, "l-cable").copy(labelFrom = december),
                bill("Phone", 3, "l-phone"),
            ),
            labels,
            sums = FakeLabeledSum("l-cable", YearMonth(2025, 12), 8000, "Dish Co").let(::listOf) +
                months.map { FakeLabeledSum("l-cable", it, if (it.month.ordinal < 5) 8500 else 8900, "Metro Media") } +
                FakeLabeledSum("l-cable", december, 7300, "StreamBox"),
        ),
        labels,
    )
}

/** Cable was removed and TV has just been added, without a label yet. */
private fun oldLabel(): Household {
    val labels = listOf(Label("l-cable", "Bill: Cable"), Label("l-phone", "Bill: Phone"), Label("kids", "Kids"))
    return Household(
        FakeBillsServer(listOf(bill("Cable", 0, "l-cable").copy(start = null, end = december), bill("TV", 1), bill("Phone", 2, "l-phone")), labels),
        labels,
    )
}

/** Budgets › Bills: the cards and suggestions, adding, a card's sheet, the hints and the walkthrough. */
class BillsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private fun all(name: String, device: DeviceConfig = Phone, content: @Composable () -> Unit) =
        Look.entries.forEach { paparazzi.snap(name, it, device, content) }

    /** Everything under the month switcher, on a phone tall enough to show it whole ([height] and, at 150%, [large] in dp). */
    private fun content(name: String, state: BillsUiState, height: Int, large: Int) = Look.entries.forEach { look ->
        paparazzi.snap(name, look, Phone.copy(screenHeight = ((if (look == Look.LargeFont) large else height) * 2.75).toInt())) {
            Box(Modifier.padding(16.dp)) { BillsContent(state, {}) }
        }
    }

    private fun screen(name: String, state: BillsUiState, month: YearMonth = december) = all(name) {
        BudgetsScreen(previewBudgetsState().copy(view = BudgetsView.Bills, monthTitle = Formatters.monthTitle(month)), {}, {}, {}, {}, bills = state)
    }

    private fun sheet(name: String, state: BillsUiState, device: DeviceConfig = Phone) =
        all(name, device) { SheetFrame { BillsSheets(state, {}, asSheet = false) } }

    private val tall = Phone.copy(screenHeight = 3400)

    // ---------- The screen

    @Test fun bills() = screen("bills", imported().state(FakeBills.month), FakeBills.month)
    /** All of it: withholding, "Balance before" and the month's math. */
    @Test fun importedWhole() = content("bills_whole", imported().state(FakeBills.month), 1330, 2650)
    @Test fun firstVisitScreen() = screen("bills_first_visit", firstVisit().state())
    @Test fun firstVisitWhole() = content("bills_first_visit_whole", firstVisit().state(), 960, 1640)
    @Test fun someAddedWhole() = content("bills_some_added", someAdded().state(), 610, 860)

    private fun editing(m: YearMonth, vararg kinds: BillKind) = BillsLocal(editing = BillsEditing(m, kinds.toSet()))

    /** Tools between the header and the cards. */
    @Test fun editing() = content("bills_editing", someAdded().state(local = editing(december, BillKind.Bill)), 1080, 1640)
    @Test fun editingWithholding() = content("bills_editing_withholding", imported().state(FakeBills.month, editing(FakeBills.month, BillKind.Withholding)), 1260, 2520)
    /** Every suggestion hidden: Show suggestions, also right after Hide all. */
    @Test fun editingAllHidden() {
        val h = Household(FakeBillsServer(listOf(bill("Phone", 0), bill("Gas", 1)), plainLabels, hidden = FakeBillsServer.SUGGESTION_KEYS), plainLabels)
        content("bills_editing_all_hidden", h.state(local = editing(december, BillKind.Bill)), 620, 870)
    }
    /** 360dp wide, with long totals beside both words. */
    @Test fun editingSmallPhone() {
        val cards = listOf(bill("Mortgage", 0), bill("Electricity", 1), bill("House", 2).copy(kind = BillKind.Withholding))
        val h = Household(
            FakeBillsServer(
                cards, plainLabels,
                listOf(FakeBillEntry("Mortgage", december, 1_234_567, typed = true), FakeBillEntry("House", december, 1_098_765, typed = true)),
            ),
            plainLabels,
        )
        all("bills_editing_small", Phone.copy(screenWidth = 990, screenHeight = 5000)) {
            Box(Modifier.padding(16.dp)) { BillsContent(h.state(local = editing(december, BillKind.Bill)), {}) }
        }
    }

    @Test fun manyAndSuggestions() {
        val names = listOf("Phone", "Electricity", "Gas", "HOA", "Lawn care", "Gym", "Streaming", "Storage unit", "Daycare")
        val h = Household(FakeBillsServer(names.mapIndexed { i, n -> bill(n, i) }, plainLabels, listOf(FakeBillEntry("HOA", december, 9500, typed = true))), plainLabels)
        content("bills_nine_and_suggestions", h.state(), 860, 1540)
    }

    /** Nothing added and every suggestion hidden: "Show suggestions" brings them back. */
    @Test fun allHidden() {
        val h = Household(FakeBillsServer(hidden = FakeBillsServer.SUGGESTION_KEYS), plainLabels)
        content("bills_all_hidden", h.state(), 690, 860)
    }

    @Test fun locked() = content("bills_locked", imported(today).state(FakeBills.month), 1080, 2150)
    @Test fun unlocked() =
        content("bills_unlocked", imported(today).state(FakeBills.month, BillsLocal(unlocked = setOf(FakeBills.month))), 1400, 2750)
    @Test fun pastEmpty() = content("bills_past_empty", firstVisit().state(YearMonth(2026, 10)), 400, 520)

    // ---------- Right after Add

    @Test fun setup() {
        val h = Household(FakeBillsServer(listOf(bill("Electricity", 0)), plainLabels), plainLabels)
        sheet("bills_setup", h.sheet("Electricity", setup = BillAddResult.New))
    }
    @Test fun setupSaving() {
        val h = Household(FakeBillsServer(listOf(bill("Electricity", 0)), plainLabels), plainLabels)
        sheet("bills_setup_saving", h.sheet("Electricity", setup = BillAddResult.New, saving = LabelSave.Creating))
    }
    /** "Bill: Electricity" exists and is free; "Bill: Phone" is in use. */
    @Test fun setupUse() {
        val labels = plainLabels + Label("l-phone", "Bill: Phone") + Label("l-electricity", "Bill: Electricity")
        val h = Household(FakeBillsServer(listOf(bill("Phone", 0, "l-phone"), bill("Electricity", 1)), labels), labels)
        sheet("bills_setup_use", h.sheet("Electricity", setup = BillAddResult.Back))
    }
    @Test fun setupOldLabel() = sheet("bills_setup_old_label", oldLabel().sheet("TV", setup = BillAddResult.New))

    // ---------- Typed adds, rename, labels

    @Test fun addBill() = sheet(
        "bills_add_error",
        someAdded().state(local = BillsLocal(over = BillsOver.Add(BillKind.Bill, december, name = "Phone", nameError = FieldProblem.Server("You already have a card called Phone.")))),
    )
    @Test fun addWithholding() =
        sheet("bills_add_withholding", someAdded().state(local = BillsLocal(over = BillsOver.Add(BillKind.Withholding, december, name = "Mortgage", amount = "850"))))
    @Test fun addWithholdingErrors() = sheet(
        "bills_add_withholding_errors",
        someAdded().state(local = BillsLocal(over = BillsOver.Add(BillKind.Withholding, december, nameError = FieldProblem.BadName, amountError = true))),
    )
    @Test fun rename() = sheet("bills_rename", someAdded().sheet("Gas", over = BillsOver.Rename("Gas", "Gas", "Natural gas")))
    @Test fun labelPicker() = sheet("bills_label_picker", someAdded().sheet("Electricity", over = BillsOver.LabelPicker))

    // ---------- A card's sheet

    /** Phone: the payee change from Verizon to AT&T is marked; April has no amount (dashed). */
    @Test fun sheet() = sheet("bills_sheet", imported().sheet("Phone", FakeBills.month), tall)
    /** Electric's labeled transaction has posted: a note instead of the amount field. */
    @Test fun postedSheet() = sheet("bills_posted_sheet", imported().sheet("Electric", FakeBills.month), tall)
    /** Withholding: the amount for this month (carries to the next), no label. */
    @Test fun withholdingSheet() = sheet("bills_withholding_sheet", imported().sheet("Mortgage holdout", FakeBills.month), tall)
    /** A locked month: just the chart, the name and the label. */
    @Test fun lockedSheet() = sheet("bills_sheet_locked", imported(today).sheet("Phone", FakeBills.month), tall)

    /** An amount typed in while paying: Remove amount under Save. */
    @Test fun typedSheet() {
        val h = Household(FakeBillsServer(listOf(bill("Gas", 0)), plainLabels, listOf(FakeBillEntry("Gas", december, 3850, typed = true))), plainLabels)
        sheet("bills_typed_sheet", h.sheet("Gas"), tall)
    }
    @Test fun noAmounts() = sheet("bills_sheet_no_amounts", someAdded().sheet("Gas"), tall)

    /** TV's chart goes on from Cable's; November, the last month before TV, is picked. */
    @Test fun chartFromOldCard() = sheet("bills_chart_old_card", oldCards().sheet("TV").let { s -> s.copy(sheet = s.sheet!!.copy(selected = 10)) }, tall)
    /** Cable, opened from November: Dish before it, TV after it. A removed card has no Name, Label or Remove. */
    @Test fun chartInChain() = sheet("bills_chart_chain", oldCards().sheet("Cable", YearMonth(2026, 11)), tall)

    // ---------- Hints and the walkthrough

    @Test fun hintCards() {
        val h = Household(FakeBillsServer(hidden = FakeBillsServer.SUGGESTION_KEYS), plainLabels)
        sheet("bills_hint_cards", h.state(local = BillsLocal(over = BillsOver.Hint(BillsHint.Cards))))
    }
    @Test fun hintWithholding() = sheet("bills_hint_withholding", firstVisit().state(local = BillsLocal(over = BillsOver.Hint(BillsHint.Withholding))))
    @Test fun hintBalance() = sheet("bills_hint_balance", firstVisit().state(local = BillsLocal(over = BillsOver.Hint(BillsHint.Balance))))

    @Test fun guide() = (0..3).forEach { page ->
        all("bills_guide_${page + 1}") { SheetFrame { BillsGuide({}, asSheet = false, initialPage = page) } }
    }
    /** 360 × 640dp: the page scrolls, with "Scroll for more" over the pinned buttons. */
    @Test fun guideSmallPhone() {
        val small = Phone.copy(screenWidth = 990, screenHeight = 1760)
        all("bills_guide_small", small) { SheetFrame { BillsGuide({}, asSheet = false, initialPage = 1) } }
    }
    /** 360dp wide: × and Add stay apart, and names fit. */
    @Test fun suggestionsSmallPhone() = all("bills_suggestions_small", Phone.copy(screenWidth = 990, screenHeight = 4600)) {
        Box(Modifier.padding(16.dp)) { BillsContent(firstVisit().state(), {}) }
    }
}
