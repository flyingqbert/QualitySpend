package com.qualityspend.shared.web

import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.display.BulkSignOut
import com.qualityspend.shared.display.DeviceEntry
import com.qualityspend.shared.display.DeviceListDisplay
import com.qualityspend.shared.display.DeviceRowDisplay
import com.qualityspend.shared.display.bulkSignOutDone
import com.qualityspend.shared.display.deviceList
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Device
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Signed-in devices' golden file (`web/test/golden/devices.json`): `deviceList` cases (grouping, unknown platforms,
 * the stale boundary, "active now" at 5 minutes, calendar days across midnight in a non-UTC zone, only this device)
 * and `bulkSignOutDone`. The `DevicePolicy` numbers are in display.json. Each case carries its input as wire JSON.
 */
internal object DevicesGolden {
    fun build(data: FakeQualitySpendData, webDevices: List<DeviceDto>): JsonObject = buildJsonObject {
        val now = data.now
        fun dto(id: String, name: String, platform: String, ago: Duration, current: Boolean = false, at: Instant = now) =
            DeviceDto(id, name, platform, (at - ago).toString(), current)

        val chicago = "America/Chicago"
        val midnight = Instant.parse("2026-11-29T06:30:00Z") // 00:30 on Nov 29 in Chicago
        val cases: List<Case> = listOf(
            Case("fake data seen from the web", webDevices, now, data.today, "UTC"),
            Case("fake data seen from the Pixel", data.devices.map { DeviceDto(it.id, it.displayName, it.platform, it.lastActiveAt.toString(), it.current) }, now, data.today, "UTC"),
            Case(
                "unknown platforms stay single rows", listOf(
                    dto("me", "Pixel 9", "android", 0.seconds, current = true),
                    dto("tv1", "Living room", "tv", 1.hours), dto("tv2", "Living room", "tv", 2.hours), dto("tv3", "Living room", "tv", 3.hours),
                    dto("blank", "Script", "", 4.hours),
                    dto("w1", "Chrome on Mac", "web", 6.hours), dto("w2", "Chrome on Mac", "web", 7.hours),
                    dto("i1", "iPhone", "ios", 8.hours), dto("i2", "iPad", "ios", 9.days),
                ), now, data.today, "UTC",
            ),
            Case(
                "stale boundary", listOf(
                    dto("me", "Pixel 9", "android", 200.days, current = true),
                    dto("almost", "Chrome on Mac", "web", 60.days - 1.minutes),
                    dto("gone", "Safari on iPhone", "web", 60.days),
                ), now, data.today, "UTC",
            ),
            Case(
                "active now under 5 minutes", listOf(
                    dto("a", "A", "tv", 4.minutes + 59.seconds), dto("b", "B", "tv", 5.minutes), dto("c", "C", "tv", 5.minutes + 1.seconds),
                    dto("g1", "Chrome", "web", 5.minutes), dto("g2", "Edge", "web", 1.days),
                ), now, data.today, "UTC",
            ),
            Case(
                "today and yesterday by the device's calendar", listOf(
                    dto("t1", "Chrome", "web", 20.minutes, at = midnight), dto("t2", "Edge", "web", 3.days, at = midnight),
                    dto("y1", "Pixel Tablet", "android", 40.minutes, at = midnight), dto("y2", "Galaxy Tab", "android", 5.days, at = midnight),
                ), midnight, LocalDate(2026, 11, 29), chicago,
            ),
            Case("only this device", listOf(dto("me", "Pixel 9", "android", 0.seconds, current = true)), now, data.today, "UTC"),
        )
        put("deviceList", buildJsonArray {
            cases.forEach { c ->
                val devices = c.devices.map { Device(it.id, it.displayName, it.platform, Instant.parse(it.lastActiveAt), it.current) }
                add(buildJsonObject {
                    put("name", c.name)
                    put("devices", QualitySpendJson.encodeToJsonElement(c.devices))
                    put("now", c.now.toString()); put("today", c.today.toString()); put("zone", c.zone)
                    put("display", deviceList(devices, c.now, c.today, TimeZone.of(c.zone)).toJson())
                })
            }
        })
        put("bulkSignOutDone", buildJsonArray {
            listOf(DevicePlatform.Web, DevicePlatform.Android, DevicePlatform.Ios, null).forEach { p ->
                listOf(0, 1, 2).forEach { n ->
                    add(buildJsonObject {
                        put("signedOut", n); put("platform", p?.header); put("text", bulkSignOutDone(n, p))
                    })
                }
            }
        })
    }

    private class Case(val name: String, val devices: List<DeviceDto>, val now: Instant, val today: LocalDate, val zone: String)

    private fun DeviceListDisplay.toJson(): JsonObject = buildJsonObject {
        put("current", current?.toJson() ?: JsonNull)
        put("entries", buildJsonArray {
            entries.forEach { e ->
                add(
                    when (e) {
                        is DeviceEntry.Single -> buildJsonObject { put("kind", "single"); put("row", e.row.toJson()) }
                        is DeviceEntry.Group -> buildJsonObject {
                            put("kind", "group"); put("platform", e.platform.header); put("title", e.title); put("subtitle", e.subtitle)
                            put("rows", buildJsonArray { e.rows.forEach { add(it.toJson()) } })
                            put("signOutAll", e.signOutAll.toJson())
                        }
                    },
                )
            }
        })
        put("total", total); put("othersCount", othersCount)
        put("signOutOthers", signOutOthers?.toJson() ?: JsonNull)
    }

    private fun DeviceRowDisplay.toJson(): JsonElement = buildJsonObject {
        put("id", id); put("name", name); put("subtitle", subtitle); put("signOutLabel", signOutLabel)
    }

    private fun BulkSignOut.toJson(): JsonElement = buildJsonObject {
        put("platform", platform?.header); put("count", count); put("rowLabel", rowLabel); put("confirmTitle", confirmTitle)
    }
}
