package com.qualityspend.app.ui.designsystem.components

import com.qualityspend.app.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.key
import androidx.compose.runtime.Stable
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers

@Immutable
data class BottomBarItem(
    val label: String,
    val icon: ImageVector,
    /** Badge count (Transactions: needs-review count). 0 hides the badge. */
    val badgeCount: Int = 0,
    /** Spoken with the badge: "6 need review". */
    val badgeDescription: String? = null,
    /** Warning dot (Accounts: a connection needs re-auth). Spoken as [attentionDescription]. */
    val attention: Boolean = false,
    val attentionDescription: String? = null,
)

/**
 * The tab bar from the wireframes: surface, top hairline, four items; the selected item gets the
 * accent-soft pill behind its icon, accent label at 600. Badge = accent pill with the count on the
 * icon's top-right, also announced ("Transactions, 6 need review, tab, selected").
 */
@Composable
fun QsBottomBar(
    items: List<BottomBarItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    Column(modifier.fillMaxWidth().background(c.surface)) {
        QsDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val color = if (selected) c.accent else c.muted
                val spoken = buildString {
                    append(item.label)
                    if (item.badgeCount > 0) append(", ").append(item.badgeDescription ?: "${item.badgeCount} new")
                    if (item.attention) append(", ").append(item.attentionDescription ?: "needs attention")
                }
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(QsTheme.shapes.control)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
                        .clearAndSetSemantics {
                            contentDescription = spoken
                            this.selected = selected
                            role = Role.Tab
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .size(width = 56.dp, height = 30.dp)
                                .clip(QsTheme.shapes.pill)
                                .background(if (selected) c.accentSoft else c.surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(item.icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                        }
                        if (item.attention && item.badgeCount == 0) {
                            // Warning dot with a surface ring; the tab's spoken label carries the meaning.
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-10).dp, y = 1.dp)
                                    .size(12.dp)
                                    .clip(QsTheme.shapes.pill)
                                    .background(c.surface)
                                    .padding(2.dp)
                                    .clip(QsTheme.shapes.pill)
                                    .background(c.warning),
                            )
                        }
                        if (item.badgeCount > 0) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-6).dp, y = (-2).dp)
                                    .heightIn(min = 18.dp)
                                    .widthIn(min = 18.dp)
                                    .clip(QsTheme.shapes.pill)
                                    .background(c.accent)
                                    .padding(horizontal = 5.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                                    style = QsTheme.type.captionStrong.copy(fontSize = 11.sp, lineHeight = 14.sp, fontFeatureSettings = TabularNumbers),
                                    color = c.onAccent,
                                )
                            }
                        }
                    }
                    Text(
                        item.label,
                        style = if (selected) QsTheme.type.captionStrong else QsTheme.type.captionMedium,
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * How far snackbars must sit above the tab bar so they don't cover a screen's pinned actions: each
 * [QsBottomActionBar] on screen reports its height here (the tallest wins; leaving the screen removes it).
 */
@Stable
class SnackbarClearance {
    private val bars = mutableStateMapOf<Any, Dp>()
    val height: Dp get() = bars.values.maxOrNull() ?: 0.dp
    fun set(owner: Any, height: Dp) { bars[owner] = height }
    fun remove(owner: Any) { bars.remove(owner) }

    private val snackbars = mutableStateMapOf<Any, Int>()

    /** How much of the screen's bottom the snackbar showing now covers (px, with its margins); 0 without one. Each host reports its own. */
    val covered: Int get() = snackbars.values.maxOrNull() ?: 0
    internal fun setCovered(host: Any, px: Int) { if (px > 0) snackbars[host] = px else snackbars.remove(host) }
}

val LocalSnackbarClearance = staticCompositionLocalOf { SnackbarClearance() }

/**
 * Snackbars in ink (inverse) with an accent-soft action, matching the palette. Swipe one sideways to dismiss it
 * (TalkBack: the "Dismiss" action); it sits above any pinned action bar ([LocalSnackbarClearance]).
 */
@Composable
fun QsSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val clearance = LocalSnackbarClearance.current
    DisposableEffect(clearance, state) { onDispose { clearance.setCovered(state, 0) } }
    Box(modifier.onSizeChanged { clearance.setCovered(state, if (state.currentSnackbarData != null) it.height else 0) }) {
        SnackbarHost(state, Modifier.padding(bottom = clearance.height)) { data -> QsSnackbar(data) }
    }
}

@Composable
private fun QsSnackbar(data: SnackbarData) = key(data) {
    SwipeToDismissBox(
        state = rememberSwipeToDismissBoxState(),
        backgroundContent = {},
        onDismiss = { data.dismiss() },
    ) {
        QsSnackbarContent(data.visuals.message, data.visuals.actionLabel, onAction = { data.performAction() }, onDismiss = { data.dismiss() })
    }
}

/** The snackbar's look, usable directly (previews / snapshots). [onDismiss]: TalkBack's "Dismiss" action. */
@Composable
fun QsSnackbarContent(message: String, actionLabel: String? = null, onAction: () -> Unit = {}, onDismiss: (() -> Unit)? = null) {
    val c = QsTheme.colors
    val dismissLabel = stringResource(R.string.ds_dismiss)
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics {
            if (onDismiss != null) customActions = listOf(CustomAccessibilityAction(dismissLabel) { onDismiss(); true })
        },
        shape = QsTheme.shapes.control,
        color = c.inverse,
        contentColor = c.onInverse,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message, style = QsTheme.type.small, color = c.onInverse, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
            val action = actionLabel
            if (action != null) {
                Surface(onClick = onAction, color = c.inverse, contentColor = c.accentSoft, shape = QsTheme.shapes.control) {
                    Text(action, style = QsTheme.type.labelStrong, modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp))
                }
            }
        }
    }
}
