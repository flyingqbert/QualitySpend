package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
 */
@Composable
fun SyncRefreshBox(
    syncing: Boolean,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    val c = QsTheme.colors
    PullToRefreshBox(
        isRefreshing = syncing,
        onRefresh = onSync,
        modifier = modifier.semantics {
            customActions = listOf(CustomAccessibilityAction("Sync now") { onSync(); true })
        },
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = syncing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = c.surface,
                color = c.accent,
            )
        },
        content = content,
    )
}
