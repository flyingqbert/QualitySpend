package com.qualityspend.app.feature.retirement

import com.qualityspend.shared.display.AmountVisibility
import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementIncome
import com.qualityspend.shared.display.RetirementPersonCard
import com.qualityspend.shared.display.RetirementScreenDisplay
import com.qualityspend.shared.display.RetirementTable
import com.qualityspend.shared.display.RetirementTogether
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth

// ---------------------------------------------------------------------------------------------
// UI state: immutable and already formatted
// ---------------------------------------------------------------------------------------------

@Immutable
data class RetirementUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    /** Loaded, nobody yet: the empty card (no chart, no dock). */
    val empty: Boolean = false,
    /**
     * Hide balances peek groups: the chart card (readout, scrub, value axis, table), each person card, Together and the
     * dock. A masked group was mapped with the mask only (it never holds real text).
     */
    val chart: Hideable<RetirementChartModel>? = null,
    val people: List<Hideable<PersonCardModel>> = emptyList(),
    val together: Hideable<TogetherModel>? = null,
    val canAddPerson: Boolean = true,
    val dock: Hideable<DockModel>? = null,
    /** Hide balances (this device): null until the pref is read (masked). */
    val hideBalances: Boolean? = false,
    /** The returns aren't 7% / 5%: "Reset returns to 7% / 5%" under the assumptions. */
    val resetReturnsText: UiText? = null,
    /** 1.5× font: the dock's "Returns 7% · 5%" row is open (sliders shown). */
    val returnsExpanded: Boolean = false,
    val showTable: Boolean = false,
    val sheet: RetirementSheetUi? = null,
    val confirmDelete: DeleteModel? = null,
    val message: UiMessage? = null,
)

/** One stacked layer per person (position order); values in dollars, at each whole year of [years]. */
@Immutable
data class RetirementChartModel(
    val years: List<Int>,
    /** [person][yearIndex]: the top of each person's band (everyone up to and including them). */
    val tops: List<List<Float>>,
    val slots: List<Int>,
    val yMax: Float,
    val yTicks: List<ChartTick>,
    val xTicks: List<Int>,
    /** Fewer year labels at large text. */
    val xTicksLarge: List<Int>,
    val markers: List<ChartMarker>,
    val names: List<String>,
    /** "Together, peaks at $3.61M in Jul 2041". */
    val readout: String,
    /** [readout] as TalkBack says it ("… peaks at hidden …" while masked). */
    val readoutSpoken: String,
    /** While dragging, by year index: "2041 · Matt $2.39M · Kelly $1.26M · together $3.65M". */
    val scrubReadouts: List<String>,
    val scrubSpoken: List<String>,
    val description: String,
    val table: RetirementTable,
)

@Immutable data class ChartTick(val value: Float, val label: String)

/** A phase marker on a person's band: [stop] = stops working (hollow), else withdrawals start (filled). */
@Immutable data class ChartMarker(val year: Float, val value: Float, val slot: Int, val stop: Boolean)

/** The display-only timeline: each phase as a share of the longest person's span, so both lanes line up. */
@Immutable data class LaneModel(val working: Float, val waiting: Float, val drawing: Float)

@Immutable
data class PersonCardModel(val id: String, val slot: Int, val card: RetirementPersonCard, val lane: LaneModel)

@Immutable
data class TogetherModel(val together: RetirementTogether)

@Immutable
data class DockModel(
    val income: RetirementIncome,
    val roiBeforeBp: Int,
    val roiAfterBp: Int,
    val roiBeforeText: String,
    val roiAfterText: String,
    /** "7% · 5%" (the collapsed Returns row at 1.5× font). */
    val returnsSummary: String,
)

/** Hide balances peek groups on Retirement (one Eye each). Person settings' rows follow that person's card. */
sealed interface RetirementPeek {
    data object Chart : RetirementPeek
    data class Person(val personId: String) : RetirementPeek
    data object Together : RetirementPeek
    data object Dock : RetirementPeek
}

@Immutable
data class DeleteModel(val personId: String, val title: UiText, val body: UiText)

// ---------------------------------------------------------------------------------------------
// Screen-local state and actions
// ---------------------------------------------------------------------------------------------

/** A tap-save editor's visit: the person as it was when the editor opened (Undo restores it). */
data class EditorVisit(val personId: String, val before: RetirementPersonDraft)

