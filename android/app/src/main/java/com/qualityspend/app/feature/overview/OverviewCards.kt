package com.qualityspend.app.feature.overview

import androidx.compose.foundation.background
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import com.qualityspend.app.feature.common.PeekFade
import com.qualityspend.app.ui.designsystem.components.PeekButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.feature.goals.GoalRow
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.CountUpText
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.display.SpendingChartModel
import com.qualityspend.shared.display.SpentCardLink
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.app.ui.designsystem.components.ChartKeyItem
import com.qualityspend.app.ui.designsystem.components.LineMark
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.SpendingChart
import com.qualityspend.shared.display.savingTotalText
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.app.feature.common.BanksStatusLine
import com.qualityspend.app.feature.common.OwnerFixesNote
import com.qualityspend.app.feature.common.SyncRow
import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.ui.designsystem.components.NavigationRow

@Composable
internal fun SummaryCard(
    s: MonthSummaryModel,
    link: SpentCardLink?,
    /** Null: nothing to draw, so no graph and no gear. */
    chart: SpendingChartModel? = null,
    /** Null until this device's choice has been read: the gear without a graph. */
    graph: SpendingGraph? = SpendingGraph.Default,
    onPickGraph: () -> Unit = {},
    onOpenLink: () -> Unit,
) {
    val c = QsTheme.colors
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.overview_spent_in, s.monthName),
                    style = QsTheme.type.captionMedium,
                    color = c.muted,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                s.daysLeft?.let { Text(it, style = QsTheme.type.caption, color = c.muted) }
                if (chart != null) {
                    // A 48dp target in a line-high box: it reaches into the card's padding instead of growing the row.
                    Box(Modifier.padding(start = 8.dp).size(width = 22.dp, height = 20.dp), contentAlignment = Alignment.Center) {
                        QsIconButton(QsIcons.Settings, SpendingChartDisplay.SETTINGS_A11Y, onPickGraph, Modifier.requiredSize(48.dp))
                    }
                }
            }
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MoneyText(s.totalSpent, style = QsTheme.type.heroAmount)
                Text(s.totalCaption, style = QsTheme.type.caption, color = c.muted)
            }
            if (chart != null && graph != null && graph != SpendingGraph.None) SpentGraph(chart, daily = graph == SpendingGraph.Daily)
            // With no budgets set, the card is just the total: no bar, no "of $X" line.
            if (s.hasBudget) {
                BudgetProgressBar(
                    progress = s.progress,
                    over = s.over,
                    label = stringResource(R.string.overview_budget_bar, s.monthName),
                    stateDescription = stringResource(R.string.overview_budget_state, s.percent, s.left),
                    height = 10.dp,
                )
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(s.budgetSpent) }
                            withStyle(SpanStyle(color = c.muted)) { append(" ${s.budgetOf}") }
                        },
                        style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
                        modifier = Modifier.weight(1f),
                    )
                    if (s.over) OverByText(s.left, style = QsTheme.type.small)
                    else Text(s.left, style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers), color = c.muted, maxLines = 1)
                }
            }
            link?.let {
                // "3 transactions need review" (Transactions › Needs review for this month) or "Recent transactions".
                // Pulled left by the button's own 12dp padding so the icon lines up with the card's text.
                val n = it.reviewCount
                QsTextButton(
                    text = if (it.opensReview) pluralStringResource(R.plurals.overview_review_title, n, n) else stringResource(R.string.overview_recent),
                    onClick = onOpenLink,
                    icon = if (it.opensReview) QsIcons.CheckCircle else QsIcons.Clock,
                    accessibilityLabel = if (it.opensReview) pluralStringResource(R.plurals.overview_review_link_a11y, n, n) else null,
                    modifier = Modifier.offset(x = (-12).dp),
                    textAlign = TextAlign.Start,
                )
            }
        }
    }
}

/** The Spent card's graph: what it says (the day under the finger while dragging), the chart, and its key. */
@Composable
private fun SpentGraph(chart: SpendingChartModel, daily: Boolean) {
    val c = QsTheme.colors
    var scrub by remember(chart, daily) { mutableStateOf<Int?>(null) }
    val headline = scrub?.let { if (daily) chart.dailyAt(it) else chart.totalAt(it) } ?: (if (daily) chart.dailyHeadline else chart.totalHeadline)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            headline.orEmpty(),
            style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
            color = c.ink,
            // Large text wraps some of these: always two lines there, so dragging never moves the chart.
            minLines = if (isLargeFontScale()) 2 else 1,
            // The chart's description says it.
            modifier = Modifier.clearAndSetSemantics {},
        )
        SpendingChart(
            values = if (daily) chart.daily else chart.totals,
            days = chart.days,
            dayTicks = chart.dayTicks,
            description = if (daily) chart.dailyDescription else chart.totalDescription,
            scrub = scrub,
            onScrub = { scrub = it },
            bars = daily,
            compareTo = if (daily) emptyList() else chart.previousTotals,
        )
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (daily) {
                Text(SpendingChartDisplay.DAILY_KEY, style = QsTheme.type.caption, color = c.muted)
            } else {
                ChartKeyItem(chart.monthLabel) { LineMark(dashed = false) }
                chart.previousLabel?.let { ChartKeyItem(it) { LineMark(dashed = true) } }
            }
        }
    }
}

