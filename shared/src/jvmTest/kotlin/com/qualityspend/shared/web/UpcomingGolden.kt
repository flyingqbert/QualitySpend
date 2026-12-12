package com.qualityspend.shared.web

import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.UpcomingCardModel
import com.qualityspend.shared.display.UpcomingDisplay
import com.qualityspend.shared.display.UpcomingRowModel
import com.qualityspend.shared.display.UpcomingScreenModel
import com.qualityspend.shared.display.upcomingCard
import com.qualityspend.shared.display.upcomingScreen
import com.qualityspend.shared.fake.FakeUpcoming
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.UpcomingCadence
import com.qualityspend.shared.model.UpcomingCharge
import com.qualityspend.shared.model.UpcomingDateKind
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.model.UpcomingSection
import com.qualityspend.shared.model.UpcomingSource
import com.qualityspend.shared.model.UpcomingStatus
import com.qualityspend.shared.model.toDto
import kotlinx.datetime.LocalDate
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * Upcoming's golden file and fixture (design/upcoming-expenses/plan.md §8: the web's `upcomingWords.ts` mirrors
 * `UpcomingDisplay` word for word). `fixtures/upcoming.json` is `GET /v1/upcoming` for the sample data (today Sat,
 * Nov 28, 2026); `golden/upcoming.json` has every sample row's words, fresh and stale, plus date cases as of the
 * mockup's day (Fri, Dec 11, 2026) given as wire items, and `views`: what shared `upcomingCard` / `upcomingScreen`
 * (UpcomingViews.kt) pick in each state, so the web's port makes the same card and stale decisions.
 * `fixtures/upcoming-charges.json` is `GET /v1/upcoming/{id}/charges` per sample series. [WebGolden.files] includes [files].
 */
object UpcomingGolden {
    private val data = FakeQualitySpendData()

    fun files(): Map<String, String> = linkedMapOf(
        "web/test/golden/upcoming.json" to pretty(upcoming()),
        "web/test/fixtures/upcoming.json" to pretty(QualitySpendJson.encodeToJsonElement(data.upcoming.toDto())),
        "web/test/fixtures/upcoming-charges.json" to pretty(buildJsonObject {
            FakeUpcoming.charges.forEach { (id, list) -> put(id, QualitySpendJson.encodeToJsonElement(list.map { it.toWire() })) }
        }),
    )

    private fun Transaction.toWire() = TransactionDto(
        id, accountId, date.toString(), merchant, amount.cents, pending, categoryId, categorySource.wire, plaidCategory,
        excluded, needsReview, note, labelIds, emptyList(),
    )

