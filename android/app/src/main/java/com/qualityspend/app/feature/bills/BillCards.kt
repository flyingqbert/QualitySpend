package com.qualityspend.app.feature.bills

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BillIcon
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.icon
import com.qualityspend.shared.model.BillSuggestion

// Bills' cards: on the screen, and in the walkthrough's pictures.

/** Cards two across (one at large text). */
@Composable
internal fun <T> BillGrid(items: List<T>, item: @Composable RowScope.(T) -> Unit) {
    val perRow = if (isLargeFontScale()) 1 else 2
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { item(it) }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The card's icon, from its name (Electric, Phone, a card…); null for the rest. */
private fun iconFor(name: String): ImageVector? {
    val n = name.lowercase()
    return when {
        "electric" in n -> FeatureIcons.Bolt
        "gas" in n -> FeatureIcons.Flame
        "internet" in n -> FeatureIcons.Wifi
        "phone" in n -> FeatureIcons.Phone
        "trash" in n || "waste" in n -> QsIcons.Trash
        "water" in n || "sewer" in n -> FeatureIcons.Droplet
        "insurance" in n -> FeatureIcons.Shield
        "hoa" in n || "mortgage" in n -> FeatureIcons.Home
        "cable" in n || n.split(' ', '/', '-').any { it == "tv" } -> FeatureIcons.Tv
        "card" in n || "citi" in n || "sleepnumber" in n -> FeatureIcons.Card
        "loan" in n -> QsIcons.Bank
        else -> null
    }
}

private val BillIcon.vector: ImageVector
    get() = when (this) {
        BillIcon.Bolt -> FeatureIcons.Bolt
        BillIcon.Droplet -> FeatureIcons.Droplet
        BillIcon.Flame -> FeatureIcons.Flame
        BillIcon.Wifi -> FeatureIcons.Wifi
        BillIcon.Tv -> FeatureIcons.Tv
        BillIcon.Phone -> FeatureIcons.Phone
        BillIcon.Trash -> QsIcons.Trash
        BillIcon.Shield -> FeatureIcons.Shield
    }

@Composable
private fun CardName(name: String, icon: ImageVector?, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (icon != null) Icon(icon, contentDescription = null, tint = c.muted, modifier = Modifier.size(14.dp))
        Text(name, style = QsTheme.type.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A bill or withholding card: one TalkBack stop. [onOpen] null: a picture of one. */
@Composable
internal fun BillCardView(card: BillCardModel, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    val c = QsTheme.colors
    val openLabel = stringResource(R.string.bills_open, card.name)
    QsCard(
        modifier = modifier
            .heightIn(min = 76.dp)
            .clearAndSetSemantics {
                contentDescription = card.accessibilityText
                if (onOpen != null) {
                    role = Role.Button
                    onClick(openLabel) { onOpen(); true }
                }
            },
        onClick = onOpen,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CardName(card.name, iconFor(card.name))
            Text(
                card.amount,
                style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers),
                color = if (card.quiet) c.muted else c.ink,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(card.payee.orEmpty(), style = QsTheme.type.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (card.paid) Icon(QsIcons.CheckCircle, contentDescription = null, tint = c.ink, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * A suggested bill, dashed: Add, and × to hide it. Tall enough that the two 48dp targets never overlap. One TalkBack stop:
 * a double tap adds, and "Hide suggestion" is its custom action.
 */
@Composable
internal fun SuggestedBillCard(suggestion: BillSuggestion, onAdd: () -> Unit, onHide: () -> Unit, modifier: Modifier = Modifier) {
    val addLabel = stringResource(R.string.bills_add)
    val hideLabel = stringResource(R.string.bills_hide_suggestion_a11y)
    QsCard(
        dashed = true,
        contentPadding = PaddingValues(bottom = 8.dp),
        modifier = modifier.heightIn(min = 104.dp).clearAndSetSemantics {
            contentDescription = BillsText.suggestionSpoken(suggestion.name)
            role = Role.Button
            onClick(addLabel) { onAdd(); true }
            customActions = listOf(CustomAccessibilityAction(hideLabel) { onHide(); true })
        },
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            CardName(suggestion.name, suggestion.icon?.vector, Modifier.weight(1f))
            QsIconButton(QsIcons.Close, hideLabel, onHide, tint = QsTheme.colors.muted)
        }
        QsSecondaryButton(addLabel, onAdd, icon = QsIcons.Plus, size = QsButtonSize.Small, muted = true, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

/** "Balance before − Bills − Withholding = Left" (left below $0: warning color with its icon, never color alone). */
@Composable
internal fun MonthMath(balanceBefore: String, bills: String, withholding: String, left: String, leftNegative: Boolean = false) {
    val c = QsTheme.colors
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MathRow(stringResource(R.string.bills_balance_before), balanceBefore)
            MathRow(stringResource(R.string.bills_minus_bills), bills)
            MathRow(stringResource(R.string.bills_minus_withholding), withholding)
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.bills_left), style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                if (leftNegative) Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.padding(end = 4.dp).size(14.dp))
                Text(left, style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = if (leftNegative) c.warning else c.ink)
            }
        }
    }
}

@Composable
private fun MathRow(label: String, value: String) {
    val c = QsTheme.colors
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = QsTheme.type.small, color = c.muted, modifier = Modifier.weight(1f))
        Text(value, style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
    }
}
