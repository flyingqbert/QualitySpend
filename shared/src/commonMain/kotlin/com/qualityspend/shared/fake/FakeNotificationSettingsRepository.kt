package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.NotificationSettingsDisplay
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.model.QuietEdge
import com.qualityspend.shared.repo.NotificationSettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owner defaults for November 2026; [FakeBackend.failNext] fails the next save (rolled back). */
internal class FakeNotificationSettingsRepository(private val b: FakeBackend) : NotificationSettingsRepository {
    private val state = MutableStateFlow(Loadable(NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-11")))
    override val settings: StateFlow<Loadable<NotificationSettings>> = state.asStateFlow()
    private val current get() = state.value.value!!

    override suspend fun refresh(): ApiResult<NotificationSettings> = ApiResult.Ok(current)
    override suspend fun refreshIfStale(): ApiResult<NotificationSettings>? = null

    override suspend fun setEnabled(switch: NotificationSwitch, on: Boolean): ApiResult<Unit> {
        if (switch.read(current) == null) return ApiResult.Err(AppError.OwnerOnly(NotificationSettingsDisplay.OWNER_ONLY))
        b.takeFailure()?.let { return ApiResult.Err(it) }
        state.value = Loadable(switch.write(current, on))
        return ApiResult.Ok(Unit)
    }

    override suspend fun setQuietTime(edge: QuietEdge, time: String): ApiResult<Unit> {
        NotificationSettingsRules.quietHoursProblem(time, edge.other.read(current))?.let { return ApiResult.Err(AppError.Validation(it)) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        state.value = Loadable(edge.write(current, time))
        return ApiResult.Ok(Unit)
    }
}
