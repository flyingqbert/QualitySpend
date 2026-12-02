package com.qualityspend.app.feature.retirement

import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementIncome
import com.qualityspend.shared.display.RetirementPersonCard
import com.qualityspend.shared.display.RetirementTable
import com.qualityspend.shared.display.RetirementTogether
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.math.max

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
    val chart: RetirementChartModel? = null,
    val people: List<PersonCardModel> = emptyList(),
    val together: TogetherModel? = null,
    val canAddPerson: Boolean = true,
    val dock: DockModel? = null,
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
    /** While dragging, by year index: "2041 · Matt $2.39M · Kelly $1.26M · together $3.65M". */
    val scrubReadouts: List<String>,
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

@Immutable
data class DeleteModel(val personId: String, val title: UiText, val body: UiText)

// ---------------------------------------------------------------------------------------------
// Sheets. Local state says which one is open (and what's typed); the mapper turns it into [RetirementSheetUi].
// One sheet at a time: an editor opened from person settings replaces it and goes back to it when closed.
// ---------------------------------------------------------------------------------------------

enum class PersonField { Balance, Name, Birth, Pay, Stop, WithdrawalAge, Years }

sealed interface RetirementSheet {
    data class Balance(val personId: String, val text: String, val fromSettings: Boolean, val error: UiText? = null) : RetirementSheet
    data class Settings(val personId: String) : RetirementSheet
    data class Name(val personId: String, val text: String, val error: UiText? = null) : RetirementSheet
    data class Birth(val personId: String) : RetirementSheet
    data class Pay(val personId: String, val form: RetirementPayForm) : RetirementSheet
    /** [year]: the year the grid shows (after "Work longer" it jumps to the new latest month's year). */
    data class Stop(val personId: String, val year: Int? = null) : RetirementSheet
    data class WithdrawalAge(val personId: String) : RetirementSheet
    data class Years(val personId: String) : RetirementSheet
    data object Tax : RetirementSheet
    data class TaxOther(val text: String, val error: UiText? = null) : RetirementSheet

    /** Tap-save editors: each tap saves, and closing offers one Undo for the whole visit. */
    val tapSaves: Boolean get() = this is Birth || this is Stop || this is WithdrawalAge || this is Years
    /** Editors opened from person settings (closing goes back to it). */
    val editorOf: String?
        get() = when (this) {
            is Balance -> personId.takeIf { fromSettings }
            is Name -> personId
            is Birth -> personId
            is Pay -> personId
            is Stop -> personId
            is WithdrawalAge -> personId
            is Years -> personId
            else -> null
        }
}

@Immutable
sealed interface RetirementSheetUi {
    data class Balance(val title: UiText, val subtitle: UiText, val text: String, val error: UiText?) : RetirementSheetUi
    data class Settings(val personId: String, val title: UiText, val rows: List<SettingsRow>) : RetirementSheetUi
    data class Name(val text: String, val error: UiText?) : RetirementSheetUi
    data class Birth(
        val title: UiText,
        val subtitle: UiText,
        val selected: YearMonth,
        val earliest: YearMonth,
        val latest: YearMonth,
        /** Withdrawals would start before the stop month: the one-tap fix. */
        val fix: WithdrawalFix?,
    ) : RetirementSheetUi
    data class Pay(val form: RetirementPayForm, val summary: String?) : RetirementSheetUi
    data class Stop(
        val title: UiText,
        val subtitle: UiText,
        val selected: YearMonth,
        val earliest: YearMonth,
        val latest: YearMonth,
        val shownYear: Int,
        val latestText: UiText,
        val workLongerText: UiText?,
    ) : RetirementSheetUi
    data class WithdrawalAge(
        val age: Int,
        val startText: UiText,
        val footer: UiText,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
    ) : RetirementSheetUi
    data class Years(
        val years: Int,
        val presets: List<Int>,
        val untilText: UiText,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
    ) : RetirementSheetUi
    data class Tax(val presets: List<TaxOption>, val otherText: String, val otherSelected: Boolean) : RetirementSheetUi
    data class TaxOther(val text: String, val error: UiText?) : RetirementSheetUi
}

