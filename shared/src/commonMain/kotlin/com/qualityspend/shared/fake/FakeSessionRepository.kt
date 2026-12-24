package com.qualityspend.shared.fake

import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

internal class FakeSessionRepository(private val b: FakeBackend) : SessionRepository {
    override val me: StateFlow<Loadable<Me>> = b.meState.asStateFlow()
    private val deviceSink = MutableStateFlow(Loadable(b.devices.value))
    override val devices: StateFlow<Loadable<List<Device>>> = deviceSink.asStateFlow()
    override val events: SharedFlow<SessionEvent> = MutableSharedFlow()

    private fun publish() { deviceSink.update { Loadable(b.devices.value) } }

    override suspend fun refreshMe(): ApiResult<Me> {
        val me = b.meState.value.value ?: b.data.me
        b.pendingGuides.pending(me.userId).first().forEach { seen(it); put(me.userId, it) }
        return ok(b.meState.value.value ?: me)
    }

    /** As the real one: pending first, then `me`, then the PUT ([FakeBackend.failNext] fails it and keeps it pending). */
    override suspend fun markGuideSeen(guide: String): ApiResult<Unit> {
        val person = b.meState.value.value?.userId
        if (person != null) b.pendingGuides.add(person, guide)
        seen(guide)
        return put(person, guide)
    }

    private fun seen(guide: String) =
        b.meState.update { l -> l.copy(value = l.value?.let { m -> m.copy(seenGuides = m.seenGuides?.let { (it + guide).distinct() }) }) }

    private suspend fun put(person: String?, guide: String): ApiResult<Unit> {
        val failure = b.takeFailure()
        if (failure != null && failure !is AppError.Validation) return ApiResult.Err(failure)
        b.guidePuts += guide
        if (person != null) b.pendingGuides.remove(person, guide)
        return ok(Unit)
    }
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
