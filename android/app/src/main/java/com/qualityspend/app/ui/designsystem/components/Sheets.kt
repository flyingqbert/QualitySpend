package com.qualityspend.app.ui.designsystem.components

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.core.applock.RegisterAppLockWindow
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Bottom sheet scaffold (category picker, label picker, "Fix connection" explainer, email sign-in).
 * Surface color, 16dp top corners, a hairline drag handle, a title row with a close button,
 * then [content]. Sheets save a navigation step: prefer them for pick-one / short forms.
 *
 * [footer] is pinned below the content (e.g. a primary "Save" button).
 * [onBack]: a sheet whose content swapped to a sub-list (the notifications sheet's time list) shows a back button before
 * the title, read as [backLabel]; it returns to the main content. Never a second sheet over this one.
 * [snackbar]: a host drawn over the sheet's bottom, for messages about what the sheet just did (a tick's "Roth IRA
 * ••0912 moved to Matt." with Undo); the app's host sits under the sheet's window and would be covered.
 * [headerAction]: a text button in the header's trailing slot **instead of ×** (a walkthrough's "Skip to alerts"); the
 * header then top-aligns, so a title that wraps at large text sits beside the one-line button. [closeLabel]: what
 * TalkBack says for × ("Close getting started").
 */
@Composable
fun QsBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    subtitle: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    /** Previews / Paparazzi: render the sheet's content inline (no window) from the same call. */
    inline: Boolean = false,
    snackbar: SnackbarHostState? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back",
    headerAction: (@Composable () -> Unit)? = null,
    closeLabel: String = "Close",
    content: @Composable ColumnScope.() -> Unit,
) {
    if (inline) {
        QsSheetContent(
            title = title, onClose = onDismiss, modifier = modifier, subtitle = subtitle, footer = footer, onBack = onBack, backLabel = backLabel,
            headerAction = headerAction, closeLabel = closeLabel, content = content,
        )
        return
    }
    val c = QsTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = sheetState,
        shape = QsTheme.shapes.sheet,
        containerColor = c.ground,
        contentColor = c.ink,
        scrimColor = c.scrim,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(Modifier.padding(top = 8.dp, bottom = 4.dp).size(width = 36.dp, height = 4.dp).clip(QsTheme.shapes.pill).background(c.hairline))
        },
    ) {
        RegisterAppLockWindow()
        if (snackbar == null) {
            QsSheetContent(
                title = title, onClose = onDismiss, subtitle = subtitle, footer = footer, onBack = onBack, backLabel = backLabel,
                headerAction = headerAction, closeLabel = closeLabel, content = content,
            )
        } else {
            Box {
                QsSheetContent(
                title = title, onClose = onDismiss, subtitle = subtitle, footer = footer, onBack = onBack, backLabel = backLabel,
                headerAction = headerAction, closeLabel = closeLabel, content = content,
            )
                // The screen's pinned bars are under the sheet: no clearance here.
                CompositionLocalProvider(LocalSnackbarClearance provides remember { SnackbarClearance() }) {
                    QsSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                }
            }
        }
    }
}

/**
 * The inside of [QsBottomSheet], usable on its own (Paparazzi can't render a ModalBottomSheet window,
 * so snapshot tests render this directly).
 */
@Composable
fun QsSheetContent(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back",
    headerAction: (@Composable () -> Unit)? = null,
    closeLabel: String = "Close",
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = QsTheme.colors
    Column(modifier.fillMaxWidth().clip(QsTheme.shapes.sheet).background(c.ground).navigationBarsPadding().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = if (onBack != null) 4.dp else 16.dp, end = 4.dp),
            verticalAlignment = if (headerAction != null) Alignment.Top else Alignment.CenterVertically,
        ) {
            if (onBack != null) QsIconButton(QsIcons.ChevronLeft, contentDescription = backLabel, onClick = onBack, tint = c.ink)
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(title, style = QsTheme.type.cardTitle.copy(fontSize = QsTheme.type.monthTitle.fontSize), color = c.ink, modifier = Modifier.semantics { heading() })
                if (subtitle != null) Text(subtitle, style = QsTheme.type.caption, color = c.muted)
            }
            if (headerAction != null) headerAction() else QsIconButton(QsIcons.Close, contentDescription = closeLabel, onClick = onClose, tint = c.muted)
        }
        // weight(fill = false): a tall body shrinks (and scrolls, if the caller made it scrollable)
        // instead of pushing the pinned footer off screen.
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
        if (footer != null) {
            QsDivider()
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = footer,
            )
        }
    }
}

/**
 * Pinned bottom action area (m-txn-detail "Mark reviewed" + "Next: 5 more to review"):
 * ground fill with a top hairline. Place at the bottom of the screen's Column.
 */
@Composable
fun QsBottomActionBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Snackbars sit above this bar instead of covering its button. Measured inside [modifier], so a caller's
    // navigationBarsPadding (which the snackbar host already clears) isn't counted twice.
    val clearance = LocalSnackbarClearance.current
    val density = LocalDensity.current
    val owner = remember { Any() }
    DisposableEffect(clearance) { onDispose { clearance.remove(owner) } }
    Column(
        modifier
            .onSizeChanged { with(density) { clearance.set(owner, it.height.toDp()) } }
            .fillMaxWidth()
            .background(QsTheme.colors.ground),
    ) {
        QsDivider()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}
