package com.qualityspend.app.feature.accounts

import com.qualityspend.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.qualityspend.app.ui.designsystem.components.rememberTalkBackFocus
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.AccountBalanceDisplay
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.PeekButton
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.PeekFade
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion

/** "Accounts in QualitySpend": a summary, one balance row per active account, and the Manage button. */
@Composable
internal fun AccountsInQualitySpendCard(
    state: AccountsUiState,
    onManage: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onOpenAccount: ((String) -> Unit)? = null,
    /** Hide balances: a row's Eye (peek that row, or mask it again). */
    onTogglePeek: (String) -> Unit = {},
    /** Open or close an account group (by its key). */
    onToggleGroup: (String) -> Unit = {},
    /** Which rows [onOpenAccount] opens (a family member: 529 rows only); the others get no chevron. */
    canOpen: (String) -> Boolean = { true },
    /** A balance alert's account (one-shot): its row scrolls into view and takes TalkBack focus, then [onRevealed]. */
    revealAccountId: String? = null,
    onRevealed: () -> Unit = {},
) {
    val c = QsTheme.colors
    val focus = rememberTalkBackFocus()
    val reveal = remember { BringIntoViewRequester() }
    QsCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.accounts_in_app), style = QsTheme.type.cardTitle, color = c.ink, modifier = Modifier.semantics { heading() })
                Text(state.activeAccountsSummary, style = QsTheme.type.label, color = c.ink)
            }
            val groups = state.accountGroups
            val row = @Composable { a: Hideable<AccountBalanceDisplay> ->
                val id = a.value.id
                val target = id == revealAccountId
                AccountBalanceRow(
                    a, onClick = onOpenAccount?.takeIf { canOpen(id) }?.let { open -> { open(id) } }, onTogglePeek = { onTogglePeek(id) },
                    // The focus target goes before the row's own click and semantics.
                    modifier = if (target) Modifier.bringIntoViewRequester(reveal).then(focus.target(id)) else Modifier,
                )
                if (target) {
                    LaunchedEffect(id) {
                        reveal.bringIntoView()
                        focus.moveTo(id)
                        onRevealed()
                    }
                }
            }
            if (groups != null) {
                // Cards and loans, checking and savings, …: each heading opens or closes its rows in place. The rows keep
                // the card's full width (an inset would cut "set aside" and long names short).
                Column {
                    groups.forEach { g ->
                        QsDivider()
                        ExpandableNavigationRow(
                            title = g.title,
                            expanded = g.expanded,
                            onToggle = { onToggleGroup(g.key) },
                            trailing = g.countText,
                            contentPadding = PaddingValues(start = 0.dp, end = 4.dp),
                            groupHeading = true,
                        ) {
                            // A line above each header and between rows; none between a header and its first row.
                            g.rows.forEachIndexed { i, a ->
                                if (i > 0) QsDivider()
                                row(a)
                            }
                        }
                    }
                    QsDivider()
                }
            } else if (state.activeAccounts.isNotEmpty()) {
                Column {
                    state.activeAccounts.forEach { a ->
                        QsDivider()
                        row(a)
                    }
                    QsDivider()
                }
            }
            // Null for a family member: the owner picks which accounts show.
            if (onManage != null) {
                QsSecondaryButton(
                    stringResource(R.string.accounts_manage), onManage, Modifier.fillMaxWidth(), accessibilityLabel = state.manageAccountsLabel,
                )
            }
        }
    }
}

/** Without Hide balances (always real, no Eye). */
@Composable
internal fun AccountBalanceRow(model: AccountBalanceDisplay, onClick: (() -> Unit)? = null) =
    AccountBalanceRow(Hideable(model, hidden = false, peekable = false), onClick, onTogglePeek = {})

/**
 * One active account: name and balance, a credit-used bar for cards with a limit, then type and what's
 * available. Every row is the same height at every text size: an invisible stand-in with all the lines
 * (as a card has) sets the height, the visible lines are centred on it, and each line is a single line.
 *
 * Hide balances: the amounts are "$••••" (the mapper never built the real ones) and the row's one peek control is the
 * Eye before the chevron; a tap anywhere else still opens the account's settings. TalkBack hears one stop with a
 * "Show balance" / "Hide balance" custom action, and the real sentence once (polite live region) on a peek.
 */
