package com.qualityspend.shared.display

import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth

// ---------------------------------------------------------------------------------------------
// Sheets. Local state says which one is open (and what's typed); the mapper turns it into [RetirementSheetUi].
// Shared by Android and iOS. One sheet at a time: an editor opened from person settings replaces it and goes back to it when closed.
// ---------------------------------------------------------------------------------------------

enum class RetirementField { Balance, Name, Birth, Pay, Stop, WithdrawalAge, Years }

sealed interface RetirementSheet {
    data class Balance(val personId: String, val text: String, val fromSettings: Boolean, val error: String? = null) : RetirementSheet
    data class Settings(val personId: String) : RetirementSheet
    data class Name(val personId: String, val text: String, val error: String? = null) : RetirementSheet
    data class Birth(val personId: String) : RetirementSheet
    data class Pay(val personId: String, val form: RetirementPayForm) : RetirementSheet
    /** [year]: the year the grid shows (after "Work longer" it jumps to the new latest month's year). */
    data class Stop(val personId: String, val year: Int? = null) : RetirementSheet
    data class WithdrawalAge(val personId: String) : RetirementSheet
    data class Years(val personId: String) : RetirementSheet
    data object Tax : RetirementSheet
    data class TaxOther(val text: String, val error: String? = null) : RetirementSheet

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

sealed interface RetirementSheetUi {
    data class Balance(val title: String, val subtitle: String, val text: String, val error: String?) : RetirementSheetUi
    data class Settings(val personId: String, val title: String, val rows: List<RetirementSettingsRow>) : RetirementSheetUi
    data class Name(val text: String, val error: String?) : RetirementSheetUi
    data class Birth(
        val title: String,
        val subtitle: String,
        val selected: YearMonth,
        val earliest: YearMonth,
        val latest: YearMonth,
        /** Withdrawals would start before the stop month: the one-tap fix. */
        val fix: RetirementWithdrawalFix?,
    ) : RetirementSheetUi
    data class Pay(val form: RetirementPayForm, val summary: String?) : RetirementSheetUi
    data class Stop(
        val title: String,
        val subtitle: String,
        val selected: YearMonth,
        val earliest: YearMonth,
        val latest: YearMonth,
        val shownYear: Int,
        val latestText: String,
        val workLongerText: String?,
    ) : RetirementSheetUi
    data class WithdrawalAge(
        val age: Int,
        val startText: String,
        val footer: String,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
    ) : RetirementSheetUi
    data class Years(
        val years: Int,
        val presets: List<Int>,
        val untilText: String,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
    ) : RetirementSheetUi
    data class Tax(val presets: List<RetirementTaxOption>, val otherText: String, val otherSelected: Boolean) : RetirementSheetUi
    data class TaxOther(val text: String, val error: String?) : RetirementSheetUi
}

/** [spokenValue]: what TalkBack says for [value] when it holds an amount (Balance, Pay); null = [value] as shown. */
data class RetirementSettingsRow(val field: RetirementField, val title: String, val value: String, val spokenValue: String? = null)


fun retirementSheetUi(
    sheet: RetirementSheet,
    r: Retirement,
    settings: RetirementSettings,
    today: YearMonth,
    zone: TimeZone,
    /** Hide balances: person settings' Balance and Pay rows follow that person's card (editors are always real). */
    hideBalances: Boolean?,
    peeking: RetirementPeek? = null,
): RetirementSheetUi? {
    fun person(id: String) = r.person(id)
    return when (sheet) {
        is RetirementSheet.Balance -> person(sheet.personId)?.let { p ->
            RetirementSheetUi.Balance(
                "${p.name}'s balance",
                "Updated ${RetirementDisplay.balanceUpdatedText(p, zone)}",
                sheet.text, sheet.error,
            )
        }
        is RetirementSheet.Settings -> person(sheet.personId)?.let { p ->
            retirementSettingsUi(p, settings, today, HiddenAmounts.visibility(hideBalances, peeking == RetirementPeek.Person(p.id)))
        }
        is RetirementSheet.Name -> RetirementSheetUi.Name(sheet.text, sheet.error)
        is RetirementSheet.Birth -> person(sheet.personId)?.let { p -> retirementBirthUi(p, today) }
        is RetirementSheet.Pay -> RetirementSheetUi.Pay(sheet.form, RetirementDisplay.paySummary(sheet.form))
        is RetirementSheet.Stop -> person(sheet.personId)?.let { p -> retirementStopUi(p, sheet.year, today) }
        is RetirementSheet.WithdrawalAge -> person(sheet.personId)?.let { p ->
            val proj = RetirementMath.project(p, settings, today)
            val stepper = RetirementScreenDisplay.withdrawalAgeStepper(p, proj, today)
            RetirementSheetUi.WithdrawalAge(
                age = p.withdrawalAge,
                startText = if (RetirementScreenDisplay.withdrawalStartsAtAge(p.birthMonth, p.withdrawalAge, proj)) {
                    "${Formatters.monthShort(proj.withdrawalMonth)}, at ${p.withdrawalAge}"
                } else {
                    "${Formatters.monthShort(proj.withdrawalMonth)}, at the stop date"
                },
                footer = "Not before the stop date (${Formatters.monthShort(proj.stopMonth)}, age ${proj.stopAge}).",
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
                untilText = "until ${Formatters.monthShort(proj.endMonth)}, at ${proj.endAge}",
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

internal fun retirementSettingsUi(p: RetirementPerson, settings: RetirementSettings, today: YearMonth, visibility: AmountVisibility): RetirementSheetUi.Settings {
    val proj = RetirementMath.project(p, settings, today)
    val d = p.toDraft()
    val rows = listOf(
        RetirementSettingsRow(
            RetirementField.Balance, "Balance today",
            RetirementDisplay.balanceText(p, visibility), RetirementDisplay.balanceSpoken(p, visibility),
        ),
        RetirementSettingsRow(RetirementField.Name, "Name", p.name),
        RetirementSettingsRow(
            RetirementField.Birth, "Birth date",
            "${Formatters.monthShort(p.birthMonth)} · ${RetirementDisplay.ageTodayText(p, today)}",
        ),
        RetirementSettingsRow(
            RetirementField.Pay, "Pay and contributions",
            RetirementDisplay.payText(d, visibility), RetirementDisplay.paySpoken(d, visibility),
        ),
        RetirementSettingsRow(RetirementField.Stop, "Stops working", Formatters.monthShort(p.stopWorkMonth)),
        RetirementSettingsRow(
            RetirementField.WithdrawalAge, "Withdrawals start at",
            "${p.withdrawalAge} · ${Formatters.monthShort(proj.withdrawalMonth)}",
        ),
        RetirementSettingsRow(
            RetirementField.Years, "Money needs to last",
            "${p.retirementYears} years · to ${Formatters.monthShort(proj.endMonth)}",
        ),
    )
    return RetirementSheetUi.Settings(p.id, "${p.name}'s settings", rows)
}


internal fun retirementBirthUi(p: RetirementPerson, today: YearMonth): RetirementSheetUi.Birth {
    val range = RetirementInput.birthRange(p, today)
    val earliest = range.start
    val latest = range.endInclusive
    return RetirementSheetUi.Birth(
        title = "${p.name}'s birth date",
        subtitle = "${RetirementDisplay.ageTodayText(p, today)} · tapping a month saves",
        selected = p.birthMonth,
        earliest = earliest,
        latest = latest,
        fix = RetirementDisplay.withdrawalFix(p, today),
    )
}

internal fun retirementStopUi(p: RetirementPerson, year: Int?, today: YearMonth): RetirementSheetUi.Stop {
    val range = RetirementInput.stopRange(p, today)
    val earliest = range.start
    val latest = range.endInclusive
    return RetirementSheetUi.Stop(
        title = "${p.name} stops working",
        subtitle = "Now ${Formatters.monthShort(p.stopWorkMonth)} · tapping a month saves",
        selected = p.stopWorkMonth,
        earliest = earliest,
        latest = latest,
        shownYear = RetirementScreenDisplay.stopShownYear(p, year, range),
        latestText = "Latest: ${Formatters.monthShort(RetirementScreenDisplay.latestStopMonth(p, today))}, when withdrawals start at ${p.withdrawalAge}.",
        workLongerText = if (RetirementScreenDisplay.canWorkLonger(p)) "Work longer: start withdrawals at ${p.withdrawalAge + 1}" else null,
    )
}

// ---------------------------------------------------------------------------------------------
// Hide balances groups, Delete and Undo
// ---------------------------------------------------------------------------------------------

/** Hide balances peek groups on Retirement (one Eye each). Person settings' rows follow that person's card. */
sealed interface RetirementPeek {
    data object Chart : RetirementPeek
    data class Person(val personId: String) : RetirementPeek
    data object Together : RetirementPeek
    data object Dock : RetirementPeek
}

/** "Delete Matt?" and what it does to the household's income. */
data class RetirementDeleteText(val personId: String, val title: String, val body: String)

/** Null when the person is gone already. Masked: the token itself, so the real amount is never computed into the state. */
fun retirementDeleteText(r: Retirement, settings: RetirementSettings, id: String, today: YearMonth, visibility: AmountVisibility): RetirementDeleteText? {
    val p = r.person(id) ?: return null
    val rest = r.people.filterNot { it.id == id }
    val body = if (rest.isEmpty()) {
        "The plan will be empty. This can't be undone."
    } else {
        val monthly = if (visibility.isHidden) HiddenAmounts.TEXT else RetirementDisplay.dollars(RetirementMath.household(rest, settings, today).spendDown.afterTax)
        "Household income drops to $monthly a month after tax (spend it down). This can't be undone."
    }
    return RetirementDeleteText(id, "Delete ${p.name}?", body)
}

/**
 * This draft with the fields the tap-save editors change (birth, stop, withdrawal age, years) taken from [other]. Undo
 * after a settings visit restores only these: a name, pay or balance saved in the same visit stays.
 */
fun RetirementPersonDraft.withTapFieldsOf(other: RetirementPersonDraft) = copy(
    birthMonth = other.birthMonth,
    stopWorkMonth = other.stopWorkMonth,
    withdrawalAge = other.withdrawalAge,
    retirementYears = other.retirementYears,
)

// One answer changed, kept within its limits (Swift has no `copy` with defaults).
fun RetirementPersonDraft.withName(name: String) = copy(name = name.trim())
fun RetirementPersonDraft.withBirth(month: YearMonth) = copy(birthMonth = month)
fun RetirementPersonDraft.withStop(month: YearMonth) = copy(stopWorkMonth = month)
fun RetirementPersonDraft.withWithdrawalAge(age: Int) =
    copy(withdrawalAge = age.coerceIn(RetirementMath.WITHDRAWAL_AGE_MIN, RetirementMath.WITHDRAWAL_AGE_MAX))
fun RetirementPersonDraft.withYears(years: Int) = copy(retirementYears = years.coerceIn(1, RetirementMath.RETIREMENT_YEARS_MAX))
