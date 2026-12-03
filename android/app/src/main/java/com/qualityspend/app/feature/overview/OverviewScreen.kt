package com.qualityspend.app.feature.overview

import com.qualityspend.shared.model.GoalsSummary
import org.koin.core.parameter.parametersOf
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.goals.GoalRow
import com.qualityspend.app.feature.goals.GoalSheets
import com.qualityspend.app.feature.goals.GoalsAction
import com.qualityspend.app.feature.goals.GoalsViewModel
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LinkBankCard
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.PendingChip
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Retirement
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import org.koin.compose.viewmodel.koinViewModel
import com.qualityspend.shared.repo.PagedState

@Composable
fun OverviewRoute(
    onOpenTransaction: (id: String) -> Unit,
    /** "Review all": the Needs review list for the month on screen. */
    onOpenReviewList: (YearMonth) -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenCategory: (categoryId: String, month: YearMonth) -> Unit = { _, _ -> },
    /** The Saving card's "All goals": Budgets › Saving. */
    onOpenSaving: () -> Unit = onOpenBudgets,
    /** The Retirement card. */
    onOpenRetirement: () -> Unit = {},
    /** The Retirement card before setup: "Add a person" (the wizard). */
    onAddRetirementPerson: () -> Unit = {},
    vm: OverviewViewModel = koinViewModel(),
    goalsVm: GoalsViewModel = koinViewModel { parametersOf(false) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val goals by goalsVm.state.collectAsStateWithLifecycle()
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(OverviewAction.PlaidFinished(it)) }
    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(OverviewAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    MessageEffect(state.message, onShown = { vm.onAction(OverviewAction.MessageShown) }, onUndo = { vm.onAction(OverviewAction.Undo(it)) })
    // Goal sheets (from the Saving card). Their link flow is the one above: Overview launches it and shows its result.
    MessageEffect(goals.message, onShown = { goalsVm.onAction(GoalsAction.MessageShown) }, onUndo = { goalsVm.onAction(GoalsAction.Undo(it)) })
    OverviewScreen(
        state, vm::onAction, onOpenTransaction, onOpenReviewList, onOpenBudgets, onOpenAccounts, onOpenCategory,
        onOpenGoal = { goalsVm.onAction(GoalsAction.Open(it)) },
        onOpenSaving = onOpenSaving,
        onOpenRetirement = onOpenRetirement,
        onAddRetirementPerson = onAddRetirementPerson,
    )
    GoalSheets(goals, goalsVm::onAction)
    if (state.monthPickerOpen) MonthPickerSheet(state, vm::onAction)
    val recent by vm.recent.collectAsStateWithLifecycle()
    recent?.let { sheet ->
        RecentTransactionsSheet(
            sheet,
            onDismiss = { vm.onAction(OverviewAction.CloseRecent) },
            onOpen = { id ->
                vm.onAction(OverviewAction.CloseRecent)
                onOpenTransaction(id)
            },
            onRetry = { vm.onAction(OverviewAction.OpenRecent) },
        )
    }
}

/** m-home. Stateless; previews and Paparazzi render this. */
@Composable
fun OverviewScreen(
    state: OverviewUiState,
    onAction: (OverviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    /** "Review all": the Needs review list for the month on screen. */
    onOpenReviewList: (YearMonth) -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenCategory: (categoryId: String, month: YearMonth) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    /** A row on the Saving card: that goal's sheet. */
    onOpenGoal: (goalId: String) -> Unit = {},
    /** The Saving card's "All goals": Budgets › Saving. */
    onOpenSaving: () -> Unit = onOpenBudgets,
    onOpenRetirement: () -> Unit = {},
    onAddRetirementPerson: () -> Unit = {},
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.overview_title)) {
            if (state.monthLabel.isNotEmpty()) MonthButton(state.monthLabel, state.monthTitle) { onAction(OverviewAction.OpenMonthPicker) }
        }
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(OverviewAction.Sync) }, modifier = Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    state.loading -> {
                        SkeletonList(rows = 2)
                        SkeletonList(rows = 4)
                    }
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(OverviewAction.Retry) })
                    state.noConnections -> LinkBankCard(onLink = { onAction(OverviewAction.LinkBank) }, preparing = state.linkPreparing == LinkTarget.NewAccount)
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(OverviewAction.Retry) }) }
                        // A paused connection is the most urgent thing here: first, with the fix one tap away.
                        state.connections.filter { it.state == ConnectionState.NeedsReauth }.forEach { conn ->
                            ReauthCard(conn, fixing = state.linkPreparing == LinkTarget.Fix(conn.id), onFix = { onAction(OverviewAction.FixConnection(conn.id)) })
                        }
                        state.summary?.let { SummaryCard(it, onOpenRecent = if (state.isCurrentMonth) ({ onAction(OverviewAction.OpenRecent) }) else null) }
                        TopCategoriesCard(state, onOpenBudgets, onOpenCategory)
                        if (state.goals.isNotEmpty()) SavingCard(state.goals, state.savingTotal, onOpenSaving, onOpenGoal)
                        ReviewCard(state, onAction, onOpenTransaction, onOpenReviewList = { state.month?.let(onOpenReviewList) })
                        state.retirement?.let { RetirementCard(it, onOpenRetirement, onAddRetirementPerson) }
                        if (state.connections.isNotEmpty()) SyncCard(state.connections, state.linkPreparing, onOpenAccounts) { onAction(OverviewAction.FixConnection(it)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthButton(label: String, title: String, onClick: () -> Unit) {
    val c = QsTheme.colors
    val a11y = stringResource(R.string.overview_month_a11y, title)
    Surface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = a11y },
        shape = QsTheme.shapes.control,
        color = c.surface,
        contentColor = c.ink,
        border = BorderStroke(1.dp, c.hairline),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = QsTheme.type.label)
            Icon(QsIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SummaryCard(s: MonthSummaryModel, onOpenRecent: (() -> Unit)?) {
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
            }
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MoneyText(s.totalSpent, style = QsTheme.type.heroAmount)
                Text(s.totalCaption, style = QsTheme.type.caption, color = c.muted)
            }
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
            onOpenRecent?.let {
                // Pulled left by the button's own 12dp padding so the icon lines up with the card's text.
                QsTextButton(stringResource(R.string.overview_recent), it, icon = QsIcons.Clock, modifier = Modifier.offset(x = (-12).dp))
            }
        }
    }
}

