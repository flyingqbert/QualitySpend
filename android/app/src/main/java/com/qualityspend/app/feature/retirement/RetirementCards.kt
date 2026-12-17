package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.AmountsPeekButton
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.PeekFade
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.shared.display.RetirementBalanceCaption
import com.qualityspend.app.ui.designsystem.components.PersonSwatch
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

/**
 * One person: header (name, age, the Eye, Settings), Balance today (opens its editor), timeline, at withdrawals and where
 * it comes from. Hide balances: the card is one peek group; its Eye sits left of Settings in the 48dp header.
 */
@Composable
internal fun PersonCard(item: Hideable<PersonCardModel>, onAction: (RetirementAction) -> Unit, onPeek: () -> Unit = {}) {
    QsCard(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        PeekFade(item) { m -> PersonCardContent(m, item, onAction, onPeek) }
    }
}

@Composable
private fun PersonCardContent(m: PersonCardModel, item: Hideable<PersonCardModel>, onAction: (RetirementAction) -> Unit, onPeek: () -> Unit) {
    val c = QsTheme.colors
    val color = c.person(m.slot)
    val card = m.card
    val large = isLargeFontScale()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).semantics(mergeDescendants = true) { heading() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PersonSwatch(m.slot)
                Text(card.name, style = QsTheme.type.monthTitle, color = c.ink)
                Text(card.age, style = QsTheme.type.body, color = c.muted)
            }
            Row(Modifier.offset(x = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                AmountsPeekButton(item, onPeek)
                QsIconButton(
                    QsIcons.Settings,
                    contentDescription = stringResource(R.string.retirement_settings_description, card.name),
                    onClick = { onAction(RetirementAction.OpenSettings(m.id)) },
                    tint = c.ink,
                )
            }
        }
        // Only the balance is editable from the card: the amount + chevron opens the balance sheet in one tap.
        val balanceLabel = stringResource(R.string.retirement_balance_today)
        val balanceRow = Modifier
            .fillMaxWidth()
            .offset(x = (-8).dp)
            .clip(QsTheme.shapes.control)
            .clickable(role = Role.Button) { onAction(RetirementAction.OpenBalance(m.id)) }
            .semantics(mergeDescendants = true) { contentDescription = card.balanceDescription }
            .heightIn(min = 48.dp)
            .padding(start = 8.dp, end = 0.dp)
        if (large) {
            Column(balanceRow.padding(vertical = 4.dp)) {
                Text(balanceLabel, style = QsTheme.type.small, color = c.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MoneyText(card.balance, style = QsTheme.type.amount.copy(fontSize = 17.sp))
                    Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
                m.caption?.let { BalanceCaption(it) }
            }
        } else {
            Column(balanceRow.padding(vertical = if (m.caption != null) 4.dp else 0.dp), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(balanceLabel, style = QsTheme.type.small, color = c.muted, modifier = Modifier.weight(1f))
                    MoneyText(card.balance, style = QsTheme.type.amount.copy(fontSize = 17.sp))
                    Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
                m.caption?.let { BalanceCaption(it) }
            }
        }
        RetirementTimeline(
            m.lane, m.slot, stringResource(R.string.retirement_now), card.withdrawalLabel, card.endLabel, card.timelineDescription,
            Modifier.padding(top = 4.dp),
        )
        Text(card.phaseCaption, style = QsTheme.type.caption.copy(fontSize = 12.sp), color = c.muted, modifier = Modifier.padding(top = 2.dp))
        AtRow(card.atWithdrawalLabel, null, card.atWithdrawal, card.atWithdrawalSpoken, Modifier.padding(top = 8.dp))
        RetirementPartsBar(card.parts, color, Modifier.padding(top = 8.dp))
        RetirementPartsLegend(card.parts, color, stringResource(R.string.retirement_where_from), Modifier.padding(top = 8.dp))
    }
}

/**
 * Under Balance today when it syncs (plan §3.1): "Synced 3 hours ago · 2 accounts" muted, or "Fidelity needs re-auth"
 * as the warning status line (icon + words). No amounts, so Hide balances never masks it; part of the row's one stop.
 */
@Composable
private fun BalanceCaption(caption: RetirementBalanceCaption) {
    if (caption.isReauth) {
        ConnectionStatusText(ConnectionState.NeedsReauth, Modifier.padding(top = 2.dp), compact = true, label = caption.text)
    } else {
        Text(caption.text, style = QsTheme.type.caption.copy(fontSize = 12.sp), color = QsTheme.colors.muted, modifier = Modifier.padding(top = 2.dp))
    }
}

/** "At withdrawals, Sep 2039   $2,387,672" (wraps at large text). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AtRow(label: String, sub: String?, amount: String, spoken: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    // [spoken] comes from shared ("…, hidden" while masked): TalkBack never reads the bullets.
    FlowRow(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = spoken
        },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        // A gap before the amount when both fit on one line (a masked "$••••" is short).
        Column(Modifier.padding(end = 8.dp)) {
            Text(label, style = QsTheme.type.small, color = c.ink)
            if (sub != null) Text(sub, style = QsTheme.type.caption.copy(fontSize = 12.sp), color = c.muted)
        }
        MoneyText(amount, style = QsTheme.type.amount.copy(fontSize = 16.sp))
    }
}

// ---- Together (2 people) ----

/** Read-only household totals (two people). Hide balances: one peek group, its Eye trailing on the title row. */
@Composable
internal fun TogetherCard(item: Hideable<TogetherModel>, onPeek: () -> Unit = {}) {
    val c = QsTheme.colors
    QsCard(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = if (item.peekable) 4.dp else 16.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.retirement_together),
                style = QsTheme.type.cardTitle.copy(fontSize = 15.sp),
                color = c.muted,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            AmountsPeekButton(item, onPeek, Modifier.offset(x = 12.dp))
        }
        PeekFade(item) { m -> TogetherContent(m) }
    }
}

@Composable
private fun TogetherContent(m: TogetherModel) {
    val c = QsTheme.colors
    val t = m.together
    Column(Modifier.fillMaxWidth()) {
        AtRow(stringResource(R.string.retirement_balance_today), null, t.balanceToday, t.balanceTodaySpoken, Modifier.padding(top = 8.dp))
        AtRow(stringResource(R.string.retirement_sum_at_starts), t.starts, t.sumAtStarts, t.sumAtStartsSpoken, Modifier.padding(top = 8.dp))
        RetirementPartsBar(t.parts, c.muted, Modifier.padding(top = 8.dp))
        RetirementPartsLegend(t.parts, c.muted, stringResource(R.string.retirement_where_from_together), Modifier.padding(top = 8.dp))
    }
}