@Immutable data class SettingsRow(val field: PersonField, val title: UiText, val value: UiText)

@Immutable data class TaxOption(val bp: Int, val text: String, val selected: Boolean)

/** Withdrawals would start before the stop month: the reason and the one-tap "Start at 62" (from shared). */
@Immutable data class WithdrawalFix(val text: String, val button: String, val age: Int)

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

    data class Undo(val token: Any) : RetirementAction
    data object MessageShown : RetirementAction
}

val TAX_PRESETS_BP = listOf(1500, 2000, 2200, 2500, 2800, 3200)
val YEARS_PRESETS = listOf(25, 30, 35, 40)

// ---------------------------------------------------------------------------------------------
// Pure mapper: repository values → UI state. Used by the VM, previews and snapshot tests
// ---------------------------------------------------------------------------------------------

fun retirementUiState(
    source: Loadable<Retirement>,
    today: YearMonth,
    zone: TimeZone,
    local: RetirementLocal = RetirementLocal(),
): RetirementUiState {
    val r = source.value
        ?: return RetirementUiState(loading = source.error == null, error = source.error?.readMessage, message = local.message)
    val settings = r.settings.withLocal(local)
    val people = r.people
    val base = RetirementUiState(
        staleError = source.error?.readMessage,
        canAddPerson = r.canAddPerson,
        returnsExpanded = local.returnsExpanded,
        showTable = local.showTable,
        message = local.message,
    )
    if (people.isEmpty()) return base.copy(empty = true)

    val h = RetirementMath.household(people, settings, today)
    val domain = max(1.0, h.people.maxOf { it.span })
    val cards = people.zip(h.people).map { (p, proj) ->
        PersonCardModel(
            p.id, p.position, RetirementDisplay.personCard(p, proj, today, zone),
            LaneModel((proj.yearsWorking / domain).toFloat(), (proj.yearsWaiting / domain).toFloat(), (proj.retirementYears / domain).toFloat()),
        )
    }
    val defaults = RetirementSettings()
    return base.copy(
        chart = chartModel(people, settings, today),
        people = cards,
        together = RetirementDisplay.together(people, h)?.let(::TogetherModel),
        dock = DockModel(
            income = RetirementDisplay.income(h, settings)!!,
            roiBeforeBp = settings.roiBeforeBp,
            roiAfterBp = settings.roiAfterBp,
            roiBeforeText = RetirementDisplay.percent(settings.roiBeforeBp),
            roiAfterText = RetirementDisplay.percent(settings.roiAfterBp),
            returnsSummary = RetirementDisplay.returnsSummary(settings),
        ),
        resetReturnsText = if (r.settings.roiBeforeBp != defaults.roiBeforeBp || r.settings.roiAfterBp != defaults.roiAfterBp) {
            UiText.res(R.string.retirement_reset_returns, RetirementDisplay.percent(defaults.roiBeforeBp), RetirementDisplay.percent(defaults.roiAfterBp))
        } else null,
        sheet = local.sheet?.let { sheetUi(it, r, settings, today, zone) },
        confirmDelete = local.confirmDeleteId?.let { id -> deleteModel(r, settings, id, today) },
    )
}

internal fun RetirementSettings.withLocal(l: RetirementLocal) =
    copy(roiBeforeBp = l.roiBeforeBp ?: roiBeforeBp, roiAfterBp = l.roiAfterBp ?: roiAfterBp)

private fun chartModel(people: List<RetirementPerson>, settings: RetirementSettings, today: YearMonth): RetirementChartModel {
    val c = RetirementMath.chart(people, settings, today)
    val series = RetirementDisplay.chartSeries(c, people)
    val axis = RetirementDisplay.chartValueAxis(c)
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
        readout = RetirementDisplay.chartReadout(c, people),
        scrubReadouts = series.scrubReadouts,
        description = RetirementDisplay.chartDescription(c, people),
        table = RetirementDisplay.chartTable(c, people),
    )
}

