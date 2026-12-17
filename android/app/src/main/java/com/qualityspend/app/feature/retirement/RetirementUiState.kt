package com.qualityspend.app.feature.retirement

import com.qualityspend.shared.display.AmountVisibility
import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.ui.designsystem.components.ChartTick
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.display.RetirementDeleteText
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementField
import com.qualityspend.shared.display.RetirementPeek
import com.qualityspend.shared.display.RetirementSheet
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.shared.display.retirementDeleteText
import com.qualityspend.shared.display.retirementSheetUi
import com.qualityspend.shared.display.RetirementIncome
import com.qualityspend.shared.display.RetirementPersonCard
import com.qualityspend.shared.display.RetirementScreenDisplay
import com.qualityspend.shared.display.RetirementTable
import com.qualityspend.shared.display.RetirementTogether
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.shared.display.RetirementBalanceCaption
import com.qualityspend.shared.display.RetirementBalanceDisplay
import com.qualityspend.shared.display.RetirementBalanceSheet
import com.qualityspend.shared.model.RetirementLinkOutcome
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.time.Clock
import kotlin.time.Instant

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
    /** The Balance sheet's linked-accounts model (with [sheet] = [RetirementSheetUi.Balance]): order, notes, accounts. */
    val balance: RetirementBalanceSheet? = null,
    /** The Balance sheet's Fix is creating a link token ("Opening Plaid…"). */
    val fixPreparing: Boolean = false,
    /** A link token for this screen's Fix is ready: the Route opens Plaid Link once. */
    val pendingPlaidLink: PendingPlaidLink? = null,
    val confirmDelete: RetirementDeleteText? = null,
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

/** A phase marker on a person's band: [stop] = stops working (hollow), else withdrawals start (filled). */
@Immutable data class ChartMarker(val year: Float, val value: Float, val slot: Int, val stop: Boolean)

/** The display-only timeline: each phase as a share of the longest person's span, so both lanes line up. */
@Immutable data class LaneModel(val working: Float, val waiting: Float, val drawing: Float)

@Immutable
data class PersonCardModel(
    val id: String,
    val slot: Int,
    val card: RetirementPersonCard,
    val lane: LaneModel,
    /** Under Balance today when it syncs: "Synced 3 hours ago · 2 accounts" / "Fidelity needs re-auth" (no amounts). */
    val caption: RetirementBalanceCaption? = null,
)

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

// ---------------------------------------------------------------------------------------------
// Screen-local state and actions
// ---------------------------------------------------------------------------------------------

/** A tap-save editor's visit: the person as it was when the editor opened (Undo restores it). */
data class EditorVisit(val personId: String, val before: RetirementPersonDraft)

/** The snackbar's Undo token after a tap-save visit. */
data class UndoVisit(val personId: String, val before: RetirementPersonDraft)

/** Who may change links (the family's owner) and whom members are told to ask. */
data class RetirementAccess(val canEdit: Boolean = true, val ownerName: String = "")

data class RetirementLocal(
    /** A return slider being dragged (recomputed locally; saved on release). */
    val roiBeforeBp: Int? = null,
    val roiAfterBp: Int? = null,
    val sheet: RetirementSheet? = null,
    val visit: EditorVisit? = null,
    val confirmDeleteId: String? = null,
    val returnsExpanded: Boolean = false,
    val showTable: Boolean = false,
    /** This screen asked for a Plaid Fix (its link token, Link and result belong here). */
    val fixing: Boolean = false,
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
    data class OpenField(val personId: String, val field: RetirementField) : RetirementAction
    data object CloseSheet : RetirementAction

    // Typed editors (Save)
    data class BalanceText(val text: String) : RetirementAction
    data object SaveBalance : RetirementAction
    /** An open Balance sheet's account checkbox: ticking links it to that person (moving it from the other one), unticking unlinks. */
    data class ToggleAccount(val accountId: String, val checked: Boolean) : RetirementAction
    /** Paused for re-auth: "Fix Fidelity" opens Plaid's update mode for [itemId]. */
    data class FixConnection(val itemId: String) : RetirementAction
    data object PlaidLaunched : RetirementAction
    /** A notice handed over by the Add person wizard (shown as a snackbar, with its Undo). */
    data class ShowNotice(val notice: RetirementLinkOutcome) : RetirementAction
    data class PlaidFinished(val outcome: PlaidLinkOutcome) : RetirementAction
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
    hideBalances: Boolean?,
    /** The group showing its real amounts for a few seconds; ignored unless [hideBalances] is true. */
    peeking: RetirementPeek? = null,
    /** Who may change linked accounts (the family's owner). */
    access: RetirementAccess = RetirementAccess(),
    /** For "synced 3 hours ago". */
    now: Instant = Clock.System.now(),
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
                p.id, p.position,
                RetirementDisplay.personCard(p, h.people[i], today, zone, v)
                    .copy(balanceDescription = RetirementBalanceDisplay.cardDescription(r, p, now, zone, v)),
                LaneModel(lane.working.toFloat(), lane.waiting.toFloat(), lane.drawing.toFloat()),
                RetirementBalanceDisplay.caption(r, p, now, zone),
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
        sheet = local.sheet?.let { sheet ->
            val ui = retirementSheetUi(sheet, r, settings, today, zone, hideBalances, peeking)
            val person = (sheet as? RetirementSheet.Settings)?.let { r.person(it.personId) }
            if (ui is RetirementSheetUi.Settings && person != null) RetirementBalanceDisplay.settingsWithSuffix(ui, person, now, zone) else ui
        },
        balance = (local.sheet as? RetirementSheet.Balance)?.let { RetirementBalanceDisplay.sheet(r, it.personId, access.canEdit, access.ownerName, now, zone) },
        // Reaching Delete isn't a reveal: masked whenever Hide balances is on (or not read yet); it has no Eye.
        confirmDelete = local.confirmDeleteId?.let { id -> retirementDeleteText(r, settings, id, today, HiddenAmounts.visibility(hideBalances)) },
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