/**
 * m-home's review card, extended per the team brief: the first rows inline. A row with a suggestion
 * gets a one-tap "Confirm"; tapping the row opens the transaction to choose (2 taps total).
 */
@Composable
private fun ReviewCard(
    state: OverviewUiState,
    onAction: (OverviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    onOpenReviewList: () -> Unit,
) {
    val c = QsTheme.colors
    if (state.reviewCount == 0) {
        EmptyState(title = stringResource(R.string.overview_caught_up_title), body = stringResource(R.string.overview_caught_up_body))
        return
    }
    val stacked = isLargeFontScale()
    QsListCard {
        // Header: accent-soft band like the wireframe's review link card.
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpenReviewList)
                .semantics(mergeDescendants = true) {}
                .background(c.accentSoft)
                .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconTile(size = 40.dp, shape = CircleShape, background = c.surface, border = null) {
                Icon(QsIcons.CheckCircle, contentDescription = null, tint = c.accent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    pluralStringResource(R.plurals.overview_review_title, state.reviewCount, state.reviewCount),
                    style = QsTheme.type.bodyStrong,
                    color = c.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    if (state.uncategorizedCount > 0) {
                        pluralStringResource(R.plurals.overview_review_caption_uncat, state.uncategorizedCount, state.uncategorizedCount)
                    } else stringResource(R.string.overview_review_caption),
                    style = QsTheme.type.caption,
                    color = c.muted,
                )
                if (stacked) ReviewAllLink(Modifier.padding(top = 4.dp))
            }
            if (!stacked) ReviewAllLink()
        }
        state.reviewRows.forEach { row ->
            QsDivider()
            ReviewRow(row, onOpen = { onOpenTransaction(row.id) }, onConfirm = { onAction(OverviewAction.Confirm(row.id)) })
        }
    }
}

