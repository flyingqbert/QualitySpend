package com.qualityspend.app.feature.devoptions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.R
import com.qualityspend.app.core.welcome.WelcomeRequests
import com.qualityspend.app.feature.bills.BillsGuide
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.DevOptionsUnlock
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** Stateful entry point: the walkthrough replays, the debug reset sheet, and back to Accounts when switched off. */
@Composable
fun DevOptionsRoute(
    onBack: () -> Unit,
    vm: DevOptionsViewModel = koinViewModel(),
    welcome: WelcomeRequests = koinInject(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(DevOptionsAction.MessageShown) })
    LaunchedEffect(state.closed) {
        if (state.closed) {
            vm.onAction(DevOptionsAction.ClosedHandled)
            onBack()
        }
    }
    DevOptionsScreen(state, vm::onAction, onBack, onShowWelcome = welcome::replay, debugBuild = BuildConfig.DEV_AUTH_ENABLED)
    // Opened over this screen as a new person sees it; closing it marks nothing seen.
    if (state.billsGuide) BillsGuide(onClose = { vm.onAction(DevOptionsAction.CloseBillsGuide) })
    state.devReset?.let { DevResetSheet(it, vm::onAction) }
}

/**
 * Accounts › Developer options (design/onboarding/plan.md §9): Show Getting started, Show How to use Bills; on debug
 * builds the reset tool; on production builds the Show developer options switch. Stateless for previews and Paparazzi.
 */
@Composable
fun DevOptionsScreen(
    state: DevOptionsUiState,
    onAction: (DevOptionsAction) -> Unit,
    onBack: () -> Unit,
    onShowWelcome: () -> Unit,
    debugBuild: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.dev_options_title), onBack = onBack, backLabel = stringResource(R.string.common_back))
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SectionHeader(stringResource(R.string.dev_options_walkthroughs))
            QsListCard {
                NavigationRow(stringResource(R.string.dev_options_show_welcome), onShowWelcome, icon = QsIcons.Info)
                QsDivider()
                NavigationRow(stringResource(R.string.dev_options_show_bills), { onAction(DevOptionsAction.ShowBillsGuide) }, icon = QsIcons.Note)
            }
            HelperText(stringResource(R.string.dev_options_walkthroughs_helper))
            if (debugBuild) DevToolsSection(onOpen = { onAction(DevOptionsAction.OpenDevReset) })
            if (DevOptionsUnlock.showsSwitch(debugBuild)) {
                QsListCard(Modifier.padding(top = 12.dp)) {
                    QsLabeledSwitch(
                        label = stringResource(R.string.dev_options_show_switch),
                        checked = state.optedIn,
                        onCheckedChange = { onAction(DevOptionsAction.SetShown(it)) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun DevOptionsPreview() {
    QualitySpendTheme { DevOptionsScreen(DevOptionsUiState(optedIn = true), {}, {}, {}, debugBuild = false) }
}
