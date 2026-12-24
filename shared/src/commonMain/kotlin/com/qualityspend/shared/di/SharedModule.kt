package com.qualityspend.shared.di

import com.qualityspend.shared.repo.BillsRepositoryImpl
import com.qualityspend.shared.repo.BillsRepository
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.BudgetsRepositoryImpl
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.CategoriesRepositoryImpl
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.ConnectionsRepositoryImpl
import com.qualityspend.shared.repo.FamilyRepository
import com.qualityspend.shared.repo.FamilyRepositoryImpl
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.GoalsRepositoryImpl
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.repo.RetirementRepositoryImpl
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.LabelsRepositoryImpl
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.OverviewRepositoryImpl
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.RulesRepositoryImpl
import com.qualityspend.shared.repo.SeenGuides
import com.qualityspend.shared.repo.ServerBillsApi
import com.qualityspend.shared.repo.SessionEvents
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.repo.SessionRepositoryImpl
import com.qualityspend.shared.repo.TransactionStore
import com.qualityspend.shared.repo.TransactionsRepository
import com.qualityspend.shared.repo.TransactionsRepositoryImpl
import com.qualityspend.shared.repo.ClockDateTicker
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.UpcomingRepository
import com.qualityspend.shared.repo.UpcomingRepositoryImpl
import com.qualityspend.shared.prefs.MemoryPendingGuidesStore
import com.qualityspend.shared.prefs.PendingGuidesStore
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.time.Clock
import kotlin.time.Instant

/** The real clock in the device's time zone. */
class SystemAppClock(private val zone: TimeZone = TimeZone.currentSystemDefault()) : AppClock {
    override fun now(): Instant = Clock.System.now()
    override fun today(): LocalDate = now().toLocalDateTime(zone).date
}

internal val SharedScope = named("qualityspend.sharedScope")

/**
 * Everything `:shared` provides. The app module must provide [com.qualityspend.shared.auth.AuthProvider],
 * [com.qualityspend.shared.auth.DeviceInfo] and [com.qualityspend.shared.auth.ApiConfig].
 */
val sharedModule: Module = sharedModule()

/** [engine] is for tests (Ktor MockEngine); the app uses the platform engine. */
fun sharedModule(engine: (() -> HttpClientEngine)? = null): Module = module {
    single<CoroutineScope>(SharedScope) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single<AppClock> { SystemAppClock() }
    single { SessionEvents() }
    single { CacheCoordinator() }
    single { TransactionStore() }
    single {
        val events = get<SessionEvents>()
        QualitySpendApi((engine ?: ::platformHttpEngine)(), get(), get(), get(), onSignedOut = events::signedOut)
    }
    single { SeenGuides(get()) }
    // The platform's PendingGuidesStore (AppPreferences / UserDefaults) once it provides one; in memory until then.
    single<SessionRepository> {
        SessionRepositoryImpl(get(), get(), get(), get(), getOrNull<PendingGuidesStore>() ?: MemoryPendingGuidesStore(), get(SharedScope))
    }
    single<ConnectionsRepository> { ConnectionsRepositoryImpl(get(), get(), get(), get(SharedScope)) }
    single<TransactionsRepository> { TransactionsRepositoryImpl(get(), get(), get(), get(SharedScope)) }
    single<CategoriesRepository> { CategoriesRepositoryImpl(get(), get(), get(), get(SharedScope)) }
    single<LabelsRepository> { LabelsRepositoryImpl(get(), get()) }
    single<RulesRepository> { RulesRepositoryImpl(get(), get(), get()) }
    single<BudgetsRepository> { BudgetsRepositoryImpl(get(), get(), get(SharedScope)) }
    single<OverviewRepository> { OverviewRepositoryImpl(get(), get(), get(), get(SharedScope)) }
    single<GoalsRepository> { GoalsRepositoryImpl(get(), get(), get(), get()) }
    single<BillsRepository> { BillsRepositoryImpl(ServerBillsApi(get(), get()), get(), get(SharedScope), get(), session = get()) }
    single<RetirementRepository> { RetirementRepositoryImpl(get(), get(), get()) }
    single<FamilyRepository> { FamilyRepositoryImpl(get(), get(), get()) }
    single<LocalDateTicker> { ClockDateTicker(get()) }
    single<com.qualityspend.shared.repo.NotificationSettingsRepository> {
        com.qualityspend.shared.repo.NotificationSettingsRepositoryImpl(com.qualityspend.shared.repo.ServerNotificationSettingsApi(get()), get(), get(), get(SharedScope))
    }
    single<UpcomingRepository> { UpcomingRepositoryImpl(get(), get(), get(), get(), get(), get(SharedScope)) }
}
