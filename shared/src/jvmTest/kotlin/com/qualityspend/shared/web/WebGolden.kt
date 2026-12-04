package com.qualityspend.shared.web

import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.deviceSubtitle
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Money
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The web client's golden files (web/PLAN.md §8): what `:shared` says for a set of inputs, so the TypeScript ports in
 * `web/src/display/` and `web/src/api/errors.ts` can be tested word for word against it, plus `FakeQualitySpendData`
 * as wire JSON for the web's mocked API.
 *
 * Regenerate: `./gradlew :shared:exportWebGolden` (or `pnpm golden` in web/). `WebGoldenTest` fails `:shared:jvmTest`
 * when the checked-in files differ from what this produces, so Android and web can't drift silently.
 */
object WebGolden {
    private val data = FakeQualitySpendData()

    /** Relative path (under the repo root) → file content. */
    fun files(): Map<String, String> = linkedMapOf(
        "web/test/golden/display.json" to pretty(display()),
        "web/test/golden/errors.json" to pretty(errors()),
        "web/test/fixtures/me.json" to pretty(QualitySpendJson.encodeToJsonElement(webMe())),
        "web/test/fixtures/devices.json" to pretty(QualitySpendJson.encodeToJsonElement(webDevices())),
    )

    // ---------- Fixtures: the shared fake data, seen from the web browser ("Chrome on Mac" is this device) ----------

    private fun webMe() = MeResponse(data.me.userId, data.me.email, data.me.displayName, FakeQualitySpendData.DEVICE_CHROME)

    private fun webDevices(): List<DeviceDto> = data.devices
        .map { it.copy(current = it.id == FakeQualitySpendData.DEVICE_CHROME) }
        .sortedWith(compareByDescending<Device> { it.current }.thenByDescending { it.lastActiveAt })
        .map { DeviceDto(it.id, it.displayName, it.platform, it.lastActiveAt.toString(), it.current) }

    // ---------- Display strings ----------

    private val moneyCents = listOf(
        0L, 1L, 5L, 99L, 100L, 2385L, 3499L, 280000L, 221936L, 100000000L, 123456789L, -1L, -1200L, -221936L, -280000L,
    )

    private val moneyTexts = listOf(
        "23.85", "$1,200", "12.5", "-4", "-$4", "$-4", "0", "0.5", ".5", "5.", "1,2,3", "$ 12", "  7.25  ", "1.234",
        "", " ", ".", "-", "abc", "12a", "+5", "--4", "1.2.3", "$", "99999999.99", "0.07",
    )

    private val months = listOf("2026-11", "2026-01", "2025-12", "2027-02")

    private val dates = listOf("2026-11-28", "2026-11-27", "2026-11-03", "2026-01-01", "2025-12-31", "2027-02-28")

    private val dateRanges = listOf(
        "2026-11-03" to "2026-11-18", "2025-12-20" to "2026-01-04", "2026-11-03" to "2026-11-03",
    )

    private fun display(): JsonObject = buildJsonObject {
        put("money", buildJsonArray {
            moneyCents.forEach { c ->
                val m = Money(c)
                add(buildJsonObject {
                    put("cents", c); put("format", m.format()); put("formatShort", m.formatShort()); put("plain", m.toPlainString())
                })
            }
        })
        put("moneyParse", buildJsonArray {
            moneyTexts.forEach { t ->
                add(buildJsonObject { put("text", t); put("cents", Money.parse(t)?.cents?.let(::JsonPrimitive) ?: JsonNull) })
            }
        })
        put("months", buildJsonArray {
            months.forEach { s ->
                val ym = YearMonth.parse(s)
                add(buildJsonObject { put("month", s); put("title", Formatters.monthTitle(ym)); put("short", Formatters.monthShort(ym)) })
            }
        })
        put("dates", buildJsonArray {
            dates.forEach { s ->
                val d = LocalDate.parse(s)
                add(buildJsonObject { put("date", s); put("shortDate", Formatters.shortDate(d)); put("weekdayDate", Formatters.weekdayDate(d)) })
            }
        })
        put("dateRanges", buildJsonArray {
            dateRanges.forEach { (from, to) ->
                add(buildJsonObject {
                    put("from", from); put("to", to); put("text", Formatters.dateRange(LocalDate.parse(from), LocalDate.parse(to)))
                })
            }
        })
        put("dayHeaders", buildJsonArray {
            val today = data.today
            (dates + "2026-11-26").forEach { s ->
                add(buildJsonObject { put("date", s); put("today", today.toString()); put("text", Formatters.dayHeader(LocalDate.parse(s), today)) })
            }
        })
        put("daysLeft", buildJsonArray {
            listOf(0, 1, 2, 30).forEach { n -> add(buildJsonObject { put("left", n); put("text", Formatters.daysLeftText(n)) }) }
        })
        put("ago", buildJsonArray {
            val now = data.now
            listOf(0.seconds, 59.seconds, 1.minutes, 2.minutes, 59.minutes, 60.minutes, 119.minutes, 2.hours, 23.hours, 24.hours, 47.hours, 48.hours, 5.days)
                .forEach { d ->
                    val then = now - d
                    add(buildJsonObject {
                        put("then", then.toString()); put("now", now.toString()); put("text", Formatters.ago(then, now))
                    })
                }
            // With the date of `then` known, older than two days reads as the date.
            val then = now - 5.days
            add(buildJsonObject {
                put("then", then.toString()); put("now", now.toString()); put("thenDate", "2026-11-23")
                put("text", Formatters.ago(then, now, thenDate = LocalDate.parse("2026-11-23")))
            })
        })
        put("deviceSubtitles", buildJsonArray {
            val now = data.now
            val cases = webDevices() + listOf(
                DeviceDto("d-web-old", "Firefox on Windows", "web", (now - 6.minutes).toString(), false),
                DeviceDto("d-ios-4", "iPad", "ios", (now - 4.minutes).toString(), false),
                DeviceDto("d-other", "Script", "cli", (now - 5.days).toString(), false),
            )
            cases.forEach { dto ->
                val device = Device(dto.id, dto.displayName, dto.platform, Instant.parse(dto.lastActiveAt), dto.current)
                add(buildJsonObject {
                    put("device", QualitySpendJson.encodeToJsonElement(dto)); put("now", now.toString())
                    put("text", deviceSubtitle(device, now))
                })
            }
        })
        put("counts", buildJsonArray {
            listOf(0, 1, 2).forEach { n -> add(buildJsonObject { put("n", n); put("one", "transaction"); put("text", Formatters.count(n, "transaction")) }) }
        })
    }

