package com.qualityspend.app.di

import com.qualityspend.app.feature.bills.BillsViewModel
import org.koin.core.module.dsl.viewModel
import com.qualityspend.app.core.auth.DeleteAccount
import android.os.SystemClock
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.app.core.applock.ScreenLockPrompts
import com.qualityspend.app.core.applock.SystemScreenLockPrompts
import com.qualityspend.app.core.applock.hasScreenLock
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.core.auth.AuthState
import com.qualityspend.app.core.auth.FirebaseAuthGateway
import com.qualityspend.app.core.auth.SessionController
import com.qualityspend.app.core.push.FirebasePushTokenSource
import com.qualityspend.app.core.push.PushTokenSync
import com.qualityspend.shared.repo.PushTokenRegistrar
import com.qualityspend.shared.repo.PushTokenRegistrarImpl
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.app.core.device.DeviceNames
import com.qualityspend.app.core.images.BankLogoLoader
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.core.family.FamilyJoinRequests
import com.qualityspend.app.feature.family.FamilyViewModel
import com.qualityspend.app.feature.family.JoinFamilyViewModel
import com.qualityspend.app.core.settings.AppPreferences
import com.qualityspend.app.feature.accounts.AccountsViewModel
import com.qualityspend.app.feature.budgets.BudgetEditViewModel
import com.qualityspend.app.feature.budgets.BudgetsViewModel
import com.qualityspend.app.feature.budgets.CategoryTransactionsViewModel
import com.qualityspend.app.feature.categories.ManageCategoriesViewModel
import com.qualityspend.app.feature.categories.NewCategoryViewModel
import com.qualityspend.app.feature.detail.TransactionDetailViewModel
import com.qualityspend.app.feature.overview.OverviewViewModel
import com.qualityspend.app.feature.rules.RulesViewModel
import com.qualityspend.app.feature.split.SplitViewModel
import com.qualityspend.app.feature.transactions.TransactionsViewModel
import com.qualityspend.app.feature.signin.SignInViewModel
import com.qualityspend.app.feature.yearreview.YearInReviewViewModel
import com.qualityspend.app.navigation.AppShellViewModel
import com.qualityspend.shared.auth.ApiConfig
import com.qualityspend.shared.auth.AuthProvider
import com.qualityspend.shared.auth.DeviceInfo
import com.qualityspend.shared.auth.DevicePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import com.qualityspend.app.feature.notifications.NotificationsViewModel
import com.qualityspend.app.feature.upcoming.UpcomingViewModel
import com.qualityspend.app.feature.goals.GoalsViewModel
import com.qualityspend.app.feature.retirement.RetirementViewModel
import com.qualityspend.app.feature.retirement.wizard.AddRetirementPersonViewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Lives as long as the process: session watching, post-sign-in registration. */
val AppScope = named("qualityspend.appScope")

/**
 * Android-side bindings. `:shared`'s `sharedModule` needs exactly three things from us:
 * [AuthProvider], [DeviceInfo] and [ApiConfig]. Everything else here is app plumbing and
 * ViewModels (add yours to [viewModelsModule]).
 */
