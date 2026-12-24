package com.qualityspend.app.feature.welcome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.bills.BillCardView
import com.qualityspend.app.feature.common.GuideArrow
import com.qualityspend.app.feature.common.GuideButton
import com.qualityspend.app.feature.common.GuideFinish
import com.qualityspend.app.feature.common.GuidePage
import com.qualityspend.app.feature.common.GuideSheet
import com.qualityspend.app.feature.common.GuideSkip
import com.qualityspend.app.feature.common.SyncRow
import com.qualityspend.app.feature.rules.RuleRow
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.ui.designsystem.components.CategoryChip
import com.qualityspend.app.ui.designsystem.components.NeedsReviewChip
import com.qualityspend.app.ui.designsystem.components.MoneyText
import androidx.compose.foundation.layout.padding
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.WelcomeGuideExample as Example
import com.qualityspend.shared.display.WelcomePage
import com.qualityspend.shared.display.WelcomePageKind
import com.qualityspend.shared.display.WelcomePlatform
import com.qualityspend.shared.display.welcomeFinish
import com.qualityspend.shared.display.welcomeSkip
import com.qualityspend.shared.model.PermissionStatus

/**
 * Getting started (design/onboarding/plan.md §2): five pages in the walkthrough sheet. Pages 1–4 have "Skip to alerts"
 * in the header (plain "Skip" that closes once notifications are on); the last page has × and the footer for this
 * phone's [permission] (shared `welcomeFinish`). Words come from shared `WelcomeText` via [pages]. Stateless: previews
 * and Paparazzi render it with `asSheet = false`.
 */
@Composable
fun WelcomeGuide(
    pages: List<WelcomePage>,
    permission: PermissionStatus?,
    onAction: (WelcomeAction) -> Unit,
    asSheet: Boolean = true,
    initialPage: Int = 0,
) {
    val finish = welcomeFinish(permission, WelcomePlatform.Phone)
    val leave = { onAction(WelcomeAction.Leave) }
    GuideSheet(
        title = stringResource(R.string.welcome_title),
        pages = pages.mapIndexed { i, page ->
            // The last page's note ("Notifications are already on.") follows its text.
            val text = if (i == pages.lastIndex && finish.note != null) "${page.text} ${finish.note}" else page.text
            GuidePage(page.title, text, page.helper) { Picture(page.kind) }
        },
        onClose = leave,
        asSheet = asSheet,
        initialPage = initialPage,
        skip = { page -> welcomeSkip(page, permission, WelcomePlatform.Phone)?.let { GuideSkip(it.label, it.spokenLabel, it.jumpToPage) } },
        finish = GuideFinish(
            primary = GuideButton(finish.primary) { onAction(WelcomeAction.Primary) },
            secondary = finish.secondary?.let { GuideButton(it, leave) },
        ),
        closeLabel = stringResource(R.string.welcome_close_spoken),
        onPageShown = { onAction(WelcomeAction.PageShown(it)) },
    )
}

@Composable
private fun Picture(kind: WelcomePageKind) = when (kind) {
    WelcomePageKind.Bank -> BankPicture()
    WelcomePageKind.Review -> ReviewPicture()
    WelcomePageKind.Rules -> RulesPicture()
    WelcomePageKind.BudgetsAndBills -> BudgetsPicture()
    WelcomePageKind.Alerts -> AlertPicture()
}

/** A column of example pieces with down arrows between them. */
@Composable
private fun Steps(vararg steps: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { i, step ->
            if (i > 0) GuideArrow(down = true)
            step()
        }
    }
}

/** Page 1: the Overview banks card's row (generic bank icon, never a real logo) and two purchases just in. */
@Composable
private fun BankPicture() = Steps(
    {
        QsListCard {
            SyncRow(
                title = Example.BANK_NAME, state = ConnectionState.Connected, detail = null, fixing = false,
                onFix = null, fixLabel = "", onOpen = null,
            )
        }
    },
    { QsListCard(Example.justIn) { ExampleTransactionRow(it) } },
)

/**
 * A purchase in a picture: the list's [TransactionRow], except at large text, where its chips get their own full-width
 * line under the name and amount so "Uncategorized" never truncates on a narrow phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExampleTransactionRow(model: TransactionRowModel) {
    if (!isLargeFontScale()) {
        TransactionRow(model, onClick = null)
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(model.merchant, style = QsTheme.type.bodyMedium, color = QsTheme.colors.ink, modifier = Modifier.weight(1f))
            MoneyText(model.amount)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CategoryChip(model.category, uncategorized = model.uncategorized)
            if (model.needsReview) NeedsReviewChip()
        }
    }
}

/** Page 2: the purchase, its category picked (with a check), then Mark reviewed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewPicture() = Steps(
    { QsListCard { ExampleTransactionRow(Example.toReview) } },
    {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Example.categories.forEach { QsFilterChip(it, selected = it == Example.PICKED, onClick = {}) }
        }
    },
    {
        QsPrimaryButton(
            Example.MARK_REVIEWED, onClick = {}, size = QsButtonSize.Medium,
            modifier = Modifier.fillMaxWidth(if (isLargeFontScale()) 1f else 0.7f),
        )
    },
)

/** Page 3: the rule, and the purchase it filed (no Needs review chip). */
@Composable
private fun RulesPicture() = Steps(
    { QsListCard { RuleRow(Example.rule, reordering = false, onAction = {}, numberWidth = 10.dp, numberStyle = QsTheme.type.captionStrong) } },
    { QsListCard { ExampleTransactionRow(Example.filed) } },
)

/** Page 4: two budgets under budget and a bill card. */
@Composable
private fun BudgetsPicture() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        QsListCard(Example.budgets) { BudgetProgressRow(it, showRollover = false) }
        BillCardView(Example.bill, Modifier.fillMaxWidth(if (isLargeFontScale()) 1f else 0.6f))
    }
}

/** Page 5: an example over-budget notification, drawn as a card (no switches). */
@Composable
private fun AlertPicture() {
    val c = QsTheme.colors
    QsCard(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            IconTile(size = 36.dp) { Icon(QsIcons.Bell, contentDescription = null, tint = c.accent, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(Example.alert.title, style = QsTheme.type.bodyStrong, color = c.ink)
                Text(Example.alert.body, style = QsTheme.type.caption, color = c.ink)
            }
        }
    }
}