private fun deleteModel(r: Retirement, settings: RetirementSettings, id: String, today: YearMonth): DeleteModel? {
    val p = r.person(id) ?: return null
    val rest = r.people.filterNot { it.id == id }
    val body = if (rest.isEmpty()) {
        UiText.res(R.string.retirement_delete_body_last)
    } else {
        UiText.res(R.string.retirement_delete_body, RetirementDisplay.dollars(RetirementMath.household(rest, settings, today).spendDown.afterTax))
    }
    return DeleteModel(id, UiText.res(R.string.retirement_delete_title, p.name), body)
}

private fun sheetUi(sheet: RetirementSheet, r: Retirement, settings: RetirementSettings, today: YearMonth, zone: TimeZone): RetirementSheetUi? {
    fun person(id: String) = r.person(id)
    return when (sheet) {
        is RetirementSheet.Balance -> person(sheet.personId)?.let { p ->
            RetirementSheetUi.Balance(
                UiText.res(R.string.retirement_balance_title, p.name),
                UiText.res(R.string.retirement_balance_updated, RetirementDisplay.balanceUpdatedText(p, zone)),
                sheet.text, sheet.error,
            )
        }
        is RetirementSheet.Settings -> person(sheet.personId)?.let { p -> settingsUi(p, settings, today) }
        is RetirementSheet.Name -> RetirementSheetUi.Name(sheet.text, sheet.error)
        is RetirementSheet.Birth -> person(sheet.personId)?.let { p -> birthUi(p, today) }
        is RetirementSheet.Pay -> RetirementSheetUi.Pay(sheet.form, RetirementDisplay.paySummary(sheet.form))
        is RetirementSheet.Stop -> person(sheet.personId)?.let { p -> stopUi(p, sheet.year, today) }
        is RetirementSheet.WithdrawalAge -> person(sheet.personId)?.let { p ->
            val proj = RetirementMath.project(p, settings, today)
            val turns = RetirementMath.turns(p.birthMonth, p.withdrawalAge)
            val minAge = max(proj.stopAge, RetirementMath.ageAt(p.birthMonth, today))
            RetirementSheetUi.WithdrawalAge(
                age = p.withdrawalAge,
                startText = if (proj.withdrawalMonth == turns) {
                    UiText.res(R.string.retirement_start_label, Formatters.monthShort(proj.withdrawalMonth), p.withdrawalAge)
                } else {
                    UiText.res(R.string.retirement_start_label_stop, Formatters.monthShort(proj.withdrawalMonth))
                },
                footer = UiText.res(R.string.retirement_not_before_stop, Formatters.monthShort(proj.stopMonth), proj.stopAge),
                canDecrease = p.withdrawalAge > max(minAge, RetirementMath.WITHDRAWAL_AGE_MIN),
                canIncrease = p.withdrawalAge < RetirementMath.WITHDRAWAL_AGE_MAX,
            )
        }
        is RetirementSheet.Years -> person(sheet.personId)?.let { p ->
            val proj = RetirementMath.project(p, settings, today)
            RetirementSheetUi.Years(
                years = p.retirementYears,
                presets = YEARS_PRESETS,
                untilText = UiText.res(R.string.retirement_years_until, Formatters.monthShort(proj.endMonth), proj.endAge),
                canDecrease = p.retirementYears > 1,
                canIncrease = p.retirementYears < RetirementMath.RETIREMENT_YEARS_MAX,
            )
        }
        RetirementSheet.Tax -> {
            val presets = TAX_PRESETS_BP.map { TaxOption(it, RetirementDisplay.percent(it), it == settings.taxRateBp) }
            val other = presets.none { it.selected }
            RetirementSheetUi.Tax(presets, if (other) RetirementDisplay.percent(settings.taxRateBp) else "", other)
        }
        is RetirementSheet.TaxOther -> RetirementSheetUi.TaxOther(sheet.text, sheet.error)
    }
}

