package com.qualityspend.shared.di

import com.qualityspend.shared.auth.ApiConfig
import com.qualityspend.shared.auth.AuthProvider
import com.qualityspend.shared.auth.DeviceInfo
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.fakeSharedModule
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BillsRepository
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.FamilyRepository
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.UpcomingRepository
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.repo.TransactionsRepository
import com.qualityspend.shared.prefs.PendingGuidesStore
import com.qualityspend.shared.prefs.PushTokenStore
import com.qualityspend.shared.repo.NotificationSettingsRepository
import com.qualityspend.shared.repo.PushTokenRegistrar
import com.qualityspend.shared.repo.PushTokenRegistrarImpl
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.dsl.module

/**
 * Swift entry point (Koin's Kotlin DSL isn't usable from Swift). Call at app launch, before any repository is
 * read, then read repositories from [SharedRepositories]. Safe to call repeatedly (and after
 * [startQualitySpendFake]): an already-running graph is stopped and replaced, so the last call wins. Create a new
 * [SharedRepositories] after each call.
 * ```swift
 * IosKoinKt.startQualitySpend(auth: auth, device: device, config: ApiConfig(baseUrl: url, clientVersion: "0.1.0"))
 * let repos = SharedRepositories()
 * ```
 */
fun startQualitySpend(auth: AuthProvider, device: DeviceInfo, config: ApiConfig) {
    restartKoin(
        module {
            single { auth }
            single { device }
            single { config }
            // Push (delivery.md §6.2): the token store in UserDefaults and the shared register-on-start rule.
            single { UserDefaultsPushTokenStore() }
            single<PushTokenStore> { get<UserDefaultsPushTokenStore>() }
            single<PushTokenRegistrar> { PushTokenRegistrarImpl(get(), get(), get()) }
            // Walkthroughs closed whose "seen" the server hasn't confirmed (design/onboarding/plan.md §1.3).
            single { UserDefaultsPendingGuidesStore() }
            single<PendingGuidesStore> { get<UserDefaultsPendingGuidesStore>() }
        },
        sharedModule,
    )
}

/**
 * SwiftUI previews and XCTest: the in-memory sample data, no network (same as Android's Paparazzi setup).
 * Call before any repository is read; safe to call repeatedly (each preview / `setUp`), the last call wins.
 */
fun startQualitySpendFake(backend: FakeBackend = FakeBackend()) {
    restartKoin(fakeSharedModule(backend))
}

/** Every repository `:shared` provides, resolved from Koin, for Swift view models. */
class SharedRepositories : KoinComponent {
    val clock: AppClock by inject()
    val session: SessionRepository by inject()
    val connections: ConnectionsRepository by inject()
    val transactions: TransactionsRepository by inject()
    val categories: CategoriesRepository by inject()
    val labels: LabelsRepository by inject()
    val rules: RulesRepository by inject()
    val budgets: BudgetsRepository by inject()
    val overview: OverviewRepository by inject()
    val goals: GoalsRepository by inject()
    val bills: BillsRepository by inject()
    val retirement: RetirementRepository by inject()
    val family: FamilyRepository by inject()
    val upcoming: UpcomingRepository by inject()
    val dateTicker: LocalDateTicker by inject()
    val notificationSettings: NotificationSettingsRepository by inject()
}
