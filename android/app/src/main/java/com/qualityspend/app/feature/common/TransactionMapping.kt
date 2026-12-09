package com.qualityspend.app.feature.common

import kotlinx.datetime.YearMonth

/** "2026-11" ↔ [YearMonth] (BudgetEditRoute's month argument). */
fun YearMonth.toArg(): String = toString()

fun parseMonthArg(s: String?): YearMonth? = s?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