    private fun upcoming(): JsonObject = buildJsonObject {
        put("constants", buildJsonObject {
            listOf(
                "TITLE" to UpcomingDisplay.TITLE, "SEE_ALL" to UpcomingDisplay.SEE_ALL, "SEE_ALL_LABEL" to UpcomingDisplay.SEE_ALL_LABEL,
                "SHOW_DETAILS" to UpcomingDisplay.SHOW_DETAILS, "CARD_EMPTY" to UpcomingDisplay.CARD_EMPTY, "LATE" to UpcomingDisplay.LATE,
                "LATER" to UpcomingDisplay.LATER, "DATE_UNKNOWN" to UpcomingDisplay.DATE_UNKNOWN, "NOT_RECURRING" to UpcomingDisplay.NOT_RECURRING,
                "NOT_RECURRING_SUBTITLE" to UpcomingDisplay.NOT_RECURRING_SUBTITLE, "NOT_RECURRING_LABEL" to UpcomingDisplay.NOT_RECURRING_LABEL,
                "BRING_BACK" to UpcomingDisplay.BRING_BACK, "UNDO" to UpcomingDisplay.UNDO, "TRY_AGAIN" to UpcomingDisplay.TRY_AGAIN,
                "INFO_NOTE" to UpcomingDisplay.INFO_NOTE, "EMPTY_TITLE" to UpcomingDisplay.EMPTY_TITLE, "EMPTY_BODY" to UpcomingDisplay.EMPTY_BODY,
                "NEXT_CHARGE" to UpcomingDisplay.NEXT_CHARGE, "USUALLY" to UpcomingDisplay.USUALLY, "HOW_OFTEN" to UpcomingDisplay.HOW_OFTEN,
                "RECENT_CHARGES" to UpcomingDisplay.RECENT_CHARGES, "UNKNOWN_NOTE" to UpcomingDisplay.UNKNOWN_NOTE,
            ).forEach { (k, v) -> put(k, v) }
        })
        put("sample", list(data.upcoming, data.today))
        put("dismissedMessage", UpcomingDisplay.dismissedMessage("Xcel Energy"))
        put("restoredMessage", UpcomingDisplay.restoredMessage("Xcel Energy"))
        put("views", views())

        val today = LocalDate(2026, 12, 11)
        put("casesToday", today.toString())
        put("cases", buildJsonArray { cases().forEach { add(row(it, today)) } })
        put("totals", buildJsonArray {
            listOf(235649L to true, 161249L to false, 0L to false).forEach { (cents, approx) ->
                val l = UpcomingList(today, 30, emptyList(), Money(cents), approx, emptyList())
                add(buildJsonObject {
                    put("totalCents", cents)
                    put("totalApprox", approx)
                    put("totalText", UpcomingDisplay.totalText(l, fresh = true))
                    put("totalTextStale", UpcomingDisplay.totalText(l, fresh = false))
                    put("next30Title", UpcomingDisplay.sectionTitle(UpcomingSection.Next30, l, fresh = true))
                    put("next30TitleStale", UpcomingDisplay.sectionTitle(UpcomingSection.Next30, l, fresh = false))
                })
            }
        })
    }

    /**
     * The card's and screen's state picks (UpcomingViews.kt). Lists: "sample" (the fixture, made for Sat, Nov 28),
     * "nothingDue" (only Late, Later and Date unknown) and "empty" (nothing recurring). The error is always offline.
     */
    private fun views(): JsonObject = buildJsonObject {
        val sample = data.upcoming
        val lists = linkedMapOf(
            "sample" to sample,
            "nothingDue" to sample.copy(items = sample.items.filter { it.section != UpcomingSection.Next30 }, total = Money(0), totalApprox = false),
            "empty" to sample.copy(items = emptyList(), total = Money(0), totalApprox = false, dismissed = emptyList()),
        )
        val day = data.today
        val next = LocalDate(2026, 11, 29)
        put("errorKind", "offline")
        put("lists", buildJsonObject { lists.forEach { (k, v) -> put(k, QualitySpendJson.encodeToJsonElement(v.toDto())) } })
        data class Case(val name: String, val list: String?, val error: Boolean, val localToday: LocalDate, val currentMonth: Boolean = true)
        fun source(c: Case) = Loadable(c.list?.let { lists.getValue(it) }, error = if (c.error) AppError.Offline else null)
        val cardCases = listOf(
            Case("fresh", "sample", false, day),
            Case("past month", "sample", false, day, currentMonth = false),
            Case("loading, nothing cached", null, false, day),
            Case("load error, nothing cached", null, true, day),
            Case("nothing recurring", "empty", false, day),
            Case("refresh failed, cache from today", "sample", true, day),
            Case("stale, refetching", "sample", false, next),
            Case("stale, refetch failed", "sample", true, next),
            Case("nothing due in 30 days", "nothingDue", false, day),
        )
        put("cards", buildJsonArray {
            cardCases.forEach { c ->
                add(buildJsonObject {
                    put("name", c.name); put("list", c.list); put("error", c.error); put("localToday", c.localToday.toString()); put("currentMonth", c.currentMonth)
                    val m = upcomingCard(if (c.list == null && !c.error) null else source(c), c.localToday, c.currentMonth)
                    put("card", m?.let(::cardJson) ?: kotlinx.serialization.json.JsonNull)
                })
            }
        })
        val screenCases = listOf(
            Case("fresh", "sample", false, day),
            Case("loading", null, false, day),
            Case("load error, nothing cached", null, true, day),
            Case("refresh failed, cache from today", "sample", true, day),
            Case("stale, refetch failed", "sample", true, next),
            Case("nothing recurring", "empty", false, day),
            Case("nothing due in 30 days", "nothingDue", false, day),
        )
        put("screens", buildJsonArray {
            screenCases.forEach { c ->
                add(buildJsonObject {
                    put("name", c.name); put("list", c.list); put("error", c.error); put("localToday", c.localToday.toString())
                    put("screen", screenJson(upcomingScreen(source(c), c.localToday)))
                })
            }
        })
    }

