package com.qualityspend.app.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.app.core.applock.RegisterAppLockContent
import com.qualityspend.app.core.applock.SignInShown
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.core.auth.AuthState
import com.qualityspend.app.core.auth.SessionController
import com.qualityspend.app.core.family.FamilyJoinRequests
import com.qualityspend.app.core.family.rememberQrScanner
import com.qualityspend.app.core.push.NotificationOpens
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.family.JoinFamilyAction
import com.qualityspend.app.feature.family.JoinFamilySheet
import com.qualityspend.app.feature.family.JoinFamilyViewModel
import com.qualityspend.app.feature.signin.SignInRoute
import com.qualityspend.app.feature.welcome.WelcomeHost
import com.qualityspend.app.feature.welcome.WelcomeViewModel
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.shared.display.ShellSheet
import com.qualityspend.app.ui.designsystem.components.BottomBarItem
import com.qualityspend.app.ui.designsystem.components.QsBottomBar
import com.qualityspend.app.ui.designsystem.components.QsSnackbarHost
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** One snackbar host for the whole app; screens show messages with `LocalSnackbarHostState.current`. */
val LocalSnackbarHostState = staticCompositionLocalOf { SnackbarHostState() }

/**
 * The sign-in gate: Sign in when signed out, the tabbed app when signed in. With App lock on, the tabbed app isn't built
 * until the first unlock; after that it stays, hidden (`AppLockWindows`), while locked.
 */
@Composable
fun AppRoot(auth: AuthManager = koinInject(), session: SessionController = koinInject(), lock: AppLockController = koinInject()) {
    RegisterAppLockContent()
    val state by auth.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
        when (val s = state) {
            AuthState.Unknown -> Ground()
            is AuthState.SignedOut -> {
                SignInRoute(signedOutMessage = s.message)
                SignInShown()
            }
            is AuthState.SignedIn -> {
                LaunchedEffect(Unit) { session.onSignedIn() }
                val open by lock.open.collectAsStateWithLifecycle()
                var opened by remember { mutableStateOf(false) }
                LaunchedEffect(open) { if (open) opened = true }
                if (open || opened) MainScaffold(snackbar, lock) else Ground()
            }
        }
    }
}

@Composable
private fun Ground() = Box(Modifier.fillMaxSize().background(QsTheme.colors.ground))

