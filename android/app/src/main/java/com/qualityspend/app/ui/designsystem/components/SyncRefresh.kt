package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Pull-to-refresh = "Sync now" (team brief). Wrap a screen's scrolling content; [onSync] should call
 * `ConnectionsRepository.syncAll()` (which pulls new bank transactions, then refreshes caches),
 * not just re-fetch the screen. [syncing] drives the spinner.
 *
 * Pull gestures aren't discoverable with TalkBack, so the container also exposes a
 * "Sync now" custom accessibility action.
 *
 * [enabled] false: no pull and no "Sync now" action (selecting on Transactions); the content keeps its state and scroll.
 */
@Composable
fun SyncRefreshBox(
    syncing: Boolean,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    val c = QsTheme.colors
    // PullToRefreshBox has no `enabled`; this is what it's made of.
    Box(
        modifier
            .semantics { if (enabled) customActions = listOf(CustomAccessibilityAction("Sync now") { onSync(); true }) }
            .pullToRefresh(isRefreshing = syncing, state = state, enabled = enabled, onRefresh = onSync),
    ) {
        content()
        PullToRefreshDefaults.Indicator(
            state = state,
            isRefreshing = syncing,
            modifier = Modifier.align(Alignment.TopCenter),
            containerColor = c.surface,
            color = c.accent,
        )
    }
}
