package com.qualityspend.shared.fake

import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.repo.SessionEvent
import com.qualityspend.shared.repo.SessionRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class FakeSessionRepository(private val b: FakeBackend) : SessionRepository {
    override val me: StateFlow<Loadable<Me>> = b.meState.asStateFlow()
    private val deviceSink = MutableStateFlow(Loadable(b.devices.value))
    override val devices: StateFlow<Loadable<List<Device>>> = deviceSink.asStateFlow()
    override val events: SharedFlow<SessionEvent> = MutableSharedFlow()

    private fun publish() { deviceSink.update { Loadable(b.devices.value) } }

    override suspend fun refreshMe(): ApiResult<Me> = ok(b.meState.value.value ?: b.data.me)
    override suspend fun refreshDevices(): ApiResult<List<Device>> = ok(b.devices.value).also { publish() }
    override suspend fun signOutDevice(id: String): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.devices.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override suspend fun signOutOtherDevices(platform: DevicePlatform?): ApiResult<Int> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        fun goes(d: Device) = !d.current && (platform == null || DevicePlatform.fromWire(d.platform) == platform)
        val n = b.devices.value.count(::goes)
        b.devices.update { l -> l.filterNot(::goes) }
        publish()
        return ok(n)
    }
    /** Fake data stays as it is: the app signs out, and fake previews have nothing to delete. */
    override suspend fun deleteAccount(): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        return ok(Unit)
    }
    override fun clear() {}
}