val appModule = module {
    single<CoroutineScope>(AppScope) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    single { AppPreferences(androidContext()) }
    single<com.qualityspend.app.core.settings.HideBalancesStore> { get<AppPreferences>() }
    single<com.qualityspend.app.core.settings.AccountGroupsStore> { get<AppPreferences>() }
    single<com.qualityspend.shared.prefs.BanksExpandedStore> { get<AppPreferences>() }
    single<com.qualityspend.shared.prefs.SpendingGraphStore> { get<AppPreferences>() }
    single<com.qualityspend.shared.prefs.AppLockStore> { get<AppPreferences>() }
    single { AuthManager(get(), FirebaseAuthGateway.create(androidContext()), get(AppScope)) }
    single {
        val context = androidContext()
        val auth = get<AuthManager>()
        AppLockController(
            store = get(),
            // Unknown is a session still being restored, never "signed out".
            signedIn = auth.state.map { s -> if (s == AuthState.Unknown) null else s is AuthState.SignedIn },
            scope = get(AppScope),
            hasScreenLock = { hasScreenLock(context) },
            now = SystemClock::elapsedRealtime,
        )
    }
    single<ScreenLockPrompts> { SystemScreenLockPrompts(get<AppLockController>().credentialAsk) }
    single<AuthProvider> { get<AuthManager>() }
    single<com.qualityspend.shared.prefs.PushTokenStore> { get<AppPreferences>() }
    single<com.qualityspend.shared.prefs.NotificationPermissionStore> { get<AppPreferences>() }
    // On disk, so a walkthrough left offline (or just before the app is killed) never opens again; sharedModule's
    // SessionRepository picks it up instead of its in-memory default.
    single<com.qualityspend.shared.prefs.PendingGuidesStore> { get<AppPreferences>() }
    single<com.qualityspend.app.core.settings.DevOptionsStore> { get<AppPreferences>() }
    single { com.qualityspend.app.core.welcome.WelcomeRequests() }
    single<PushTokenRegistrar> { PushTokenRegistrarImpl(get(), get(), get()) }
    single {
        val context = androidContext()
        PushTokenSync(get(), FirebasePushTokenSource.create(context), get(AppScope), clearNotifications = { com.qualityspend.app.core.push.PushNotifier.clearAll(context) })
    }
    single { com.qualityspend.app.core.push.NotificationOpens() }
    single<com.qualityspend.app.core.push.CategoryMuter> {
        val api = get<com.qualityspend.shared.api.QualitySpendApi>()
        com.qualityspend.app.core.push.CategoryMuter { id, month, muted -> api.setCategoryMuted(id, month, muted) }
    }
    single { SessionController(get(), get(), get(AppScope), get()) }
    single<SignOutThisDevice> { get<SessionController>() }
    single<DeleteAccount> { get<SessionController>() }
    single { PlaidLinkController(get(), get(AppScope), appOpen = get<AppLockController>().open) }
    single { FamilyJoinRequests() }
    // Public bank logos: no auth header; resolved against the API base the connections came from (read off the main thread).
    single { BankLogoLoader.create(androidContext(), baseUrl = { get<ApiConfig>().baseUrl }) }

    // Both read DataStore once, the first time the API client is built (after sign-in, off the
    // first frame). The device id must be stable before any request goes out, hence blocking.
    single {
        val prefs = get<AppPreferences>()
        DeviceInfo(
            id = runBlocking { prefs.deviceId() },
            name = DeviceNames.current(androidContext()),
            platform = DevicePlatform.Android,
        )
    }
    single {
        // Only builds with dev sign-in (where it's set) honor it: the cloud build, installed over a debug one,
        // must not inherit a 10.0.2.2 override.
        val override = if (BuildConfig.DEV_AUTH_ENABLED) runBlocking { get<AppPreferences>().baseUrlOverride() } else null
        ApiConfig(baseUrl = override ?: BuildConfig.API_BASE_URL, clientVersion = BuildConfig.VERSION_NAME)
    }
}

/** One line per screen ViewModel. Parameters come from Koin; nav args via `SavedStateHandle`. */
val viewModelsModule = module {
    viewModelOf(::AppShellViewModel)
    viewModelOf(::SignInViewModel)
    viewModelOf(::AccountsViewModel)
    viewModelOf(::NotificationsViewModel)
    viewModelOf(::OverviewViewModel)
    viewModelOf(::YearInReviewViewModel)
    viewModelOf(::UpcomingViewModel)
    viewModelOf(::TransactionsViewModel)
    viewModelOf(::TransactionDetailViewModel)
    viewModelOf(::SplitViewModel)
    viewModel { BudgetsViewModel(get(), get(), get(), get(), get(), get(), get<AppPreferences>()) }
    viewModelOf(::CategoryTransactionsViewModel)
    // Overview passes parametersOf(false): its Saving card comes with /v1/overview, so goals load on a sheet's open.
    viewModel { p -> GoalsViewModel(get(), get(), get(), get(), loadOnStart = p.getOrNull<Boolean>() ?: true) }
    viewModelOf(::BillsViewModel)
    viewModelOf(::BudgetEditViewModel)
    viewModelOf(::RulesViewModel)
    viewModelOf(::ManageCategoriesViewModel)
    viewModelOf(::NewCategoryViewModel)
    viewModel { FamilyViewModel(get(), get()) }
    viewModelOf(::JoinFamilyViewModel)
    viewModel { com.qualityspend.app.feature.welcome.WelcomeViewModel(get(), get(), get(), get()) }
    viewModel { com.qualityspend.app.feature.devoptions.DevOptionsViewModel(get(), get(), get()) }
    viewModel { RetirementViewModel(get(), get(), get(), get(), get()) }
    viewModel { AddRetirementPersonViewModel(get(), get(), get()) }
}