@Composable
private fun ReviewAllLink(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.overview_review_all), style = QsTheme.type.labelStrong, color = c.accent)
        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ReviewRow(row: ReviewRowModel, onOpen: () -> Unit, onConfirm: () -> Unit) {
    val c = QsTheme.colors
    val openLabel = stringResource(R.string.overview_open_a11y)
    val stacked = isLargeFontScale()
    val body = @Composable { m: Modifier ->
        // The row body opens the transaction; the Confirm button is its own target.
        Row(
            m
                .heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                .semantics(mergeDescendants = true) {}
                .padding(start = 16.dp, end = if (stacked) 16.dp else 0.dp, top = 10.dp, bottom = if (stacked) 4.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.merchant, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(
                    if (row.suggestedName != null) stringResource(R.string.overview_suggested, row.suggestedName, row.date)
                    else stringResource(R.string.overview_uncategorized_row, row.date),
                    style = QsTheme.type.caption,
                    color = c.muted,
                )
                if (row.pending) PendingChip(Modifier.padding(top = 4.dp))
            }
            MoneyText(row.amount, muted = row.pending)
        }
    }
    val action = @Composable {
        if (row.suggestedName != null) {
            QsSecondaryButton(
                text = stringResource(R.string.overview_confirm),
                onClick = onConfirm,
                icon = QsIcons.Check,
                emphasis = true,
                size = QsButtonSize.Small,
                accessibilityLabel = stringResource(R.string.overview_confirm_a11y, row.merchant, row.suggestedName),
            )
        } else {
            QsSecondaryButton(
                text = stringResource(R.string.overview_choose),
                onClick = onOpen,
                size = QsButtonSize.Small,
                accessibilityLabel = stringResource(R.string.overview_choose_a11y, row.merchant),
            )
        }
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth()) {
            body(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.End) { action() }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            body(Modifier.weight(1f))
            action()
        }
    }
}