    // ---------- AppError: the words for each server answer, for loads (readMessage) and saves (message) ----------

    private data class ErrorCase(val status: Int, val code: String?, val message: String?, val field: String? = null)

    private val errorCases = listOf(
        ErrorCase(401, "unauthorized", "Missing or invalid token"),
        ErrorCase(401, "device_signed_out", "This device was signed out"),
        ErrorCase(401, "account_deleted", "Account deleted"),
        ErrorCase(401, null, null),
        ErrorCase(409, "needs_reauth", "Item needs re-auth"),
        ErrorCase(409, "duplicate_name", "A category named Groceries already exists"),
        ErrorCase(409, "duplicate_name", null),
        ErrorCase(409, "duplicate_rule", null),
        ErrorCase(400, "split_mismatch", "Split lines must add up to $23.85"),
        ErrorCase(400, "split_mismatch", null),
        ErrorCase(409, "already_linked", null),
        ErrorCase(404, "not_found", null),
        ErrorCase(404, "not_found", "Goal not found"),
        ErrorCase(404, null, null),
        ErrorCase(400, "bad_request", "Goal must be more than $0", "goalCents"),
        ErrorCase(400, "bad_request", null),
        ErrorCase(400, "missing_device", "X-Device-Id header is required"),
        ErrorCase(409, "goal_closed", null),
        ErrorCase(409, "already_paid", null),
        ErrorCase(426, "upgrade_required", "This version of QualitySpend is no longer supported. Update the app to keep going."),
        ErrorCase(426, null, null),
        ErrorCase(502, "plaid_error", "ITEM_LOGIN_REQUIRED"),
        ErrorCase(500, "internal", "Something went wrong"),
        ErrorCase(409, "paid_from_savings", "Paid from savings"),
        ErrorCase(503, null, null),
    )

    private fun errors(): JsonObject = buildJsonObject {
        put("offline", describe(AppError.Offline))
        put("cases", buildJsonArray {
            errorCases.forEach { c ->
                val e = AppError.fromCode(c.status, c.code, c.message, field = c.field)
                add(buildJsonObject {
                    put("status", c.status); put("code", c.code); put("message", c.message); put("field", c.field)
                    put("expected", describe(e))
                })
            }
        })
    }

    private fun describe(e: AppError): JsonObject = buildJsonObject {
        put("kind", kind(e))
        put("readMessage", e.readMessage)
        put("message", e.message)
        if (e is AppError.Validation) put("field", e.field)
        if (e is AppError.Server) put("code", e.code)
    }

    /** `DeviceSignedOut` → `device_signed_out` (the web's AppError kinds, PLAN §7). */
    private fun kind(e: AppError): String =
        e::class.simpleName!!.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}

/** `./gradlew :shared:exportWebGolden`: writes [WebGolden.files] under the repo root given as the first argument. */
fun main(args: Array<String>) {
    val root = File(args.firstOrNull() ?: error("usage: WebGoldenKt <repo root>"))
    WebGolden.files().forEach { (path, content) ->
        val f = File(root, path)
        f.parentFile.mkdirs()
        f.writeText(content)
        println("wrote $path")
    }
}
