package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan

/* Request checks for savings goals: pure (no I/O), each throws a 400 with the message the apps show. */

/** [AutoIncreaseDto.kind] on an update that turns the auto increase off. */
internal const val INCREASE_OFF = "off"

internal fun cleanGoalName(raw: String): String {
    val n = normalizeName(raw)
    if (n.isEmpty() || n.length > GoalMath.NAME_MAX) throw badRequest("Goal name must be 1–${GoalMath.NAME_MAX} characters", field = "name")
    return n
}

internal fun checkAmount(cents: Long, what: String, field: String) {
    if (cents <= 0) throw badRequest("$what must be more than \$0", field = field)
    if (cents > GoalMath.MAX_CENTS) throw badRequest("$what is too large", field = field)
}

internal fun checkSchedule(schedule: String, day: Int) {
    if (schedule != DAY_OF_MONTH && schedule != PAYCHECK) throw badRequest("schedule must be $DAY_OF_MONTH or $PAYCHECK", field = "schedule")
    if (!GoalMath.isValidDay(day)) throw badRequest("scheduleDay must be 1–28, or 31 for the last day", field = "scheduleDay")
}

internal fun checkEvery(n: Int) {
    if (!GoalMath.isValidPaycheckEvery(n)) throw badRequest("paycheckEvery must be 1–${GoalMath.PAYCHECK_EVERY_MAX}", field = "paycheckEvery")
}

internal fun checkPlan(dto: AutoIncreaseDto): IncreasePlan {
    val kind = IncreaseKind.parse(dto.kind) ?: throw badRequest("autoIncrease.kind must be percent, amount or off", field = "autoIncrease")
    val plan = IncreasePlan(kind, dto.value, dto.everyMonths)
    if (plan.everyMonths !in 1..GoalMath.INCREASE_MONTHS_MAX) throw badRequest("Increase every 1 to ${GoalMath.INCREASE_MONTHS_MAX} months.", field = "autoIncrease")
    if (!GoalMath.isValidIncrease(plan)) {
        throw badRequest(if (kind == IncreaseKind.Percent) "Increase by more than 0% and up to 100%." else "Increase by more than \$0.", field = "autoIncrease")
    }
    return plan
}

/** Auto save off: nothing is set aside on its own, so no paycheck schedule or auto increase. */
internal fun requireNothingAutomatic(schedule: String?, plan: IncreasePlan?) {
    if (schedule == PAYCHECK || plan != null) throw badRequest("Turn on Auto save to save from paychecks or increase automatically.")
}
