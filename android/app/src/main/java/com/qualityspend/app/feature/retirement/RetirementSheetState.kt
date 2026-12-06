package com.qualityspend.app.feature.retirement

import com.qualityspend.shared.display.AmountVisibility
import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementScreenDisplay
import com.qualityspend.shared.display.RetirementTaxOption
import com.qualityspend.shared.display.RetirementWithdrawalFix
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth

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
        val fix: RetirementWithdrawalFix?,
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
    data class Tax(val presets: List<RetirementTaxOption>, val otherText: String, val otherSelected: Boolean) : RetirementSheetUi
    data class TaxOther(val text: String, val error: UiText?) : RetirementSheetUi
}

/** [spokenValue]: what TalkBack says for [value] when it holds an amount (Balance, Pay); null = [value] as shown. */
@Immutable data class SettingsRow(val field: PersonField, val title: UiText, val value: UiText, val spokenValue: UiText? = null)


internal fun sheetUi(
    sheet: RetirementSheet,
    r: Retirement,
    settings: RetirementSettings,
    today: YearMonth,
    zone: TimeZone,
    /** Hide balances: person settings' Balance and Pay rows follow that person's card (editors are always real). */
    hideBalances: Boolean? = false,
    peeking: RetirementPeek? = null,
): RetirementSheetUi? {
    fun person(id: String) = r.person(id)
    return when (sheet) {
        is RetirementSheet.Balance -> person(sheet.personId)?.let { p ->
            RetirementSheetUi.Balance(
                UiText.res(R.string.retirement_balance_title, p.name),
                UiText.res(R.string.retirement_balance_updated, RetirementDisplay.balanceUpdatedText(p, zone)),
                sheet.text, sheet.error,
            )
        }
        is RetirementSheet.Settings -> person(sheet.personId)?.let { p ->
            settingsUi(p, settings, today, HiddenAmounts.visibility(hideBalances, peeking == RetirementPeek.Person(p.id)))
        }
        is RetirementSheet.Name -> RetirementSheetUi.Name(sheet.text, sheet.error)
        is RetirementSheet.Birth -> person(sheet.personId)?.let { p -> birthUi(p, today) }
        is RetirementSheet.Pay -> RetirementSheetUi.Pay(sheet.form, RetirementDisplay.paySummary(sheet.form))
        is RetirementSheet.Stop -> person(sheet.personId)?.let { p -> stopUi(p, sheet.year, today) }
        is RetirementSheet.WithdrawalAge -> person(sheet.personId)?.let { p ->
            val proj = RetirementMath.project(p, settings, today)
            val stepper = RetirementScreenDisplay.withdrawalAgeStepper(p, proj, today)
            RetirementSheetUi.WithdrawalAge(
                age = p.withdrawalAge,
                startText = if (RetirementScreenDisplay.withdrawalStartsAtAge(p.birthMonth, p.withdrawalAge, proj)) {
                    UiText.res(R.string.retirement_start_label, Formatters.monthShort(proj.withdrawalMonth), p.withdrawalAge)
                } else {
                    UiText.res(R.string.retirement_start_label_stop, Formatters.monthShort(proj.withdrawalMonth))
                },
                footer = UiText.res(R.string.retirement_not_before_stop, Formatters.monthShort(proj.stopMonth), proj.stopAge),
                canDecrease = stepper.canDecrease,
                canIncrease = stepper.canIncrease,
            )
        }
        is RetirementSheet.Years -> person(sheet.personId)?.let { p ->
            val proj = RetirementMath.project(p, settings, today)
            val stepper = RetirementScreenDisplay.yearsStepper(p)
            RetirementSheetUi.Years(
                years = p.retirementYears,
                presets = RetirementInput.YEARS_PRESETS,
                untilText = UiText.res(R.string.retirement_years_until, Formatters.monthShort(proj.endMonth), proj.endAge),
                canDecrease = stepper.canDecrease,
                canIncrease = stepper.canIncrease,
            )
        }
        RetirementSheet.Tax -> {
            val tax = RetirementScreenDisplay.taxChoices(settings)
            RetirementSheetUi.Tax(tax.presets, tax.otherText, tax.otherSelected)
        }
        is RetirementSheet.TaxOther -> RetirementSheetUi.TaxOther(sheet.text, sheet.error)
    }
}

internal fun settingsUi(p: RetirementPerson, settings: RetirementSettings, today: YearMonth, visibility: AmountVisibility): RetirementSheetUi.Settings {
    val proj = RetirementMath.project(p, settings, today)
    val d = p.toDraft()
    val rows = listOf(
        SettingsRow(
            PersonField.Balance, UiText.res(R.string.retirement_balance_today),
            UiText.Plain(RetirementDisplay.balanceText(p, visibility)), UiText.Plain(RetirementDisplay.balanceSpoken(p, visibility)),
        ),
        SettingsRow(PersonField.Name, UiText.res(R.string.retirement_name), UiText.Plain(p.name)),
        SettingsRow(
            PersonField.Birth, UiText.res(R.string.retirement_birth_date),
            UiText.res(R.string.retirement_birth_value, Formatters.monthShort(p.birthMonth), RetirementDisplay.ageTodayText(p, today)),
        ),
        SettingsRow(
            PersonField.Pay, UiText.res(R.string.retirement_pay),
            UiText.Plain(RetirementDisplay.payText(d, visibility)), UiText.Plain(RetirementDisplay.paySpoken(d, visibility)),
        ),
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


internal fun birthUi(p: RetirementPerson, today: YearMonth): RetirementSheetUi.Birth {
    val range = RetirementInput.birthRange(p, today)
    val earliest = range.start
    val latest = range.endInclusive
    return RetirementSheetUi.Birth(
        title = UiText.res(R.string.retirement_birth_title, p.name),
        subtitle = UiText.res(R.string.retirement_birth_subtitle, RetirementDisplay.ageTodayText(p, today)),
        selected = p.birthMonth,
        earliest = earliest,
        latest = latest,
        fix = RetirementDisplay.withdrawalFix(p, today),
    )
}

internal fun stopUi(p: RetirementPerson, year: Int?, today: YearMonth): RetirementSheetUi.Stop {
    val range = RetirementInput.stopRange(p, today)
    val earliest = range.start
    val latest = range.endInclusive
    return RetirementSheetUi.Stop(
        title = UiText.res(R.string.retirement_stop_title, p.name),
        subtitle = UiText.res(R.string.retirement_stop_subtitle, Formatters.monthShort(p.stopWorkMonth)),
        selected = p.stopWorkMonth,
        earliest = earliest,
        latest = latest,
        shownYear = RetirementScreenDisplay.stopShownYear(p, year, range),
        latestText = UiText.res(R.string.retirement_stop_latest, Formatters.monthShort(RetirementScreenDisplay.latestStopMonth(p, today)), p.withdrawalAge),
        workLongerText = if (RetirementScreenDisplay.canWorkLonger(p)) UiText.res(R.string.retirement_work_longer, p.withdrawalAge + 1) else null,
    )
}