@Composable
internal fun AccountBalanceRow(item: Hideable<AccountBalanceDisplay>, onClick: (() -> Unit)?, onTogglePeek: () -> Unit, modifier: Modifier = Modifier) {
    val model = item.value
    val peeked = item.peekable && !item.hidden
    val peekActionLabel = stringResource(if (item.hidden) R.string.peek_show_balance else R.string.peek_hide_balance)
    val c = QsTheme.colors
    // Large text, and every row while Hide balances is on (the Eye takes 48dp, and a peek's real amounts are wider):
    // the amount goes under the title and each line gets the full width, so masking or peeking never changes the layout.
    val stacked = isLargeFontScale() || item.peekable
    // Stacked lines may wrap to a second line instead of clipping (the title, what's available, set aside).
    val lines = if (stacked) 2 else 1
    val amountStyle = QsTheme.type.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TabularNumbers)
    val one = @Composable { text: String, style: TextStyle, color: Color, m: Modifier ->
        Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m)
    }
    val wrap = @Composable { text: String, style: TextStyle, color: Color, m: Modifier ->
        Text(text, style = style, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = m)
    }
    val detailColor = if (model.overLimit || model.freeOver) c.warning else c.muted
    val goals = model.setAsideText != null
    // "Credit card · Not in Overview" when the account isn't counted there.
    val typeLine = if (model.notInOverview) stringResource(R.string.accounts_not_in_overview, model.typeLabel) else model.typeLabel
    val settingsLabel = stringResource(R.string.accounts_account_settings)
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = settingsLabel, onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                contentDescription = model.accessibilityLabel
                if (onClick != null) {
                    role = Role.Button
                    onClick(label = settingsLabel) { onClick(); true }
                }
                // The Eye is cleared from the tree with the rest; TalkBack gets the same toggle here.
                if (item.peekable) customActions = listOf(CustomAccessibilityAction(peekActionLabel) { onTogglePeek(); true })
                if (peeked) liveRegion = LiveRegionMode.Polite
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Height stand-in: the tallest row (title, amount, bar, type, detail).
            Column(Modifier.alpha(0f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stacked) {
                    one("A", QsTheme.type.bodyMedium, c.ink, Modifier)
                    one("A", amountStyle, c.ink, Modifier)
                    Box(Modifier.height(6.dp))
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                } else {
                    Row { one("A", QsTheme.type.bodyMedium, c.ink, Modifier); one("A", amountStyle, c.ink, Modifier) }
                    Box(Modifier.height(6.dp))
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                }
                // A row with money set aside is one line taller (the set-aside line): rows may differ by that line.
                if (goals) one("A", QsTheme.type.captionMedium, c.ink, Modifier)
            }
            // A peek crossfades (150 ms; at once with reduced motion), keyed on masked vs real only.
            PeekFade(item) { model ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val amount = model.balanceText ?: stringResource(R.string.accounts_no_balance)
                val amountColor = if (model.balanceText == null) c.muted else c.ink
                val title = @Composable { m: Modifier -> wrap(model.title, QsTheme.type.bodyMedium, c.ink, m) }
                if (stacked) {
                    title(Modifier)
                    one(amount, amountStyle, amountColor, Modifier)
                } else {
                    // 16dp: an ellipsized name stays clear of the amount.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        title(Modifier.weight(1f))
                        one(amount, amountStyle, amountColor, Modifier)
                    }
                }
                model.creditUsed?.let { used ->
                    BudgetProgressBar(
                        progress = used, over = model.overLimit, label = stringResource(R.string.accounts_credit_used, model.title),
                        stateDescription = model.detailText ?: "",
                    )
                }
                // Free to spend below $0: warning icon + words, never color alone (like OverByText).
                val detail = @Composable { text: String ->
                    if (model.freeOver) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(14.dp))
                            wrap(text, QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), c.warning, Modifier)
                        }
                    } else {
                        wrap(text, QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), detailColor, Modifier)
                    }
                }
                // Savings goals: the piggy bank in accent marks it; the words stay ink (accent text reads as a link).
                val setAside = @Composable { text: String, m: Modifier ->
                    Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Sized in sp, so it grows with the words at large text.
                        Icon(FeatureIcons.Savings, contentDescription = null, tint = c.accent, modifier = Modifier.size(with(LocalDensity.current) { 16.sp.toDp() }))
                        wrap(text, QsTheme.type.captionMedium.copy(fontFeatureSettings = TabularNumbers), c.ink, Modifier)
                    }
                }
                val setAsideText = model.setAsideText
                when {
                    // Goals: the type line on its own, then "$20.00 set aside" with what's free to spend on the right.
                    setAsideText != null -> {
                        one(typeLine, QsTheme.type.caption, c.muted, Modifier)
                        if (stacked) {
                            setAside(setAsideText, Modifier)
                            model.detailText?.let { detail(it) }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                setAside(setAsideText, Modifier.weight(1f))
                                model.detailText?.let { detail(it) }
                            }
                        }
                    }
                    stacked -> {
                        one(typeLine, QsTheme.type.caption, c.muted, Modifier)
                        model.detailText?.let { detail(it) }
                    }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        one(typeLine, QsTheme.type.caption, c.muted, Modifier.weight(1f))
                        model.detailText?.let { detail(it) }
                    }
                }
            }
            }
        }
        // The Eye's 48dp box already pads its icon, so it sits right against the chevron (no gap): the text keeps 8dp more.
        if (item.peekable || onClick != null) Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.peekable) {
                PeekButton(
                    hidden = item.hidden,
                    label = stringResource(if (item.hidden) R.string.peek_show_balance_for else R.string.peek_hide_balance_for, model.title),
                    onClick = onTogglePeek,
                )
            }
            if (onClick != null) Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        }
    }
}