private fun settingsUi(p: RetirementPerson, settings: RetirementSettings, today: YearMonth): RetirementSheetUi.Settings {
    val proj = RetirementMath.project(p, settings, today)
    val d = p.toDraft()
    val rows = listOf(
        SettingsRow(PersonField.Balance, UiText.res(R.string.retirement_balance_today), UiText.Plain(p.balance.format())),
        SettingsRow(PersonField.Name, UiText.res(R.string.retirement_name), UiText.Plain(p.name)),
        SettingsRow(
            PersonField.Birth, UiText.res(R.string.retirement_birth_date),
            UiText.res(R.string.retirement_birth_value, Formatters.monthShort(p.birthMonth), RetirementDisplay.ageTodayText(p, today)),
        ),
        SettingsRow(PersonField.Pay, UiText.res(R.string.retirement_pay), UiText.Plain(RetirementDisplay.payText(d))),
        SettingsRow(PersonField.Stop, UiText.res(R.string.retirement_stops_working), UiText.Plain(Formatters.monthShort(p.stopWorkMonth))),
        SettingsRow(
            PersonField.WithdrawalAge, UiText.res(R.string.retirement_withdrawals_start_at),
            UiText.res(R.string.retirement_withdrawal_value, p.withdrawalAge, Formatters.monthShort(proj.withdrawalMonth)),
        ),
        SettingsRow(
            PersonField.Years, UiText.res(R.string.retirement_money_lasts),
            UiText.res(R.string.retirement_years_value, p.retirementYears, Formatters.monthShort(proj.endMonth)),
        ),
    )
    return RetirementSheetUi.Settings(p.id, UiText.res(R.string.retirement_person_settings, p.name), rows)
}

/** The one-tap fix, when withdrawals would start before a future stop month. */
internal fun withdrawalFix(p: RetirementPerson, today: YearMonth): WithdrawalFix? =
    RetirementInput.withdrawalFixAge(p, today)?.let { WithdrawalFix(RetirementDisplay.withdrawalFixText(p, it), RetirementDisplay.withdrawalFixButton(it), it) }

private fun birthUi(p: RetirementPerson, today: YearMonth): RetirementSheetUi.Birth {
    val range = RetirementInput.birthRange(p, today)
    val earliest = range.start
    val latest = range.endInclusive
    return RetirementSheetUi.Birth(
        title = UiText.res(R.string.retirement_birth_title, p.name),
        subtitle = UiText.res(R.string.retirement_birth_subtitle, RetirementDisplay.ageTodayText(p, today)),
        selected = p.birthMonth,
        earliest = earliest,
        latest = latest,
        fix = withdrawalFix(p, today),
    )
}

private fun stopUi(p: RetirementPerson, year: Int?, today: YearMonth): RetirementSheetUi.Stop {
    val range = RetirementInput.stopRange(p, today)
    val earliest = range.start
    val latest = range.endInclusive
    val turns = RetirementMath.turns(p.birthMonth, p.withdrawalAge)
    return RetirementSheetUi.Stop(
        title = UiText.res(R.string.retirement_stop_title, p.name),
        subtitle = UiText.res(R.string.retirement_stop_subtitle, Formatters.monthShort(p.stopWorkMonth)),
        selected = p.stopWorkMonth,
        earliest = earliest,
        latest = latest,
        shownYear = year ?: p.stopWorkMonth.year.coerceIn(earliest.year, latest.year),
        latestText = UiText.res(R.string.retirement_stop_latest, Formatters.monthShort(maxOf(turns, today)), p.withdrawalAge),
        workLongerText = if (p.withdrawalAge < RetirementMath.WITHDRAWAL_AGE_MAX) UiText.res(R.string.retirement_work_longer, p.withdrawalAge + 1) else null,
    )
}