    private fun rowJson(r: UpcomingRowModel) = buildJsonObject {
        put("id", r.id); put("merchant", r.merchant); put("subtitle", r.subtitle); put("amount", r.amount); put("accessibilityText", r.accessibilityText)
    }

    private fun cardJson(m: UpcomingCardModel) = buildJsonObject {
        put("total", m.total)
        put("rows", buildJsonArray { m.rows.forEach { add(rowJson(it)) } })
        put("emptyText", m.emptyText)
        put("refetching", m.refetching)
        put("error", m.error)
    }

    private fun screenJson(m: UpcomingScreenModel) = buildJsonObject {
        put("loading", m.loading)
        put("error", m.error)
        put("staleError", m.staleError)
        put("empty", m.empty)
        put("sections", buildJsonArray {
            m.sections.forEach { s ->
                add(buildJsonObject {
                    put("section", s.section.wire); put("title", s.title)
                    put("rows", buildJsonArray { s.rows.forEach { add(rowJson(it)) } })
                })
            }
        })
        put("dismissed", buildJsonArray { m.dismissed.forEach { d -> add(buildJsonObject { put("id", d.id); put("merchant", d.merchant) }) } })
    }

    private fun list(l: UpcomingList, today: LocalDate): JsonObject = buildJsonObject {
        put("today", today.toString())
        put("totalText", UpcomingDisplay.totalText(l, fresh = true))
        put("totalTextStale", UpcomingDisplay.totalText(l, fresh = false))
        put("cardEmptyText", UpcomingDisplay.cardEmptyText(l))
        put("sections", buildJsonArray {
            UpcomingDisplay.sections(l).forEach { s ->
                add(buildJsonObject {
                    put("section", s.wire)
                    put("title", UpcomingDisplay.sectionTitle(s, l, fresh = true))
                    put("titleStale", UpcomingDisplay.sectionTitle(s, l, fresh = false))
                })
            }
        })
        put("items", buildJsonArray { l.items.forEach { add(row(it, today)) } })
    }

    /** Every word for one row, fresh and stale. */
    private fun row(item: UpcomingCharge, today: LocalDate): JsonObject = buildJsonObject {
        put("item", QualitySpendJson.encodeToJsonElement(item.toDto()))
        put("dateText", UpcomingDisplay.dateText(item, today, fresh = true))
        put("dateTextStale", UpcomingDisplay.dateText(item, today, fresh = false))
        put("cadenceText", UpcomingDisplay.cadenceText(item))
        put("amountText", UpcomingDisplay.amountText(item))
        put("cardSubtitle", UpcomingDisplay.subtitle(item, today, fresh = true, onCard = true))
        put("screenSubtitle", UpcomingDisplay.subtitle(item, today, fresh = true, onCard = false))
        put("screenSubtitleStale", UpcomingDisplay.subtitle(item, today, fresh = false, onCard = false))
        put("accessibilityText", UpcomingDisplay.accessibilityText(item, today, fresh = true))
        put("accessibilityTextStale", UpcomingDisplay.accessibilityText(item, today, fresh = false))
        val s = UpcomingDisplay.sheetModel(item, today, fresh = true)
        put("sheet", buildJsonObject {
            put("title", s.title)
            put("nextCharge", s.nextCharge)
            put("usually", s.usually)
            put("howOften", s.howOften)
            put("rangeNote", s.rangeNote)
            put("lateNote", s.lateNote)
            put("unknownNote", s.unknownNote)
            put("pendingNote", s.pendingNote)
            put("accessibilityText", s.accessibilityText)
        })
    }

