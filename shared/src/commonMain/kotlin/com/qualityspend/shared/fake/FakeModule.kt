package com.qualityspend.shared.fake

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
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.repo.TransactionsRepository
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.UpcomingRepository
import org.koin.core.module.Module
import org.koin.dsl.module

/** Every repository backed by [FakeBackend]: previews, Paparazzi and UI tests. No network. */
fun fakeSharedModule(backend: FakeBackend = FakeBackend()): Module = module {
    single { backend }
    single<AppClock> { backend.clock }
    single<SessionRepository> { backend.session }
    single<ConnectionsRepository> { backend.connectionsRepo }
    single<TransactionsRepository> { backend.transactions }
    single<CategoriesRepository> { backend.categories }
    single<LabelsRepository> { backend.labelsRepo }
    single<RulesRepository> { backend.rulesRepo }
    single<BudgetsRepository> { backend.budgets }
    single<BillsRepository> { backend.bills }
    single<OverviewRepository> { backend.overview }
    single<GoalsRepository> { backend.goals }
    single<RetirementRepository> { backend.retirement }
    single<FamilyRepository> { backend.family }
    single<UpcomingRepository> { backend.upcoming }
    single<com.qualityspend.shared.repo.NotificationSettingsRepository> { backend.notificationSettings }
    single<LocalDateTicker> { backend.dateTicker }
}