/** Re-auth surfaced first: warning tile, what's wrong, one tap to Plaid. */
@Composable
private fun ReauthCard(conn: SyncRowModel, fixing: Boolean, onFix: () -> Unit) {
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
private fun TopCategoriesCard(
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
internal fun SavingCard(goals: List<GoalRow>, total: String?, onOpenSaving: () -> Unit, onOpenGoal: (String) -> Unit) {
    QsListCard {
        val title = @Composable { m: Modifier ->
            Text(stringResource(R.string.overview_saving), style = QsTheme.type.cardTitle, color = QsTheme.colors.ink, modifier = m.semantics { heading() })
        }
        // The server's totals over the goals below ("$1,240 saved of $8,000").
        val totalLine = @Composable { m: Modifier ->
            if (total != null) Text(total, style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers), color = QsTheme.colors.muted, modifier = m)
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
 */
@Composable
internal fun RetirementCard(card: RetirementCardModel, onOpen: () -> Unit, onAddPerson: () -> Unit) {
    val c = QsTheme.colors
    when (card) {
        is RetirementCardModel.Summary -> {
            val o = card.overview
            QsCard(Modifier.semantics { contentDescription = o.description }, onClick = onOpen) {
                // The card reads as one sentence (the shared description); the parts below are visual only.
                Column(Modifier.clearAndSetSemantics {}) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(o.title, style = QsTheme.type.captionMedium, color = c.muted, modifier = Modifier.weight(1f))
                        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
                    }
                    MoneyText(o.balance, style = QsTheme.type.detailTitle, modifier = Modifier.padding(top = 2.dp))
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(o.monthly) }
                            withStyle(SpanStyle(color = c.muted)) { append(" ${o.rest}") }
                        },
                        style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
                        modifier = Modifier.padding(top = 4.dp),
                    )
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

@Composable
private fun SyncCard(connections: List<SyncRowModel>, preparing: LinkTarget?, onOpenAccounts: () -> Unit, onFix: (String) -> Unit) {
    val c = QsTheme.colors
    val sectionLabel = stringResource(R.string.overview_sync_section)
    QsListCard(connections, Modifier.semantics { contentDescription = sectionLabel }) { conn ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(QsIcons.Accounts, contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(conn.title, style = QsTheme.type.bodyMedium, color = c.ink)
                ConnectionStatusText(conn.state, detail = conn.detail, compact = true)
            }
            if (conn.state == ConnectionState.NeedsReauth) {
                QsSecondaryButton(
                    stringResource(R.string.overview_fix),
                    onClick = { onFix(conn.id) },
                    size = QsButtonSize.Small,
                    loading = preparing == LinkTarget.Fix(conn.id),
                    loadingText = stringResource(R.string.overview_opening_plaid),
                    accessibilityLabel = stringResource(R.string.overview_fix_a11y, conn.title),
                )
            } else {
                QsIconButton(
                    QsIcons.ChevronRight,
                    contentDescription = stringResource(R.string.overview_manage_connection, conn.title),
                    onClick = onOpenAccounts,
                    outlined = true,
                )
            }
        }
    }
}

@Composable
fun MonthPickerSheet(state: OverviewUiState, onAction: (OverviewAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(stringResource(R.string.overview_month_sheet), onDismiss = { onAction(OverviewAction.CloseMonthPicker) }, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PickerList(
                options = state.monthOptions.map { (m, title) -> PickerOption(m, title, selected = m == state.month) },
                onPick = { o -> onAction(OverviewAction.PickMonth(o.id)) },
            )
        }
    }
}

/** "Recent transactions" (last 2 days) from the Spent card; rows open the transaction. */
@Composable
fun RecentTransactionsSheet(
    state: RecentSheetState,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
    asSheet: Boolean = true,
) {
    FeatureSheet(
        title = stringResource(R.string.overview_recent_title),
        subtitle = stringResource(R.string.overview_recent_subtitle),
        onDismiss = onDismiss,
        asSheet = asSheet,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                state.loading -> SkeletonList(rows = 4)
                state.error != null -> ErrorState(state.error, onRetry = onRetry)
                state.days.isEmpty() -> EmptyState(
                    title = stringResource(R.string.overview_recent_empty_title),
                    body = stringResource(R.string.overview_recent_empty_body),
                    icon = QsIcons.Clock,
                )
                else -> state.days.forEach { day ->
                    SectionHeader(day.header)
                    QsListCard(day.rows) { row ->
                        TransactionRow(row, onClick = { onOpen(row.id) })
                    }
                }
            }
        }
    }
}

/** State from the shared fake data, for previews and Paparazzi. */
fun previewOverviewState(
    data: FakeQualitySpendData = FakeQualitySpendData(includeReauthExample = false),
    /** The Saving card: the sample goals, kept in the first checking/savings account [data] has. */
    withGoals: Boolean = false,
    /** The Retirement card (null = no card, as while it loads). */
    retirement: Retirement? = null,
): OverviewUiState {
    val backend = FakeBackend(data)
    val home = data.connections.flatMap { it.accounts }.firstOrNull { it.canHoldGoal }?.id
    // The Saving card as /v1/overview sends it (the goals repository isn't loaded on Overview).
    val summary = GoalsSummary.of(if (withGoals) data.goals.map { it.copy(accountId = home) } else emptyList())
    return overviewUiState(
        Loadable(backend.overview.overview(data.month).value.value?.copy(goalsSummary = summary)),
        data.month, data.today, data.now, backend.categories::nameOf,
        retirement = retirement,
    )
}

/** Recent sheet from the shared fake data, for Paparazzi. */
fun previewRecentState(data: FakeQualitySpendData = FakeQualitySpendData(includeReauthExample = false)): RecentSheetState {
    val backend = FakeBackend(data)
    return recentSheetState(
        PagedState(items = data.briefTransactions, loaded = true),
        data.today, backend.categories::nameOf, backend.labelsRepo::nameOf,
    )
}

@Preview(widthDp = 390, heightDp = 1100)
@Composable
private fun OverviewPreview() {
    QualitySpendTheme { Box { OverviewScreen(previewOverviewState(FakeQualitySpendData(includeReauthExample = false, includeBcuChecking = true), withGoals = true), {}, {}, {}, {}, {}) } }
}