/** The snackbar's Undo token after a tap-save visit. */
data class UndoVisit(val personId: String, val before: RetirementPersonDraft)

data class RetirementLocal(
    /** A return slider being dragged (recomputed locally; saved on release). */
    val roiBeforeBp: Int? = null,
    val roiAfterBp: Int? = null,
    val sheet: RetirementSheet? = null,
    val visit: EditorVisit? = null,
    val confirmDeleteId: String? = null,
    val returnsExpanded: Boolean = false,
    val showTable: Boolean = false,
    val message: UiMessage? = null,
)

sealed interface RetirementAction {
    data object Retry : RetirementAction
    /** "Add a person": the Route opens the wizard. */
    data object AddPerson : RetirementAction

    // Dock
    data class DragReturnBefore(val bp: Int) : RetirementAction
    data class DragReturnAfter(val bp: Int) : RetirementAction
    data object ReleaseReturns : RetirementAction
    data object ResetReturns : RetirementAction
    data object ToggleReturns : RetirementAction
    data object ToggleTable : RetirementAction

    // Person card and settings
    data class OpenBalance(val personId: String) : RetirementAction
    data class OpenSettings(val personId: String) : RetirementAction
    data class OpenField(val personId: String, val field: PersonField) : RetirementAction
    data object CloseSheet : RetirementAction

    // Typed editors (Save)
    data class BalanceText(val text: String) : RetirementAction
    data object SaveBalance : RetirementAction
    data class NameText(val text: String) : RetirementAction
    data object SaveName : RetirementAction
    data class PayChange(val form: RetirementPayForm) : RetirementAction
    data object SavePay : RetirementAction

    // Tap-save editors
    data class PickBirth(val month: YearMonth) : RetirementAction
    data object FixWithdrawalAge : RetirementAction
    data class PickStop(val month: YearMonth) : RetirementAction
    data object WorkLonger : RetirementAction
    data class StepWithdrawalAge(val delta: Int) : RetirementAction
    data class SetYears(val years: Int) : RetirementAction

    // Tax
    data object OpenTax : RetirementAction
    data class PickTax(val bp: Int) : RetirementAction
    data object TaxOther : RetirementAction
    data class TaxText(val text: String) : RetirementAction
    data object SaveTax : RetirementAction

    // Delete
    data object AskDelete : RetirementAction
    data object ConfirmDelete : RetirementAction
    data object DismissDelete : RetirementAction

    // Hide balances
    /** A group's Eye: peek for [millis] (accessibility-scaled), or mask it if it's the one showing. */
    data class TogglePeek(val group: RetirementPeek, val millis: Long) : RetirementAction
    /** The screen stopped (background, rotation, navigated on): mask everything. */
    data object MaskAll : RetirementAction

    data class Undo(val token: Any) : RetirementAction
    data object MessageShown : RetirementAction
}

// ---------------------------------------------------------------------------------------------
// Pure mapper: repository values → UI state. Used by the VM, previews and snapshot tests
// ---------------------------------------------------------------------------------------------