    /** Date words around Fri, Dec 11, 2026: Today/Tomorrow/weekday/date/year, ranges across months and years, around, by. */
    private fun cases(): List<UpcomingCharge> {
        fun d(s: String) = LocalDate.parse(s)
        fun c(
            kind: UpcomingDateKind, expected: String?, earliest: String? = expected, latest: String? = expected,
            status: UpcomingStatus = UpcomingStatus.Upcoming, cadence: UpcomingCadence? = UpcomingCadence.Monthly, step: Int? = null,
            usual: Long = 1549, varies: Boolean = false, min: Long? = usual, max: Long? = usual, drop: String? = null,
            last: String = "2026-11-14", pending: Boolean = false, recent: Int = 6, source: UpcomingSource = UpcomingSource.Detected, merchant: String = "Netflix",
        ) = UpcomingCharge(
            "s_case", merchant, status,
            when (status) { UpcomingStatus.Late -> UpcomingSection.Late; UpcomingStatus.Unknown -> UpcomingSection.Unknown; else -> UpcomingSection.Next30 },
            false, cadence, step, expected?.let(::d), earliest?.let(::d), latest?.let(::d), kind, drop?.let(::d), Money(usual), varies,
            min?.let(::Money), max?.let(::Money), recent, d(last), Money(usual), pending, source,
        )
        val single = UpcomingDateKind.Single
        return listOf(
            c(single, "2026-12-11"), c(single, "2026-12-12", cadence = UpcomingCadence.Weekly), c(single, "2026-12-14"),
            c(single, "2026-12-17"), c(single, "2026-12-18"), c(single, "2027-01-03", cadence = UpcomingCadence.Quarterly),
            c(single, "2028-03-02", cadence = UpcomingCadence.Yearly), c(single, "2027-01-08", cadence = UpcomingCadence.Monthly, step = 28),
            c(single, "2026-12-25", cadence = UpcomingCadence.Biweekly),
            c(UpcomingDateKind.Range, "2026-12-17", "2026-12-16", "2026-12-19", usual = 8400, varies = true, min = 7140, max = 9712, merchant = "Xcel Energy"),
            c(UpcomingDateKind.Range, "2026-12-17", "2026-12-16", "2026-12-19", usual = 8400, varies = true, min = 7140, max = 9712, merchant = "Xcel Energy", recent = 3),
            c(UpcomingDateKind.Range, "2026-12-31", "2026-12-30", "2027-01-02"),
            c(UpcomingDateKind.Range, "2026-12-13", "2026-12-12", "2026-12-15"),
            c(UpcomingDateKind.Range, "2028-03-03", "2028-03-02", "2028-03-05"),
            c(UpcomingDateKind.Range, "2027-12-31", "2027-12-30", "2028-01-02"),
            c(UpcomingDateKind.Around, "2026-12-22", "2026-12-15", "2026-12-29"),
            c(UpcomingDateKind.Around, "2026-12-12", "2026-12-12", "2026-12-12"),
            c(UpcomingDateKind.Around, "2027-03-02", "2027-03-02", "2027-03-02", cadence = UpcomingCadence.Yearly, merchant = "Amazon Prime", usual = 13900),
            c(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-19"),
            c(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-12"),
            c(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-11"),
            c(single, "2026-12-03", status = UpcomingStatus.Late, usual = 1199, merchant = "Spotify", drop = "2027-01-02", last = "2026-11-03"),
            c(single, "2027-01-11", last = "2026-12-11", pending = true),
            c(
                UpcomingDateKind.Unknown, null, status = UpcomingStatus.Unknown, cadence = null, usual = 6500, merchant = "Costco Membership",
                last = "2026-02-09", source = UpcomingSource.Labeled,
            ),
            c(UpcomingDateKind.Unknown, null, status = UpcomingStatus.Unknown, cadence = null, usual = 6500, last = "2025-02-09"),
        )
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