/** Re-auth surfaced first: warning tile, what's wrong, one tap to Plaid. */
@Composable
internal fun ReauthCard(conn: SyncRowModel, fixing: Boolean, onFix: (() -> Unit)?, ownerName: String = "") {
    val c = QsTheme.colors
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconTile(size = 40.dp, background = c.warningSoft, border = null) {
                    Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.overview_reauth_title, conn.title), style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.overview_reauth_body), style = QsTheme.type.caption, color = c.muted)
                }
            }
            // A family member: the owner reconnects it.
            if (onFix == null) {
                Text(stringResource(R.string.family_owner_fixes, ownerName), style = QsTheme.type.caption, color = c.ink)
                return@Column
            }
            QsPrimaryButton(
                stringResource(R.string.overview_reauth_action),
                onFix,
                Modifier.fillMaxWidth(),
                loading = fixing,
                loadingText = stringResource(R.string.overview_opening_plaid),
                accessibilityLabel = stringResource(R.string.overview_fix_a11y, conn.title),
            )
        }
    }
}

@Composable
internal fun TopCategoriesCard(
    state: OverviewUiState,
    onOpenBudgets: () -> Unit,
    onOpenCategory: (categoryId: String, month: YearMonth) -> Unit,
) {
    QsListCard {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.overview_top_categories),
                style = QsTheme.type.cardTitle,
                color = QsTheme.colors.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            QsTextButton(stringResource(R.string.overview_see_budgets), onOpenBudgets)
        }
        if (state.topCategories.isEmpty()) {
            Text(
                stringResource(R.string.overview_top_categories_empty),
                style = QsTheme.type.small,
                color = QsTheme.colors.muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            )
        }
        state.topCategories.forEachIndexed { i, model ->
            val id = model.categoryId
            val month = state.month
            BudgetProgressRow(
                model,
                showRollover = false,
                onClick = if (id != null && month != null) ({ onOpenCategory(id, month) }) else null,
                onClickLabel = stringResource(R.string.overview_open_category, model.categoryName),
            )
            if (i < state.topCategories.lastIndex) QsDivider()
        }
    }
}

/** Savings goals that hold money, after Top categories: tap a row for its sheet; "All goals" is Budgets › Saving. */
@Composable
internal fun SavingCard(
    goals: List<GoalRow>,
    total: String?,
    onOpenSaving: () -> Unit,
    onOpenGoal: (String) -> Unit,
    /** The amounts in [total]: the saved part counts up when the card shows and when it changes. */
    totalSaved: Money = Money.ZERO,
    totalGoal: Money = Money.ZERO,
) {
    QsListCard {
        val title = @Composable { m: Modifier ->
            Text(stringResource(R.string.overview_saving), style = QsTheme.type.cardTitle, color = QsTheme.colors.ink, modifier = m.semantics { heading() })
        }
        // The server's totals over the goals below ("$1,240 saved of $8,000").
        val totalLine = @Composable { m: Modifier ->
            if (total != null) {
                CountUpText(
                    totalSaved,
                    total,
                    format = { savingTotalText(it, totalGoal) },
                    style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
                    color = QsTheme.colors.muted,
                    modifier = m,
                )
            }
        }
        if (isLargeFontScale()) {
            // Large text: the title, then "All goals" under it (lined up with the text: the button's padding is pulled back).
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                title(Modifier)
                totalLine(Modifier.padding(top = 2.dp))
                QsTextButton(stringResource(R.string.overview_all_goals), onOpenSaving, modifier = Modifier.offset(x = (-12).dp))
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    title(Modifier)
                    totalLine(Modifier)
                }
                QsTextButton(stringResource(R.string.overview_all_goals), onOpenSaving)
            }
        }
        goals.forEachIndexed { i, row ->
            BudgetProgressRow(row.model, onClick = { onOpenGoal(row.id) }, onClickLabel = stringResource(R.string.goals_open, row.model.categoryName))
            if (i < goals.lastIndex) QsDivider()
        }
    }
}

/**
 * Retirement, just above the account card: today's combined balance and the household's monthly income after tax
 * (one tap target that opens Retirement). Before anyone is added: one line and "Add a person".
 *
 * Hide balances: the amounts are "$••••" and the card's one peek control is the Eye trailing the balance line; a tap
 * anywhere else still opens Retirement. TalkBack hears one stop with a "Show amounts" / "Hide amounts" custom action,
 * and the real sentence once (polite live region) on a peek.
 */
