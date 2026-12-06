package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.accounts.AccountsUiState
import com.qualityspend.app.feature.accounts.DevicesSection
import com.qualityspend.app.feature.accounts.SettingsCard
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.feature.accounts.SignOutConfirmDialog
import com.qualityspend.app.feature.accounts.SignOutTarget
import com.qualityspend.app.feature.accounts.accountsUiState
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.DeviceEntry
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Device
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.days

/**
 * Accounts › Settings › Signed-in devices grouped by platform (design/signed-in-devices/grouping.md §9).
 * Fixture: the shared fake devices (Pixel 9 is this device; 4 browsers; Pixel Tablet; iPhone) plus a second other
 * Android, so Android forms a group of 2 here.
 */
class AccountsDevicesSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val data = FakeQualitySpendData()
    private val galaxy = Device("device-galaxy", "Galaxy Tab S9", "android", data.now - 9.days, current = false)
    private val grouped = data.devices + galaxy

    private fun state(devices: Loadable<List<Device>>, expanded: Set<DevicePlatform> = emptySet()) = accountsUiState(
        Loadable(data.connections), devices, Loadable(data.rules), Loadable(data.categories), data.now,
        local = AccountsUiState(expandedDeviceGroups = expanded), hideBalances = false,
    )

    /** The whole Settings card: where the devices sit (1.5× on a taller screen so nothing is cut off). */
    private fun all(name: String, s: AccountsUiState) {
        for (look in Look.entries) {
            paparazzi.snap(name, look, if (look == Look.LargeFont) LongPhone else Phone) {
                Box(Modifier.padding(16.dp)) { SettingsCard(s, {}, {}, {}, {}) }
            }
        }
    }

    /**
     * Only the Signed-in devices row and its expansion, for lists that run long. At 1.5× it still runs past a phone,
     * so that look gets a taller screen: the whole expansion has to show (§4: no clipping, ≤ 2-line wraps).
     */
    private fun devicesOnly(name: String, s: AccountsUiState) {
        for (look in Look.entries) {
            paparazzi.snap(name, look, if (look == Look.LargeFont) LongPhone else Phone) {
                Box(Modifier.padding(16.dp)) { QsListCard { DevicesSection(s) {} } }
            }
        }
    }

    /** Pixel 5 width, ~1,250dp tall. */
    private val LongPhone = Phone.copy(screenHeight = 3440)

    @Composable private fun Dialog(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
    }

    /** Web 4 and Android 2 collapsed, the iPhone a lone row, the 60-day note and "Sign out all other devices". */
    @Test fun grouped() = all("accounts_devices_grouped", state(Loadable(grouped)))

    /** Web open: both "Chrome on Mac" rows told apart by their activity; "Sign out all 4 browsers" closes the group. */
    @Test fun groupExpanded() = devicesOnly("accounts_devices_group_expanded", state(Loadable(grouped), setOf(DevicePlatform.Web)))

    /** A device on a platform this build doesn't know: always its own row, beside the groups. */
    @Test fun unknownPlatform() = devicesOnly(
        "accounts_devices_unknown_platform",
        state(Loadable(grouped + Device("device-tv", "Living room TV", "tv", data.now - 2.days, current = false))),
    )

    /** Only this device: no groups, no "Sign out all other devices". */
    @Test fun onlyThis() = all("accounts_devices_only_this", state(Loadable(data.devices.filter { it.current })))

    @Test fun loading() = all("accounts_devices_loading", state(Loadable(loading = true)))

    @Test fun error() = all("accounts_devices_error", state(Loadable(error = AppError.Offline)))

    @Test fun confirmGroup() {
        val web = state(Loadable(grouped)).devices!!.entries.filterIsInstance<DeviceEntry.Group>().first { it.platform == DevicePlatform.Web }
        for (look in Look.entries) paparazzi.snap("accounts_devices_confirm_group", look) {
            Dialog { SignOutConfirmDialog(SignOutTarget.Platform(web.signOutAll), {}, inline = true) }
        }
    }

    @Test fun confirmOthers() {
        val all = state(Loadable(grouped)).devices!!.signOutOthers!!
        for (look in Look.entries) paparazzi.snap("accounts_devices_confirm_others", look) {
            Dialog { SignOutConfirmDialog(SignOutTarget.AllOthers(all), {}, inline = true) }
        }
    }
}