@Composable
private fun MainScaffold(
    snackbar: SnackbarHostState,
    lock: AppLockController,
    shell: AppShellViewModel = koinViewModel(),
    join: JoinFamilyViewModel = koinViewModel(),
    joinRequests: FamilyJoinRequests = koinInject(),
    notificationOpens: NotificationOpens = koinInject(),
    welcome: WelcomeViewModel = koinViewModel(),
    plaid: PlaidLinkController = koinInject(),
) {
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val backStack by navController.currentBackStack.collectAsStateWithLifecycle()
    val reviewCount by shell.needsReviewCount.collectAsStateWithLifecycle()
    val reauthCount by shell.needsReauthCount.collectAsStateWithLifecycle()

    // Joining or leaving a family swaps the whole data set: start over on Overview and reload the shell's badges.
    val onDataSwapped: () -> Unit = {
        navController.resetToOverview()
        shell.refresh()
    }

    val destination = entry?.destination
    val showBottomBar = destination != null && routesWithoutBottomBar.none { destination.hasRoute(it) }
    // The selected tab is the nearest tab in the back stack, so pushed screens (e.g. a transaction
    // opened from Overview) keep their tab highlighted.
    val selectedTab = backStack.asReversed().firstNotNullOfOrNull { e ->
        TopLevelDestination.entries.firstOrNull { e.destination.hasRoute(it.routeClass) }
    } ?: TopLevelDestination.Overview

    Scaffold(
        containerColor = QsTheme.colors.ground,
        contentColor = QsTheme.colors.ink,
        // Top bars handle the status bar themselves; the tab bar handles the navigation bar.
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        snackbarHost = { QsSnackbarHost(snackbar) },
        bottomBar = {
            if (showBottomBar) {
                QsBottomBar(
                    items = TopLevelDestination.entries.map { tab ->
                        when (tab) {
                            TopLevelDestination.Transactions -> BottomBarItem(tab.label, tab.icon, reviewCount, "$reviewCount need review")
                            TopLevelDestination.Accounts -> BottomBarItem(
                                tab.label, tab.icon,
                                attention = reauthCount > 0,
                                attentionDescription = if (reauthCount == 1) "1 needs attention" else "$reauthCount need attention",
                            )
                            else -> BottomBarItem(tab.label, tab.icon)
                        }
                    },
                    selectedIndex = selectedTab.ordinal,
                    onSelect = { i -> navController.navigateToTab(TopLevelDestination.entries[i].route) },
                )
            }
        },
    ) { padding ->
        // consumeWindowInsets: screens' own navigationBarsPadding()/imePadding() must not add the
        // inset the Scaffold already applied (double gap above editors' action bars).
        AppNavHost(
            navController,
            Modifier.fillMaxSize().background(QsTheme.colors.ground).padding(padding).consumeWindowInsets(padding),
            onJoinFamily = { joinRequests.open() },
            onDataSwapped = onDataSwapped,
        )
    }
    val lockMessage by lock.message.collectAsStateWithLifecycle()
    MessageEffect(lockMessage, onShown = lock::messageShown)
    JoinFamilyHost(join, joinRequests, lock, onJoined = onDataSwapped)
    // A notification tap (here at sign-in too, if it arrived while the app was signed out).
    val openRoute by notificationOpens.pending.collectAsStateWithLifecycle()
    // Getting started waits for everything above it in the shell order (shared ShellSheetOrder), one sheet at a time.
    val joinState by join.state.collectAsStateWithLifecycle()
    val joinPending by joinRequests.pending.collectAsStateWithLifecycle()
    val plaidState by plaid.state.collectAsStateWithLifecycle()
    val fixing = plaidState.preparing is LinkTarget.Fix || plaidState.pending?.fixItemId != null
    val shellBusy = buildSet {
        if (openRoute != null) add(ShellSheet.NotificationRoute)
        if (fixing) add(ShellSheet.Reauth)
        if (joinState.open || joinPending != null) add(ShellSheet.JoinFamily)
    }
    WelcomeHost(welcome, busy = shellBusy, thisRun = shellBusy intersect setOf(ShellSheet.NotificationRoute, ShellSheet.Reauth))
    // Waits for the nav graph (the first back stack entry), which NavHost sets while the Scaffold lays out.
    val graphReady = entry != null
    LaunchedEffect(openRoute, graphReady) {
        if (graphReady) openRoute?.let {
            lock.awaitOpen()
            navController.openNotification(it)
            notificationOpens.consumed()
        }
    }
}

/**
 * The one Join a family sheet (from Family, Overview's no-bank card or an invite link). After a join the data set is
 * the family's: back to Overview, which reloads.
 */
@Composable
private fun JoinFamilyHost(join: JoinFamilyViewModel, requests: FamilyJoinRequests, lock: AppLockController, onJoined: () -> Unit) {
    val state by join.state.collectAsStateWithLifecycle()
    val pending by requests.pending.collectAsStateWithLifecycle()
    val scan = rememberQrScanner { join.onAction(JoinFamilyAction.Scanned(it)) }
    LaunchedEffect(pending) {
        pending?.let {
            lock.awaitOpen()
            join.onAction(JoinFamilyAction.Open(it.code))
            requests.consumed()
        }
    }
    MessageEffect(state.message, onShown = { join.onAction(JoinFamilyAction.MessageShown) })
    LaunchedEffect(state.joined) {
        if (state.joined) {
            onJoined()
            join.onAction(JoinFamilyAction.JoinHandled)
        }
    }
    if (state.open) JoinFamilySheet(state, join::onAction, onScan = scan)
}
