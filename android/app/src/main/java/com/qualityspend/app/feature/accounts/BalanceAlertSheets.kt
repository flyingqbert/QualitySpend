package com.qualityspend.app.feature.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BalanceAlertOffNote
import com.qualityspend.shared.display.BalanceAlertSheetItem

/**
 * The account settings sheet's balance alert (design/balance-alerts/custom-amounts.md §3): the Near-limit / Low balance
 * switch (one TalkBack stop; on saves the pre-fill, and its description carries Paused), and while it's on the amount
 * field (saves on keyboard Done, blur and the sheet closing; no Save button), the viewer's off-for-you note and the help
 * lines; or a card's no-limit helper line.
 */
@Composable
internal fun BalanceAlertItem(item: BalanceAlertSheetItem, onAction: (AccountsAction) -> Unit) {
    when (item) {
        is BalanceAlertSheetItem.Control -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The switch just turned on (not: the sheet opened with it on): the new field is announced (§7).
            val wasOn = remember { booleanArrayOf(item.on) }
            val justTurnedOn = item.on && !wasOn[0]
            SideEffect { wasOn[0] = item.on }
            QsListCard {
                QsLabeledSwitch(
                    label = item.title,
                    checked = item.on,
                    onCheckedChange = { onAction(AccountsAction.SetBalanceAlert(it)) },
                    description = item.description,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            if (item.on) AmountField(item, announceFirst = justTurnedOn, onAction)
            item.offNote?.let { OffNote(it, onAction) }
            if (item.help.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { item.help.forEach { HelperText(it) } }
            }
        }
        is BalanceAlertSheetItem.Helper -> HelperText(item.text)
    }
}

/**
 * "Credit left at or below [$ 500]" / "Balance below [$ 500]". Never auto-focused (the default is usually right). Turned
 * on in this sheet, it's announced politely once (focus stays on the switch); a Paused amount keeps a plain border (the
 * switch says why).
 */
@Composable
private fun AmountField(item: BalanceAlertSheetItem.Control, announceFirst: Boolean, onAction: (AccountsAction) -> Unit) {
    // Announced when it appears from the switch, until it's focused.
    var announce by remember { mutableStateOf(announceFirst) }
    var focused by remember { mutableStateOf(false) }
    QsTextField(
        value = item.fieldText,
        onValueChange = { onAction(AccountsAction.EditAlertAmount(it)) },
        label = item.fieldLabel,
        placeholder = item.placeholder,
        prefix = "$",
        numeric = true,
        error = item.fieldError,
        onImeAction = { onAction(AccountsAction.SaveAlertAmount) },
        // Blur saves too (tapping anywhere else).
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (focused && !it.hasFocus) onAction(AccountsAction.SaveAlertAmount)
                if (it.hasFocus) announce = false
                focused = it.hasFocus
            }
            .then(if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
    )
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
