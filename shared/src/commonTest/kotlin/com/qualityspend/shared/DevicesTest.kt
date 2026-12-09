package com.qualityspend.shared

import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.SignOutOthersResponse
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.DevicePolicy
import com.qualityspend.shared.display.BulkSignOut
import com.qualityspend.shared.display.DeviceEntry
import com.qualityspend.shared.display.bulkSignOutDone
import com.qualityspend.shared.display.deviceList
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.SessionEvents
import com.qualityspend.shared.repo.SessionRepositoryImpl
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DevicesTest {
    private val now = Instant.parse("2026-11-28T21:00:00Z")
    private val zone = TimeZone.of("America/Chicago")
    private val today = LocalDate(2026, 11, 28)

    private fun d(id: String, platform: String?, ago: Duration, current: Boolean = false, name: String = id) =
        Device(id, name, platform ?: "", now - ago, current)

    private fun list(vararg devices: Device, at: Instant = now, on: LocalDate = today) = deviceList(devices.toList(), at, on, zone)

    // ---------- DevicePolicy, DevicePlatform ----------

    @Test fun `fake data makes the iPhone this device when the app runs on iOS`() {
        val android = FakeQualitySpendData()
        assertEquals(FakeQualitySpendData.DEVICE_PIXEL, android.me.deviceId)
        assertEquals(listOf(FakeQualitySpendData.DEVICE_PIXEL), android.devices.filter { it.current }.map { it.id })
        val ios = FakeQualitySpendData(thisDevice = DevicePlatform.Ios)
        assertEquals(FakeQualitySpendData.DEVICE_IPHONE, ios.me.deviceId)
        assertEquals(listOf(FakeQualitySpendData.DEVICE_IPHONE), ios.devices.filter { it.current }.map { it.id })
        assertEquals(ios.now, ios.devices.single { it.current }.lastActiveAt)
    }

    @Test fun `isIdle is exactly IDLE_DAYS`() {
        assertEquals(60, DevicePolicy.IDLE_DAYS)
        assertEquals(5.minutes, DevicePolicy.ACTIVE_NOW)
        assertEquals(false, DevicePolicy.isIdle(now - (60.days - 1.minutes), now))
        assertEquals(false, DevicePolicy.isIdle(now - (60.days - 1.seconds), now))
        assertEquals(true, DevicePolicy.isIdle(now - 60.days, now))
        assertEquals(true, DevicePolicy.isIdle(now - 90.days, now))
    }

    @Test fun `fromWire knows only the DevicePlatform values`() {
        assertEquals(DevicePlatform.Web, DevicePlatform.fromWire("web"))
        assertEquals(DevicePlatform.Ios, DevicePlatform.fromWire(" iOS "))
        assertEquals(DevicePlatform.Android, DevicePlatform.fromWire("android"))
        listOf(null, "", "  ", "tv", "other").forEach { assertNull(DevicePlatform.fromWire(it), "$it") }
    }

    // ---------- deviceList ----------

    @Test fun `the current device is pinned and never grouped`() {
        val l = list(
            d("pixel", "android", 2.hours, current = true, name = "Pixel 9"),
            d("tab", "android", 3.days),
            d("phone", "android", 4.days),
        )
        assertEquals("pixel", l.current!!.id)
        assertEquals("This device · active now", l.current!!.subtitle)
        val group = assertIs<DeviceEntry.Group>(l.entries.single())
        assertEquals(listOf("tab", "phone"), group.rows.map { it.id })
        assertEquals(3, l.total)
    }

    @Test fun `a group of one is a plain row and 2+ on a platform group`() {
        val l = list(
            d("me", "android", 0.seconds, current = true),
            d("iphone", "ios", 3.hours, name = "iPhone"),
            d("chrome", "web", 1.minutes, name = "Chrome on Mac"),
            d("chrome2", "web", 12.days, name = "Chrome on Mac"),
            d("safari", "web", 3.days, name = "Safari on iPhone"),
            d("firefox", "web", 41.days, name = "Firefox on Windows"),
            d("tablet", "android", 3.days, name = "Pixel Tablet"),
            d("tablet2", "android", 5.days, name = "Galaxy Tab"),
        )
        // Newest activity first: Web (1 min), iPhone (3 h), Android (3 days).
        val web = assertIs<DeviceEntry.Group>(l.entries[0])
        val iphone = assertIs<DeviceEntry.Single>(l.entries[1])
        val android = assertIs<DeviceEntry.Group>(l.entries[2])
        assertEquals(3, l.entries.size)

        assertEquals("Web", web.title)
        assertEquals("4 browsers · active now", web.subtitle)
        assertEquals(listOf("chrome", "safari", "chrome2", "firefox"), web.rows.map { it.id })
        assertEquals(listOf("Active now", "Active 3 days ago", "Active 12 days ago", "Active 41 days ago"), web.rows.map { it.subtitle })
        assertEquals("Sign out Chrome on Mac, active 12 days ago", web.rows[2].signOutLabel)
        assertEquals(BulkSignOut(DevicePlatform.Web, 4, "Sign out all 4 browsers", "Sign out 4 browsers?"), web.signOutAll)

        assertEquals("iOS · active 3 hours ago", iphone.row.subtitle)
        assertEquals("Sign out iPhone", iphone.row.signOutLabel)

        assertEquals("Android", android.title)
        assertEquals("2 devices · last active 3 days ago", android.subtitle)
        assertEquals(BulkSignOut(DevicePlatform.Android, 2, "Sign out all 2 Android devices", "Sign out 2 Android devices?"), android.signOutAll)

        assertEquals(8, l.total)
    }

    @Test fun `iOS groups say iOS devices`() {
        val l = list(d("a", "ios", 1.days), d("b", "ios", 2.days))
        val g = assertIs<DeviceEntry.Group>(l.entries.single())
        assertEquals("iOS", g.title)
        assertEquals("Sign out all 2 iOS devices", g.signOutAll.rowLabel)
        assertNull(l.current)
        assertEquals(2, l.total)
    }

    @Test fun `unknown platforms are always single rows, even three sharing one value`() {
        val l = list(
            d("me", "web", 0.seconds, current = true),
            d("tv1", "tv", 1.hours, name = "Living room"),
            d("tv2", "tv", 2.hours, name = "Living room"),
            d("tv3", "tv", 3.hours, name = "Living room"),
            d("blank", "", 4.hours, name = "Script"),
            d("blank2", "  ", 5.hours, name = "Script 2"),
            d("w1", "web", 6.hours),
            d("w2", "web", 7.hours),
        )
        val singles = l.entries.filterIsInstance<DeviceEntry.Single>()
        assertEquals(listOf("tv1", "tv2", "tv3", "blank", "blank2"), singles.map { it.row.id })
        assertEquals("Active 2 hours ago", singles[1].row.subtitle)
        assertEquals("Sign out Living room, active 2 hours ago", singles[1].row.signOutLabel)
        val group = assertIs<DeviceEntry.Group>(l.entries.last())
        assertEquals(listOf("w1", "w2"), group.rows.map { it.id })
        assertEquals(6, l.entries.size)
        assertTrue(l.entries.filterIsInstance<DeviceEntry.Group>().all { it.platform == DevicePlatform.Web })
    }

    @Test fun `stale devices are hidden at the server's boundary, never the current one`() {
        val l = list(
            d("me", "android", 200.days, current = true),
            d("almost", "web", 60.days - 1.minutes),
            d("gone", "web", 60.days),
            d("long-gone", "ios", 90.days),
        )
        assertEquals("me", l.current!!.id)
        assertEquals("This device · active now", l.current!!.subtitle)
        assertEquals(listOf("almost"), l.entries.map { (it as DeviceEntry.Single).row.id })
        assertEquals(2, l.total)
    }

    @Test fun `active now is under five minutes`() {
        val l = list(d("a", "tv", 4.minutes + 59.seconds), d("b", "tv", 5.minutes), d("c", "tv", 5.minutes + 1.seconds))
        assertEquals(listOf("Active now", "Active 5 min ago", "Active 5 min ago"), l.entries.map { (it as DeviceEntry.Single).row.subtitle })
        val known = list(d("x", "ios", 4.minutes + 59.seconds), d("y", "android", 5.minutes))
        assertEquals(listOf("iOS · active now", "Android · active 5 min ago"), known.entries.map { (it as DeviceEntry.Single).row.subtitle })
        val group = list(d("g1", "web", 5.minutes), d("g2", "web", 1.days)).entries.single() as DeviceEntry.Group
        assertEquals("2 browsers · last active today", group.subtitle)
        val groupNow = list(d("g1", "web", 4.minutes + 59.seconds), d("g2", "web", 1.days)).entries.single() as DeviceEntry.Group
        assertEquals("2 browsers · active now", groupNow.subtitle)
    }

    @Test fun `group activity uses calendar days in the device's zone`() {
        // 00:30 on Nov 29 in Chicago (06:30 UTC).
        val at = Instant.parse("2026-11-29T06:30:00Z")
        val on = LocalDate(2026, 11, 29)
        fun group(lastUtc: String) = deviceList(
            listOf(Device("a", "A", "web", Instant.parse(lastUtc), false), Device("b", "B", "web", Instant.parse("2026-11-01T12:00:00Z"), false)),
            at, on, zone,
        ).entries.single() as DeviceEntry.Group
        assertEquals("2 browsers · last active today", group("2026-11-29T06:10:00Z").subtitle)      // 00:10 Chicago
        assertEquals("2 browsers · last active yesterday", group("2026-11-29T05:50:00Z").subtitle)  // 23:50 Nov 28 Chicago
        assertEquals("2 browsers · last active 12 days ago", group("2026-11-17T18:00:00Z").subtitle)
    }

    @Test fun `only this device lists no others`() {
        val only = list(d("me", "web", 0.seconds, current = true))
        assertEquals(1, only.total)
        assertTrue(only.entries.isEmpty())
    }

    @Test fun `bulk sign-out snackbar uses the server's count`() {
        assertEquals("2 browsers signed out.", bulkSignOutDone(2, DevicePlatform.Web))
        assertEquals("1 browser signed out.", bulkSignOutDone(1, DevicePlatform.Web))
        assertEquals("2 Android devices signed out.", bulkSignOutDone(2, DevicePlatform.Android))
        assertEquals("1 iOS device signed out.", bulkSignOutDone(1, DevicePlatform.Ios))
        assertEquals("7 devices signed out.", bulkSignOutDone(7, null))
        assertEquals("1 device signed out.", bulkSignOutDone(1, null))
        assertEquals("Those devices were already signed out.", bulkSignOutDone(0, DevicePlatform.Web))
        assertEquals("Those devices were already signed out.", bulkSignOutDone(0, null))
    }

    @Test fun `fake data groups as designed`() {
        val data = FakeQualitySpendData()
        val l = deviceList(data.devices, data.now, data.today, TimeZone.UTC)
        assertEquals("Pixel 9", l.current!!.name)
        val web = l.entries.filterIsInstance<DeviceEntry.Group>().single { it.platform == DevicePlatform.Web }
        assertEquals("4 browsers · active now", web.subtitle)
        // This app's Pixel 9 is the current device, so the Pixel Tablet is the only other Android: a plain row.
        val singles = l.entries.filterIsInstance<DeviceEntry.Single>().map { it.row.name }
        assertEquals(listOf("iPhone", "Pixel Tablet"), singles)
        assertEquals(7, l.total)
    }

    // ---------- API client ----------

    @Test fun `all others sends no body, a platform sends JSON`() = runTest {
        val server = FakeServer()
        server.on("POST /v1/devices/sign-out-others") { ok(json(SignOutOthersResponse(3))) }
        val api = testApi(server)
        assertEquals(3, api.signOutOtherDevices().let { assertIs<ApiResult.Ok<SignOutOthersResponse>>(it).value.signedOut })
        assertTrue(server.requests[0].body !is TextContent, "no body for all others")
        assertEquals("", server.bodyOf(server.requests[0]))

        api.signOutOtherDevices(DevicePlatform.Web)
        val body = server.requests[1].body as TextContent
        assertEquals("""{"platform":"web"}""", body.text)
        assertEquals(ContentType.Application.Json, body.contentType.withoutParameters())
    }

    // ---------- SessionRepository ----------

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private val dtos = listOf(
        DeviceDto("me", "Pixel 9", "android", now.toString(), true),
        DeviceDto("w1", "Chrome on Mac", "web", (now - 1.hours).toString(), false),
        DeviceDto("w2", "Safari on iPhone", "web", (now - 2.hours).toString(), false),
        DeviceDto("w3", "Chrome on Mac", "web", (now - 3.hours).toString(), false),
        DeviceDto("w4", "Firefox on Windows", "web", (now - 4.hours).toString(), false),
        DeviceDto("i1", "iPhone", "ios", (now - 5.hours).toString(), false),
        DeviceDto("x1", "Script", "tv", (now - 6.hours).toString(), false),
    )

    private class Env {
        val server = FakeServer()
        val session = SessionRepositoryImpl(testApi(server), CacheCoordinator(), SessionEvents())
    }

    @Test fun `platform sign-out drops only that platform, then takes the server's count and refreshes`() = runTest {
        val env = Env()
        env.server.on("GET /v1/devices") { ok(json(dtos)) }
        env.session.refreshDevices()
        val gate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/devices/sign-out-others") {
            gate.await()
            ok(json(SignOutOthersResponse(2)))
        }
        val call = async(Dispatchers.Default) { env.session.signOutOtherDevices(DevicePlatform.Web) }
        val optimistic = env.session.devices.await { l -> l.value?.none { it.platform == "web" } == true }
        assertEquals(listOf("me", "i1", "x1"), optimistic.value!!.map { it.id })

        // The server signed out only 2 (two were gone already) and one browser came back meanwhile.
        env.server.on("GET /v1/devices") { ok(json(listOf(dtos[0], dtos[1]) + dtos.filter { it.platform != "web" }.drop(1))) }
        gate.complete(Unit)
        assertEquals(ApiResult.Ok(2), call.await())
        assertEquals(listOf("me", "w1", "i1", "x1"), env.session.devices.value.value!!.map { it.id })
        assertEquals("GET /v1/devices", env.server.requests.last().let { "${it.method.value} ${it.url.encodedPath}" })
    }

    @Test fun `all-others sign-out keeps only this device, unknown platforms included`() = runTest {
        val env = Env()
        env.server.on("GET /v1/devices") { ok(json(dtos)) }
        env.session.refreshDevices()
        val gate = CompletableDeferred<Unit>()
        env.server.on("POST /v1/devices/sign-out-others") { gate.await(); ok(json(SignOutOthersResponse(6))) }
        val call = async(Dispatchers.Default) { env.session.signOutOtherDevices() }
        env.session.devices.await { it.value?.map { d -> d.id } == listOf("me") }
        env.server.on("GET /v1/devices") { ok(json(dtos.take(1))) }
        gate.complete(Unit)
        assertEquals(ApiResult.Ok(6), call.await())
    }

    @Test fun `a failed sign-out restores the exact snapshot`() = runTest {
        val env = Env()
        env.server.on("GET /v1/devices") { ok(json(dtos)) }
        env.session.refreshDevices()
        val before = env.session.devices.value.value
        env.server.on("POST /v1/devices/sign-out-others") { error(HttpStatusCode.InternalServerError, "internal") }
        val r = env.session.signOutOtherDevices(DevicePlatform.Web)
        assertIs<ApiResult.Err>(r)
        assertEquals(before, env.session.devices.value.value)
        assertEquals(1, env.server.requests.count { it.url.encodedPath == "/v1/devices" }) // no refresh on failure
    }

    @Test fun `signing out a device that's already gone is Ok and the row stays gone`() = runTest {
        val env = Env()
        env.server.on("GET /v1/devices") { ok(json(dtos)) }
        env.session.refreshDevices()
        env.server.on("DELETE /v1/devices/w2") { error(HttpStatusCode.NotFound, "not_found") }
        assertEquals(ApiResult.Ok(Unit), env.session.signOutDevice("w2"))
        assertTrue(env.session.devices.value.value!!.none { it.id == "w2" })

        env.server.on("DELETE /v1/devices/w3") { error(HttpStatusCode.InternalServerError, "internal") }
        assertIs<ApiResult.Err>(env.session.signOutDevice("w3"))
        assertTrue(env.session.devices.value.value!!.any { it.id == "w3" })
    }

    @Test fun `NotFound maps from a 404`() {
        assertIs<AppError.NotFound>(AppError.fromCode(404, "not_found", "Device not found", null, null))
    }
}
