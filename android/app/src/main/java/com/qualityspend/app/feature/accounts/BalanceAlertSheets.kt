package com.qualityspend.app.feature.accounts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.OptionRow
import com.qualityspend.app.ui.designsystem.components.PickerRowMinHeight
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BalanceAlertList
import com.qualityspend.shared.display.BalanceAlertOffNote
import com.qualityspend.shared.display.BalanceAlertSheetItem

/**
 * The account settings sheet's balance alert (design/balance-alerts/plan.md §3.1): the Near-limit / Low balance row (one
 * TalkBack stop, "Change"; at 1.5× its value goes under the subtitle), or a card's no-limit helper line.
 */
@Composable
internal fun BalanceAlertItem(item: BalanceAlertSheetItem, onAction: (AccountsAction) -> Unit) {
    when (item) {
        is BalanceAlertSheetItem.Row -> QsListCard {
            NavigationRow(
                title = item.title,
                onClick = { onAction(AccountsAction.OpenBalanceAlert) },
                subtitle = item.subtitle,
                trailing = item.trailing,
                stackTrailing = true,
                onClickLabel = item.actionLabel,
                modifier = Modifier.semantics { contentDescription = item.accessibilityLabel },
            )
        }
        is BalanceAlertSheetItem.Helper -> HelperText(item.text)
    }
}

/**
 * A balance alert's level list, swapped in for the account sheet's content (§3.2; no second sheet): back returns to the
 * sheet, a tap saves and goes back (no Done). The "off for you" note sits above the options and scrolls with them; the
 * selected level is scrolled into view when the list opens. [initialScroll]: a fixed start (snapshots), which skips that.
 */
@Composable
internal fun <T> BalanceAlertListSheet(
    list: BalanceAlertList<T>,
    onPick: (T?) -> Unit,
    onAction: (AccountsAction) -> Unit,
    asSheet: Boolean = true,
    snackbar: SnackbarHostState? = null,
    initialScroll: Int? = null,
) {
    val back = { onAction(AccountsAction.CloseBalanceAlert) }
    FeatureSheet(
        title = list.title,
        subtitle = list.subtitle,
        onDismiss = { onAction(AccountsAction.CloseAccountSettings) },
        asSheet = asSheet,
        snackbar = snackbar,
        onBack = back,
        backLabel = list.backLabel,
    ) {
        // System and gesture Back return to the account's sheet, like the back button.
        BackHandler(onBack = back)
        val scroll = if (initialScroll != null) remember { ScrollState(initialScroll) } else rememberScrollState()
        val selected = remember { BringIntoViewRequester() }
        Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            list.offNote?.let { OffNote(it, onAction) }
            QsListCard(list.options, Modifier.selectableGroup()) { option ->
                OptionRow(
                    option.name,
                    selected = option.selected,
                    onClick = { onPick(option.id) },
                    modifier = Modifier.heightIn(min = PickerRowMinHeight).then(
                        if (option.selected) Modifier.bringIntoViewRequester(selected) else Modifier,
                    ),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                list.help.forEach { HelperText(it) }
            }
        }
        if (initialScroll == null) LaunchedEffect(Unit) { selected.bringIntoView() }
    }
}

/** "Low balance alerts are off for you." + Turn on: inline at 1×, Turn on under the text at 1.5×. */
@Composable
private fun OffNote(note: BalanceAlertOffNote, onAction: (AccountsAction) -> Unit) {
    val c = QsTheme.colors
    val turnOn = @Composable { QsTextButton(note.actionLabel, { onAction(AccountsAction.TurnOnBalanceAlerts(note.switch)) }) }
    QsCard(contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        if (isLargeFontScale()) {
            Column(Modifier.padding(top = 8.dp)) {
                Text(note.text, style = QsTheme.type.body, color = c.ink, modifier = Modifier.padding(end = 12.dp))
                turnOn()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(note.text, style = QsTheme.type.body, color = c.ink, modifier = Modifier.weight(1f))
                turnOn()
            }
        }
    }
}
