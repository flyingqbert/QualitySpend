package com.qualityspend.shared.repo

import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.NotificationSettingsDisplay
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.model.QuietEdge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** The settings call the repository makes; [QualitySpendApi] in the app, a fake in tests. */
internal interface NotificationSettingsApi {
    suspend fun get(): ApiResult<NotificationSettings>
    suspend fun patch(update: NotificationSettingsUpdate): ApiResult<NotificationSettings>
}

internal class ServerNotificationSettingsApi(private val api: QualitySpendApi) : NotificationSettingsApi {
    override suspend fun get() = api.notificationSettings()
    override suspend fun patch(update: NotificationSettingsUpdate) = api.updateNotificationSettings(update)
}

internal class NotificationSettingsRepositoryImpl(
    private val api: NotificationSettingsApi,
    private val clock: AppClock,
    private val coordinator: CacheCoordinator,
    private val scope: CoroutineScope,
) : NotificationSettingsRepository {
    private val state = MutableStateFlow(Loadable<NotificationSettings>())
    override val settings: StateFlow<Loadable<NotificationSettings>> = state.asStateFlow()

    /** Booleans for switches, "HH:mm" for times; keyed by field ([NotificationSwitch.name], [QuietEdge.name]). */
    private val saves = LatestWinsSaves<Any>()
    private var loadedAt: Instant? = null
    private var loadedOn: LocalDate? = null

    init {
        coordinator.onClear {
            state.value = Loadable()
            loadedAt = null
            loadedOn = null
        }
    }

    override suspend fun refresh(): ApiResult<NotificationSettings> {
        val generation = coordinator.generation
        val since = saves.stamp()
        state.update { it.copy(loading = true) }
        val r = api.get()
        if (coordinator.generation != generation) return r
        return when (r) {
            is ApiResult.Ok -> saves.commit(since) { keep ->
                if (coordinator.generation != generation) return@commit r
                val shown = state.value.value
                val merged = if (shown == null) r.value else keep.fold(r.value) { s, key -> carry(key, from = shown, into = s) }
                state.value = Loadable(merged)
                loadedAt = clock.now()
                loadedOn = clock.today()
                ApiResult.Ok(merged)
            }
            is ApiResult.Err -> r.also { e -> state.update { it.copy(loading = false, error = e.error) } }
        }
    }

    override suspend fun refreshIfStale(): ApiResult<NotificationSettings>? {
        val at = loadedAt
        val stale = state.value.value == null || at == null || clock.now() - at > NotificationSettingsRepository.STALE_AFTER ||
            loadedOn != clock.today()
        return if (stale) refresh() else null
    }

    override suspend fun setEnabled(switch: NotificationSwitch, on: Boolean): ApiResult<Unit> {
        val current = state.value.value ?: return ApiResult.Err(AppError.NotFound())
        val shown = switch.read(current) ?: return ApiResult.Err(OWNER_ONLY)
        val r = save(switch.name, on, shown, { s, v -> switch.write(s, v as Boolean) }, { v -> switch.update(v as Boolean) }) { switch.read(it) ?: false }
        if (r is ApiResult.Err && r.error is AppError.OwnerOnly) {
            // The role changed under them: the refetch drops the re-auth row.
            scope.launch { refresh() }
            return ApiResult.Err(OWNER_ONLY)
        }
        return r
    }

    override suspend fun setQuietTime(edge: QuietEdge, time: String): ApiResult<Unit> {
        val current = state.value.value ?: return ApiResult.Err(AppError.NotFound())
        if (!NotificationSettingsRules.isHalfHour(time)) return ApiResult.Err(AppError.Validation("Times must look like 07:30, on the hour or half hour"))
        NotificationSettingsRules.quietHoursProblem(time, edge.other.read(current))?.let { return ApiResult.Err(AppError.Validation(it)) }
        return save(edge.name, time, edge.read(current), { s, v -> edge.write(s, v as String) }, { v -> edge.update(v as String) }) { edge.read(it) }
    }

    private suspend fun save(
        key: String,
        value: Any,
        shown: Any,
        write: (NotificationSettings, Any) -> NotificationSettings,
        update: (Any) -> NotificationSettingsUpdate,
        read: (NotificationSettings) -> Any,
    ): ApiResult<Unit> {
        if (value == shown) return ApiResult.Ok(Unit)
        // A sign-out (or joining a family) in between drops the cache: nothing from this save may write into the next one.
        val generation = coordinator.generation
        return saves.save(
            key = key,
            value = value,
            shown = shown,
            show = { v -> if (coordinator.generation == generation) state.update { l -> l.copy(value = l.value?.let { write(it, v) }) } },
            send = { v -> api.patch(update(v)) },
            confirmedFrom = read,
            // Only this key: the response's other fields may be older than another key's pending save.
            onConfirmed = { dto -> if (coordinator.generation == generation) state.update { l -> l.copy(value = l.value?.let { write(it, read(dto)) }) } },
        )
    }

    /** Copies one key's on-screen value over the fetched copy. */
    private fun carry(key: String, from: NotificationSettings, into: NotificationSettings): NotificationSettings {
        NotificationSwitch.entries.firstOrNull { it.name == key }?.let { sw ->
            val v = sw.read(from) ?: return into
            return if (sw.read(into) == null) into else sw.write(into, v)
        }
        QuietEdge.entries.firstOrNull { it.name == key }?.let { return it.write(into, it.read(from)) }
        return into
    }

    private companion object {
        val OWNER_ONLY = AppError.OwnerOnly(NotificationSettingsDisplay.OWNER_ONLY)
    }
}
