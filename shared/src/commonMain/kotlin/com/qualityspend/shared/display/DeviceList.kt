package com.qualityspend.shared.display

import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.DevicePolicy
import com.qualityspend.shared.model.Device
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Signed-in devices as Accounts › Settings shows them (design/signed-in-devices/grouping.md):
 * - [current]: this device, pinned first, never grouped, no Sign out button (null if the list doesn't hold it);
 * - [entries]: the other devices, newest activity first. Devices on a known platform ([DevicePlatform]) with 2+ on that
 *   platform form a [DeviceEntry.Group]; everything else (a lone device, or a null / blank / unknown platform) is a
 *   [DeviceEntry.Single];
 * - [total]: every device shown, this one included (the header's trailing count); [othersCount]: the others;
 * - [signOutOthers]: the account-wide "Sign out all other devices" row, only with 2+ other devices.
 *
 * Devices idle [DevicePolicy.IDLE_DAYS]+ days (except this one) are dropped, as the server would sign them out.
 */
data class DeviceListDisplay(
    val current: DeviceRowDisplay?,
    val entries: List<DeviceEntry>,
    val total: Int,
    val othersCount: Int,
    val signOutOthers: BulkSignOut?,
)

sealed interface DeviceEntry {
    /** A device row with its own Sign out. */
    data class Single(val row: DeviceRowDisplay) : DeviceEntry

    /**
     * 2+ devices on one platform. [title] "Web"; [subtitle] "4 browsers · active now"; [rows] newest first, each
     * subtitled without the platform; [signOutAll] the "Sign out all 4 browsers" row closing the expansion.
     */
    data class Group(
        val platform: DevicePlatform,
        val title: String,
        val subtitle: String,
        val rows: List<DeviceRowDisplay>,
        val signOutAll: BulkSignOut,
    ) : DeviceEntry
}

/**
 * One device row. [subtitle]: "This device · active now", "iOS · active 3 hours ago", or (in a group, or an unknown
 * platform) "Active 12 days ago". [signOutLabel]: its Sign out button's accessibility label; in groups and for unknown
 * platforms it carries the activity ("Sign out Chrome on Mac, active 12 days ago") so duplicate names stay apart.
 */
data class DeviceRowDisplay(val id: String, val name: String, val subtitle: String, val signOutLabel: String)

/**
 * A "sign out several" action. [platform] null: every other device. [rowLabel] "Sign out all 4 browsers" /
 * "Sign out all other devices"; [confirmTitle] "Sign out 4 browsers?" / "Sign out 7 other devices?".
 */
data class BulkSignOut(val platform: DevicePlatform?, val count: Int, val rowLabel: String, val confirmTitle: String)

fun deviceList(devices: List<Device>, now: Instant, today: LocalDate, zone: TimeZone): DeviceListDisplay {
    val currentDevice = devices.firstOrNull { it.current }
    val others = devices
        .filter { !it.current && !DevicePolicy.isIdle(it.lastActiveAt, now) }
        .sortedWith(compareByDescending<Device> { it.lastActiveAt }.thenBy { it.id })

    val known = others.groupBy { DevicePlatform.fromWire(it.platform) }
    val entries = buildList {
        others.filter { DevicePlatform.fromWire(it.platform) == null }.forEach { add(it.lastActiveAt to DeviceEntry.Single(inGroupRow(it, now))) }
        known.forEach { (platform, list) ->
            if (platform == null) return@forEach
            if (list.size == 1) {
                val d = list.single()
                add(d.lastActiveAt to DeviceEntry.Single(knownSingleRow(d, now)))
            } else {
                val newest = list.first().lastActiveAt
                val group = DeviceEntry.Group(
                    platform = platform,
                    title = platformTitle(platform),
                    subtitle = "${countNoun(platform, list.size)} · ${groupActivity(newest, now, today, zone)}",
                    rows = list.map { inGroupRow(it, now) },
                    signOutAll = BulkSignOut(
                        platform, list.size,
                        rowLabel = "Sign out all ${platformCountNoun(platform, list.size)}",
                        confirmTitle = "Sign out ${platformCountNoun(platform, list.size)}?",
                    ),
                )
                add(newest to group)
            }
        }
    }.sortedByDescending { it.first }.map { it.second }

    val othersCount = others.size
    return DeviceListDisplay(
        current = currentDevice?.let { DeviceRowDisplay(it.id, it.displayName, "This device · active now", "Sign out ${it.displayName}") },
        entries = entries,
        total = othersCount + if (currentDevice != null) 1 else 0,
        othersCount = othersCount,
        signOutOthers = if (othersCount >= 2) {
            BulkSignOut(null, othersCount, "Sign out all other devices", "Sign out $othersCount other devices?")
        } else {
            null
        },
    )
}

/**
 * The snackbar after a bulk sign-out, from the server's count (not the rows removed): "2 browsers signed out.",
 * "2 Android devices signed out.", "7 devices signed out."; 0: "Those devices were already signed out."
 */
fun bulkSignOutDone(signedOut: Int, platform: DevicePlatform?): String = when {
    signedOut <= 0 -> "Those devices were already signed out."
    platform == null -> "${Formatters.count(signedOut, "device")} signed out."
    else -> "${platformCountNoun(platform, signedOut)} signed out."
}

/** "Web", "Android", "iOS". */
fun platformTitle(platform: DevicePlatform): String = when (platform) {
    DevicePlatform.Web -> "Web"
    DevicePlatform.Android -> "Android"
    DevicePlatform.Ios -> "iOS"
}

/** "4 browsers" (Web), "2 devices" (Android, iOS): a group's subtitle, where the title already names the platform. */
private fun countNoun(platform: DevicePlatform, n: Int): String =
    if (platform == DevicePlatform.Web) Formatters.count(n, "browser") else Formatters.count(n, "device")

/** "4 browsers", "2 Android devices", "1 iOS device": stands alone, so it names the platform. */
private fun platformCountNoun(platform: DevicePlatform, n: Int): String =
    if (platform == DevicePlatform.Web) Formatters.count(n, "browser") else "$n ${platformTitle(platform)} ${if (n == 1) "device" else "devices"}"

/** "active now", "active 3 hours ago", "active yesterday", "active 12 days ago" (a row's activity, lower case). */
private fun rowActivity(lastActiveAt: Instant, now: Instant): String =
    if (now - lastActiveAt < DevicePolicy.ACTIVE_NOW) "active now" else "active " + Formatters.ago(lastActiveAt, now)

/** A group's newest activity by calendar day in the device's zone: "active now", "last active today / yesterday / 12 days ago". */
private fun groupActivity(newest: Instant, now: Instant, today: LocalDate, zone: TimeZone): String {
    if (now - newest < DevicePolicy.ACTIVE_NOW) return "active now"
    val days = newest.toLocalDateTime(zone).date.daysUntil(today)
    return when {
        days <= 0 -> "last active today"
        days == 1 -> "last active yesterday"
        else -> "last active $days days ago"
    }
}

private fun inGroupRow(d: Device, now: Instant): DeviceRowDisplay {
    val activity = rowActivity(d.lastActiveAt, now)
    return DeviceRowDisplay(d.id, d.displayName, activity.replaceFirstChar { it.uppercase() }, "Sign out ${d.displayName}, $activity")
}

private fun knownSingleRow(d: Device, now: Instant): DeviceRowDisplay =
    DeviceRowDisplay(d.id, d.displayName, deviceSubtitle(d, now), "Sign out ${d.displayName}")