@Composable
internal fun RetirementCard(card: RetirementCardModel, onOpen: () -> Unit, onAddPerson: () -> Unit, onTogglePeek: () -> Unit = {}) {
    val c = QsTheme.colors
    when (card) {
        is RetirementCardModel.Summary -> {
            val item = card.overview
            val peeked = item.peekable && !item.hidden
            val peekLabel = stringResource(if (item.hidden) R.string.peek_show_amounts else R.string.peek_hide_amounts)
            QsCard(
                Modifier.semantics {
                    contentDescription = item.value.description
                    if (item.peekable) customActions = listOf(CustomAccessibilityAction(peekLabel) { onTogglePeek(); true })
                    if (peeked) liveRegion = LiveRegionMode.Polite
                },
                onClick = onOpen,
            ) {
                // The card reads as one sentence (the shared description); the parts below are visual only (the Eye is
                // folded into the card's custom action, and still takes its own taps).
                Column(Modifier.clearAndSetSemantics {}) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.value.title, style = QsTheme.type.captionMedium, color = c.muted, modifier = Modifier.weight(1f))
                        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
                    }
                    PeekFade(item) { o ->
                        Column {
                            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                MoneyText(o.balance, style = QsTheme.type.detailTitle, modifier = Modifier.weight(1f))
                                // The Eye's icon lines up under the chevron.
                                if (item.peekable) PeekButton(item.hidden, peekLabel, onTogglePeek, Modifier.offset(x = 12.dp))
                            }
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(o.monthly) }
                                    withStyle(SpanStyle(color = c.muted)) { append(" ${o.rest}") }
                                },
                                style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
                                modifier = Modifier.padding(top = if (item.peekable) 0.dp else 4.dp),
                            )
                        }
                    }
                }
            }
        }
        RetirementCardModel.SetUp -> QsCard(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.overview_retirement_title), style = QsTheme.type.cardTitle, color = c.ink, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.overview_retirement_body), style = QsTheme.type.small, color = c.muted, modifier = Modifier.padding(top = 4.dp))
            // Pulled left by the button's own 12dp padding so the icon lines up with the card's text.
            QsTextButton(
                stringResource(R.string.retirement_add_person),
                onAddPerson,
                icon = QsIcons.Plus,
                modifier = Modifier.offset(x = (-12).dp),
                accessibilityLabel = stringResource(R.string.overview_retirement_add_a11y),
            )
        }
    }
}

/**
 * The account card, last on Overview. 0 or 1 bank: today's rows. 2+ banks ([OverviewUiState.banks]): one
 * summary header that expands in place to every bank as a plain, indented status row; collapsed, the banks needing re-auth stay pinned under it
 * (each with its Fix, or the owner-fixes note for a member); "Manage banks" (Accounts, its Banks summary opened) always last.
 */
@Composable
internal fun SyncCard(
    state: OverviewUiState,
    onOpenAccounts: () -> Unit,
    onFix: ((String) -> Unit)?,
    onToggleBanks: () -> Unit = {},
    ownerName: String = "",
    /** "Manage banks" (2+ banks): Accounts with its Banks summary opened. */
    onManageBanks: () -> Unit = onOpenAccounts,
) {
    val c = QsTheme.colors
    val sectionLabel = stringResource(R.string.overview_sync_section)
    val row = @Composable { conn: SyncRowModel, pinned: Boolean ->
        SyncRow(
            title = conn.title,
            state = conn.state,
            detail = conn.detail,
            fixing = state.linkPreparing == LinkTarget.Fix(conn.id),
            onFix = onFix?.let { f -> { f(conn.id) } },
            fixLabel = stringResource(R.string.overview_fix_a11y, conn.title),
            onOpen = if (pinned) null else onOpenAccounts,
            openLabel = stringResource(R.string.overview_manage_connection, conn.title),
            pinned = pinned,
            logo = conn.logo,
        )
    }
    val banks = state.banks
    if (banks == null) {
        QsListCard(state.connections, Modifier.semantics { contentDescription = sectionLabel }) { row(it, false) }
        return
    }
    QsListCard(Modifier.semantics { contentDescription = sectionLabel }) {
        ExpandableNavigationRow(
            title = banks.title,
            expanded = state.banksExpanded,
            onToggle = onToggleBanks,
            leading = { Icon(QsIcons.Accounts, contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp)) },
            supporting = { BanksStatusLine(banks, compact = true) },
            accessibilityLabel = banks.accessibilityLabel,
        ) {
            // Plain status rows: no Fix (the pinned rows and the top card have it), no chevron ("Manage banks" is below).
            state.connections.forEach { conn ->
                QsDivider()
                SyncRow(
                    title = conn.title,
                    state = conn.state,
                    detail = conn.detail,
                    fixing = false,
                    onFix = null,
                    fixLabel = "",
                    onOpen = null,
                    indented = true,
                    logo = conn.logo,
                )
            }
        }
        if (!state.banksExpanded && banks.pinned.isNotEmpty()) {
            val pinnedIds = banks.pinned.map { it.id }.toSet()
            state.connections.filter { it.id in pinnedIds }.forEach { conn ->
                QsDivider()
                row(conn, true)
            }
            if (banks.ownerNoteCount > 0) {
                QsDivider()
                OwnerFixesNote(banks.ownerNoteCount, ownerName)
            }
        }
        QsDivider()
        val manageLabel = stringResource(R.string.overview_manage_banks_a11y)
        NavigationRow(
            stringResource(R.string.overview_manage_banks),
            onManageBanks,
            modifier = Modifier.semantics { contentDescription = manageLabel },
        )
    }
}