fun retirementUiState(
    source: Loadable<Retirement>,
    today: YearMonth,
    zone: TimeZone,
    local: RetirementLocal = RetirementLocal(),
    /** Hide balances: null = not read yet (every group masked; real text is never built). */
    hideBalances: Boolean? = false,
    /** The group showing its real amounts for a few seconds; ignored unless [hideBalances] is true. */
    peeking: RetirementPeek? = null,
): RetirementUiState {
    val r = source.value
        ?: return RetirementUiState(loading = source.error == null, error = source.error?.readMessage, message = local.message, hideBalances = hideBalances)
    val settings = r.settings.withLocal(local)
    val people = r.people
    val base = RetirementUiState(
        staleError = source.error?.readMessage,
        canAddPerson = r.canAddPerson,
        returnsExpanded = local.returnsExpanded,
        showTable = local.showTable,
        message = local.message,
        hideBalances = hideBalances,
    )
    if (people.isEmpty()) return base.copy(empty = true)

    val h = r.household(today, settings)
    val lanes = RetirementScreenDisplay.lanes(h)
    val cards = people.indices.map { i ->
        val p = people[i]
        val lane = lanes[i]
        Hideable.of(hideBalances, peeking == RetirementPeek.Person(p.id)) { v ->
            PersonCardModel(
                p.id, p.position, RetirementDisplay.personCard(p, h.people[i], today, zone, v),
                LaneModel(lane.working.toFloat(), lane.waiting.toFloat(), lane.drawing.toFloat()),
            )
        }
    }
    val defaults = RetirementSettings()
    return base.copy(
        chart = Hideable.of(hideBalances, peeking == RetirementPeek.Chart) { chartModel(r, settings, today, it) },
        people = cards,
        together = if (people.size < 2) null else Hideable.of(hideBalances, peeking == RetirementPeek.Together) { v ->
            TogetherModel(RetirementDisplay.together(people, h, v)!!)
        },
        dock = Hideable.of(hideBalances, peeking == RetirementPeek.Dock) { v ->
            DockModel(
                income = RetirementDisplay.income(h, settings, v)!!,
                roiBeforeBp = settings.roiBeforeBp,
                roiAfterBp = settings.roiAfterBp,
                roiBeforeText = RetirementDisplay.percent(settings.roiBeforeBp),
                roiAfterText = RetirementDisplay.percent(settings.roiAfterBp),
                returnsSummary = RetirementDisplay.returnsSummary(settings),
            )
        },
        resetReturnsText = if (RetirementScreenDisplay.returnsChanged(r.settings)) {
            UiText.res(R.string.retirement_reset_returns, RetirementDisplay.percent(defaults.roiBeforeBp), RetirementDisplay.percent(defaults.roiAfterBp))
        } else null,
        sheet = local.sheet?.let { sheetUi(it, r, settings, today, zone, hideBalances, peeking) },
        // Reaching Delete isn't a reveal: masked whenever Hide balances is on (or not read yet); it has no Eye.
        confirmDelete = local.confirmDeleteId?.let { id -> deleteModel(r, settings, id, today, HiddenAmounts.visibility(hideBalances)) },
    )
}

internal fun RetirementSettings.withLocal(l: RetirementLocal) =
    copy(roiBeforeBp = l.roiBeforeBp ?: roiBeforeBp, roiAfterBp = l.roiAfterBp ?: roiAfterBp)

private fun chartModel(r: Retirement, settings: RetirementSettings, today: YearMonth, v: AmountVisibility): RetirementChartModel {
    val people = r.people
    val c = r.chart(today, settings)
    val series = RetirementDisplay.chartSeries(c, people, v)
    val axis = RetirementDisplay.chartValueAxis(c, v)
    return RetirementChartModel(
        years = c.years,
        tops = series.tops.map { band -> band.map { it.cents / 100f } },
        slots = people.map { it.position },
        yMax = axis.max.cents / 100f,
        yTicks = axis.ticks.map { ChartTick(it.value.cents / 100f, it.label) },
        xTicks = RetirementDisplay.chartYearTicks(c),
        xTicksLarge = RetirementDisplay.chartYearTicks(c, minGapYears = 25),
        markers = series.markers.map { ChartMarker(it.year.toFloat(), it.value.cents / 100f, it.position, it.stop) },
        names = people.map { it.name },
        readout = RetirementDisplay.chartReadout(c, people, v),
        readoutSpoken = RetirementDisplay.chartReadoutSpoken(c, people, v),
        scrubReadouts = series.scrubReadouts,
        scrubSpoken = series.scrubSpoken,
        description = RetirementDisplay.chartDescription(c, people, v),
        table = RetirementDisplay.chartTable(c, people, v),
    )
}

private fun deleteModel(r: Retirement, settings: RetirementSettings, id: String, today: YearMonth, v: AmountVisibility): DeleteModel? {
    val p = r.person(id) ?: return null
    val rest = r.people.filterNot { it.id == id }
    val body = if (rest.isEmpty()) {
        UiText.res(R.string.retirement_delete_body_last)
    } else {
        // Masked: the token itself, so the real amount is never computed into the state.
        val monthly = if (v.isHidden) HiddenAmounts.TEXT else RetirementDisplay.dollars(RetirementMath.household(rest, settings, today).spendDown.afterTax)
        UiText.res(R.string.retirement_delete_body, monthly)
    }
    return DeleteModel(id, UiText.res(R.string.retirement_delete_title, p.name), body)
}
