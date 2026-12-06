package com.qualityspend.app.feature.accounts

import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.DeviceEntry
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Device
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Accounts › Signed-in devices: the mapper's states and which groups stay open (grouping.md §2–§3). */
class AccountsDevicesMappingTest {
    private val data = FakeQualitySpendData()

    private fun state(devices: Loadable<List<Device>>, expanded: Set<DevicePlatform> = emptySet()) = accountsUiState(
        Loadable(data.connections), devices, Loadable(data.rules), Loadable(data.categories), data.now,
        local = AccountsUiState(expandedDeviceGroups = expanded), hideBalances = false,
    )

    private fun without(vararg ids: String) = Loadable(data.devices.filterNot { it.id in ids })

    @Test fun `groups start collapsed and the outer list starts open`() {
        val s = state(Loadable(data.devices))
        assertTrue(s.devicesExpanded)
        assertTrue(s.expandedDeviceGroups.isEmpty())
        assertTrue(s.devices!!.entries.any { it is DeviceEntry.Group && it.platform == DevicePlatform.Web })
    }

    @Test fun `an open group stays open when it shrinks to two`() {
        val s = state(without(FakeQualitySpendData.DEVICE_SAFARI, FakeQualitySpendData.DEVICE_FIREFOX), setOf(DevicePlatform.Web))
        assertEquals(setOf(DevicePlatform.Web), s.expandedDeviceGroups)
    }

    @Test fun `a group down to one device, or gone, leaves the open set`() {
        val one = state(
            without(FakeQualitySpendData.DEVICE_SAFARI, FakeQualitySpendData.DEVICE_FIREFOX, FakeQualitySpendData.DEVICE_CHROME_OLD),
            setOf(DevicePlatform.Web),
        )
        assertTrue(one.expandedDeviceGroups.isEmpty())
        assertTrue(one.devices!!.entries.none { it is DeviceEntry.Group })
        val gone = state(Loadable(data.devices.filter { it.platform != "web" }), setOf(DevicePlatform.Web))
        assertTrue(gone.expandedDeviceGroups.isEmpty())
    }

    @Test fun `first load shows a skeleton and no count`() {
        val s = state(Loadable(loading = true))
        assertTrue(s.devicesLoading)
        assertNull(s.devices)
        assertNull(s.devicesError)
    }

    @Test fun `a failed load says why, over the cached list when there is one`() {
        val none = state(Loadable(error = AppError.Offline))
        assertFalse(none.devicesLoading)
        assertEquals(AppError.Offline.readMessage, none.devicesError)
        assertNull(none.devices)
        val cached = state(Loadable(data.devices, error = AppError.Offline))
        assertEquals(AppError.Offline.readMessage, cached.devicesError)
        assertEquals(7, cached.devices?.total)
    }
}
