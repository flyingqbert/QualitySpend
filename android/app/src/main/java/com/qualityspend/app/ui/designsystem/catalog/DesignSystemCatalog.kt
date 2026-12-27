package com.qualityspend.app.ui.designsystem.catalog

import com.qualityspend.app.ui.designsystem.components.QsSelectField
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.width
import com.qualityspend.app.ui.designsystem.components.FieldError
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.QsCheckboxRow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.components.BottomBarItem
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.BudgetRowModel
import com.qualityspend.app.ui.designsystem.components.CategoryChip
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.CaughtUpState
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ExampleChip
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.ExampleStateChip
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LabelChip
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.QsSnackbarContent
import com.qualityspend.app.ui.designsystem.components.SkeletonCard
import com.qualityspend.app.ui.designsystem.components.OptionRow
import com.qualityspend.app.ui.designsystem.components.LinkBankCard
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.NeedsReviewChip
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.PendingChip
import com.qualityspend.app.ui.designsystem.components.QsAddChip
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.QsBottomBar
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsInkButton
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSearchField
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsSheetContent
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.QsToggleChip
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.RollsOverChip
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SplitChip
import com.qualityspend.app.ui.designsystem.components.PaidFromChip
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.components.MonthGridPicker
import com.qualityspend.app.ui.designsystem.components.MonthGridPickerSheet
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsSlider
import com.qualityspend.app.ui.designsystem.components.QsStepProgress
import com.qualityspend.app.ui.designsystem.components.QsStepper
import com.qualityspend.app.ui.designsystem.components.sliderSteps
import com.qualityspend.app.ui.designsystem.components.PersonSwatch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.qualityspend.app.ui.designsystem.components.MonthAmountGrid
import com.qualityspend.app.ui.designsystem.components.MonthAmountGridSkeleton
import com.qualityspend.shared.display.YearReviewDisplay
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingMonth
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.display.RetirementDisplay
import kotlinx.datetime.YearMonth
import kotlin.math.roundToInt

/*
 * The design-system catalog: every component in its real states, with the brief's sample data.
 * Each page fits one phone screen so Paparazzi captures it whole (DesignSystemSnapshotTest).
 */

@Composable
private fun CatalogPage(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(QsTheme.colors.ground)) {
        QsTopBar(title)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun Caption(text: String) = SectionHeader(text)

/** Sample rows matching m-transactions. */
val sampleRows = listOf(
    TransactionRowModel("1", "Cub Foods", "$86.42", "Groceries", pending = true),
    TransactionRowModel("2", "Chipotle", "$23.85", "Dining out", needsReview = true),
    TransactionRowModel("3", "Target", "$64.19", "Household", splitCategories = "Household · Kids & school", splitCount = 2, labels = listOf("Kids")),
    TransactionRowModel("4", "Amazon", "$34.99", "Uncategorized", uncategorized = true, needsReview = true),
    TransactionRowModel("5", "Wayzata Public Schools", "$55.00", "Kids & school", labels = listOf("Kids")),
)

val sampleBudgetRows = listOf(
    BudgetRowModel("Groceries", "$742.18", "of $900", "$157.82 left", over = false, progress = 0.82f, percent = 82, rollsOver = true),
    BudgetRowModel("Dining out", "$389.40", "of $350", "Over by $39.40", over = true, progress = 1f, percent = 111),
    BudgetRowModel("Gas & transit", "$168.22", "of $250", "$81.78 left", over = false, progress = 0.67f, percent = 67),
)

@Composable
fun CatalogButtons() = CatalogPage("Buttons") {
    Caption("Primary · 52dp")
    QsPrimaryButton("Mark reviewed", {}, Modifier.fillMaxWidth(), icon = QsIcons.Check)
    QsPrimaryButton("Saving", {}, Modifier.fillMaxWidth(), loading = true)
    QsPrimaryButton("Disabled", {}, Modifier.fillMaxWidth(), enabled = false)
    Caption("Destructive · can't be undone")
    QsPrimaryButton("Delete my account", {}, Modifier.fillMaxWidth(), icon = QsIcons.Trash, size = QsButtonSize.Medium, destructive = true)
    Caption("Ink · secondary · text")
    QsInkButton("Continue with Apple", {}, Modifier.fillMaxWidth())
    QsSecondaryButton("Continue with email", {}, Modifier.fillMaxWidth(), icon = QsIcons.Mail, size = QsButtonSize.Large)
    QsSecondaryButton("Link another account", {}, Modifier.fillMaxWidth(), icon = QsIcons.Plus, emphasis = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsSecondaryButton("Sync now", {}, size = QsButtonSize.Small, icon = QsIcons.Sync, loading = true, loadingText = "Syncing…")
        QsSecondaryButton("Sign out", {}, size = QsButtonSize.Small)
        QsTextButton("Add split line", {}, icon = QsIcons.Plus)
    }
    QsTextButton("Remove split", {}, muted = true)
    Caption("Confirm dialog actions · destructive = true")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsTextButton("Cancel", {}, muted = true)
        QsTextButton("Delete", {}, destructive = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatalogChips() = CatalogPage("Chips & status") {
    Caption("Status chips (R1 §1)")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryChip("Groceries"); CategoryChip("Uncategorized", uncategorized = true)
        NeedsReviewChip(); PendingChip(); SplitChip(2); LabelChip("Kids"); PaidFromChip("Paid from Couch"); ExampleStateChip(); RollsOverChip()
    }
    Caption("Status text")
    ConnectionStatusText(ConnectionState.Connected, detail = null)
    ConnectionStatusText(ConnectionState.NeedsReauth)
    ConnectionStatusText(ConnectionState.Connected, detail = "synced 2 min ago", compact = true)
    OverByText("Over by $39.40")
    Caption("Filter chips")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsFilterChip("All", selected = true, onClick = {})
        QsFilterChip("Needs review (6)", selected = false, onClick = {})
        QsFilterChip("Pending", selected = false, onClick = {}, icon = QsIcons.Clock)
        QsFilterChip("Category", selected = false, onClick = {}, dropdown = true)
    }
    Caption("Label toggles")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QsToggleChip("Kids", checked = true, onCheckedChange = {})
        QsToggleChip("Reimbursable", checked = false, onCheckedChange = {})
        QsAddChip("Add label", {})
    }
    Caption("Money")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = androidx.compose.ui.Alignment.Bottom) {
        MoneyText("$2,219.36", style = QsTheme.type.heroAmount)
        MoneyText("$86.42", muted = true)
        MoneyText("-$12.00")
    }
}

/** [ExpandableNavigationRow] with its `leading` (warning tile) and `supporting` (status line) slots. */
@Composable
fun CatalogExpandableSlots() {
    QsListCard {
        ExpandableNavigationRow(
            "3 banks connected", expanded = false, onToggle = {},
            leading = {
                IconTile(background = QsTheme.colors.warningSoft, border = null) {
                    Icon(QsIcons.Warning, contentDescription = null, tint = QsTheme.colors.warning, modifier = Modifier.size(22.dp))
                }
            },
            supporting = { ConnectionStatusText(ConnectionState.NeedsReauth, detail = "synced 3 hours ago", label = "1 of 3 needs attention") },
            accessibilityLabel = "3 banks connected. 1 of 3 needs attention, synced 3 hours ago",
        ) {}
    }
}

/**
 * [ExpandableNavigationRow] with `groupHeading = true`: group headings inside a card (Accounts › "Cards and loans"),
 * never the card's title. A hairline above each header and between rows, none between a header and its first row.
 */
@Composable
fun CatalogGroupHeadings(modifier: Modifier = Modifier) {
    QsListCard(modifier) {
        ExpandableNavigationRow("Cards and loans", expanded = true, onToggle = {}, trailing = "2 accounts", groupHeading = true) {
            NavigationRow("Auto loan ••2210", {}, trailing = "$8,940.00")
            QsDivider()
            NavigationRow("BCU Visa Signature ••4417", {}, trailing = "$412.38")
        }
        QsDivider()
        ExpandableNavigationRow("Checking and savings", expanded = false, onToggle = {}, trailing = "2 accounts", groupHeading = true) {}
        QsDivider()
        ExpandableNavigationRow("Brokerage and retirement accounts", expanded = false, onToggle = {}, trailing = "1 account", groupHeading = true) {}
    }
}

@Composable
fun CatalogRows() = CatalogPage("Rows") {
    Caption("Yesterday · Fri, Nov 27")
    QsListCard(sampleRows.withIndex().toList()) { (i, r) ->
        TransactionRow(r, onClick = if (i == 0) null else ({}))
    }
    QsListCard {
        NavigationRow("Rules", {}, icon = QsIcons.Rules, trailing = "3")
        QsDivider()
        ExpandableNavigationRow("Signed-in devices", expanded = false, onToggle = {}, icon = QsIcons.Devices, trailing = "2") {}
        QsDivider()
        NavigationRow("Sign out of this device", {}, icon = QsIcons.SignOut, showChevron = false)
        QsDivider()
        NavigationRow("Delete account", {}, icon = QsIcons.Trash, showChevron = false, destructive = true)
    }
    Caption("Navigation rows with an amount (Upcoming; the amount goes under the subtitle at 1.5×)")
    CatalogAmountRows()
    Caption("Nested expandable rows (subtitle, title under the parent's)")
    QsListCard {
        ExpandableNavigationRow("Signed-in devices", expanded = true, onToggle = {}, icon = QsIcons.Devices, trailing = "8") {
            ExpandableNavigationRow(
                "Web", expanded = false, onToggle = {}, subtitle = "4 browsers · active now",
                contentPadding = PaddingValues(start = 48.dp, end = 12.dp),
            ) {}
            QsDivider(startIndent = 48.dp)
            ExpandableNavigationRow(
                "Android", expanded = true, onToggle = {}, subtitle = "2 devices · last active 3 days ago",
                contentPadding = PaddingValues(start = 48.dp, end = 12.dp),
            ) {
                NavigationRow("Sign out all 2 Android devices", {}, modifier = Modifier.padding(start = 48.dp), icon = QsIcons.SignOut, showChevron = false)
            }
        }
    }
    Caption("Expandable row with leading + supporting slots (connected banks summary)")
    CatalogExpandableSlots()
    Caption("Group headings inside a card (groupHeading; not a card title)")
    CatalogGroupHeadings()
    Caption("Picker")
    PickerList(
        listOf(PickerOption("dining", "Dining out", suggested = true), PickerOption("groceries", "Groceries", selected = true), PickerOption("gas", "Gas")),
        onPick = {},
    )
}

/** NavigationRow(amount): ink, tabular money before the chevron (Overview's Upcoming card, the Upcoming screen). */
@Composable
fun CatalogAmountRows() {
    QsListCard {
        NavigationRow("Netflix", {}, subtitle = "Mon, Dec 14 · Monthly", amount = "$15.49")
        QsDivider()
        NavigationRow("Xcel Energy", {}, subtitle = "Dec 16–19 · Monthly", amount = "about $84")
        QsDivider()
        NavigationRow("Little Sprouts Daycare", {}, subtitle = "Tomorrow · Weekly", amount = "$310.00")
        QsDivider()
        // stackTrailing: a long value goes under the subtitle at 1.5× (balance alert levels).
        NavigationRow("Low balance alert", {}, subtitle = "When a sync brings it below $2,500.", trailing = "Below $2,500", stackTrailing = true)
    }
}

/**
 * QsCheckboxRow(amount, inCard): the Balance sheet's accounts (Retirement). The amount trails, tabular ink; under the
 * description at 1.5×. Without onCheckedChange: a read-only row with no box (a family member's view).
 */
@Composable
fun CatalogCheckboxAmountRows() {
    QsListCard {
        QsCheckboxRow("401(k) ••3318", checked = true, onCheckedChange = {}, description = "Fidelity · synced 3 hours ago", amount = "$612,400.12", inCard = true)
        QsDivider()
        QsCheckboxRow("IRA ••5521", checked = false, onCheckedChange = {}, description = "Vanguard · counted for Kelly", amount = "$416,672.81", inCard = true)
        QsDivider()
        QsCheckboxRow("Roth IRA ••0912", checked = true, onCheckedChange = null, description = "Vanguard · balance as of Nov 27", amount = "$395,300.46", inCard = true)
    }
}

@Composable
fun CatalogProgress() = CatalogPage("Budgets & bars") {
    Caption("Budget rows (bar range capped; state says “Over by $39.40, 111% of budget”)")
    QsListCard {
        sampleBudgetRows.forEachIndexed { i, r ->
            BudgetProgressRow(r)
            if (i < sampleBudgetRows.lastIndex) QsDivider()
        }
    }
    Caption("Bottom tab bar")
    QsBottomBar(
        items = listOf(
            BottomBarItem("Overview", QsIcons.Overview),
            BottomBarItem("Transactions", QsIcons.Transactions, 6, "6 need review"),
            BottomBarItem("Budgets", QsIcons.Budgets),
            BottomBarItem("Accounts", QsIcons.Accounts),
        ),
        selectedIndex = 0,
        onSelect = {},
    )
    Caption("Pinned action bar")
    QsBottomActionBar {
        QsPrimaryButton("Mark reviewed", {}, Modifier.fillMaxWidth(), icon = QsIcons.Check)
        Text("Next: 5 more to review", style = QsTheme.type.caption, color = QsTheme.colors.muted, modifier = Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally))
    }
}

@Composable
fun CatalogInputs() = CatalogPage("Inputs") {
    QsSearchField("", {})
    QsSearchField("Costco", {})
    QsTextField("", {}, label = "Note (focused)", placeholder = "Add a note (optional)", showFocused = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsTextField("38.20", {}, label = "Amount", numeric = true, prefix = "$", modifier = Modifier.weight(1f))
        QsTextField("12.00", {}, label = "Amount (error)", numeric = true, prefix = "$", error = "$2.00 left to assign", modifier = Modifier.weight(1f))
    }
    // A narrow field inside a sentence: border + TalkBack error on the field, the words below the group.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("On day", style = QsTheme.type.body, color = QsTheme.colors.ink)
        QsTextField("30", {}, label = "Day of the month", showLabel = false, numeric = true, error = "Pick a day from 1 to 28.", showErrorText = false, modifier = Modifier.width(76.dp))
        Text("of the month", style = QsTheme.type.body, color = QsTheme.colors.ink)
    }
    FieldError("Pick a day from 1 to 28.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsSelectField("Category", "Groceries", {}, modifier = Modifier.weight(1f))
        QsSelectField("Category (error)", "Choose a category", {}, placeholder = true, error = "Pick a category", modifier = Modifier.weight(1f))
    }
    QsListCard {
        QsLabeledSwitch("Rollover", checked = true, onCheckedChange = {}, description = "Unused budget carries forward", accessibilityLabel = "Rollover for Groceries", modifier = Modifier.padding(horizontal = 16.dp))
        QsDivider()
        QsLabeledSwitch("Rollover", checked = false, onCheckedChange = {}, accessibilityLabel = "Rollover for Dining out", modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
fun CatalogStates() = CatalogPage("States") {
    CaughtUpState("All caught up. Nothing needs review.")
    EmptyState("No transactions match", "Try a different search or clear the filters.", icon = QsIcons.Search)
    ErrorState("You're offline. Pull down to try again when you're back online.", onRetry = {})
    InlineErrorBanner("You're offline. Showing what was last synced.", onRetry = {})
    SkeletonList(rows = 2)
}

/** Setting something up: an empty state with a second action, an option that's taken, and the tag on an example. */
@Composable
fun CatalogSetup() = CatalogPage("Setup") {
    EmptyState(
        "No bills yet", "Add one to track what you pay each month.",
        actionLabel = "Add a bill", onAction = {}, secondActionLabel = "Show suggestions", onSecondAction = {},
    )
    QsListCard {
        OptionRow("Bill: Phone", selected = false, onClick = {}, subtitle = "Fills in Phone", enabled = false, trailing = "In use")
        QsDivider()
        OptionRow("Kids", selected = false, onClick = {})
    }
    ExampleChip("Example")
}

/**
 * Pick-one sheet pattern (category picker): tapping a row commits and closes. No Done button.
 * Selected = check; Suggested = neutral chip, pinned first.
 */
@Composable
fun CatalogSheet() = Column(Modifier.fillMaxSize().background(QsTheme.colors.scrim)) {
    Column(Modifier.weight(1f)) {}
    QsSheetContent(title = "Category", subtitle = "Chipotle · $23.85 · tap to choose", onClose = {}) {
        QsListCard {
            OptionRow("Dining out", selected = false, suggested = true, onClick = {})
            QsDivider()
            OptionRow("Groceries", selected = false, onClick = {})
            QsDivider()
            OptionRow("Entertainment", selected = true, onClick = {})
            QsDivider()
            OptionRow("New category", selected = false, onClick = {}, icon = QsIcons.Plus)
        }
    }
}

/** First-run and feedback components. */
@Composable
fun CatalogFeedback() = CatalogPage("First run & feedback") {
    LinkBankCard(onLink = {})
    LinkBankCard(onLink = {}, preparing = true)
    SkeletonCard()
    QsSnackbarContent("Dining out · Chipotle categorized.", actionLabel = "Undo")
}

/** Retirement's return sliders (0–15% and 0–12% in 0.5% steps) and the person colors. */
@Composable
fun CatalogSliders() = CatalogPage("Sliders & person colors") {
    Caption("Returns")
    ReturnSlider("Before retirement", initialBp = 700, maxBp = 1500)
    ReturnSlider("After retirement", initialBp = 500, maxBp = 1200)
    QsSlider(
        label = "Disabled",
        value = 2.5f,
        valueText = RetirementDisplay.percent(250),
        onValueChange = {},
        valueRange = 0f..12f,
        steps = sliderSteps(0, 1200, 50),
        startLabel = "0%",
        endLabel = "12%",
        enabled = false,
    )
    Caption("Person colors")
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf("Matt", "Kelly").forEachIndexed { slot, name ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PersonSwatch(slot)
                Text(name, style = QsTheme.type.body, color = QsTheme.colors.ink)
            }
        }
    }
}

@Composable
private fun ReturnSlider(label: String, initialBp: Int, maxBp: Int) {
    var bp by remember { mutableFloatStateOf(initialBp / 100f) }
    val text = RetirementDisplay.percent((bp * 100).roundToInt())
    QsSlider(
        label = label,
        value = bp,
        valueText = text,
        onValueChange = { bp = it },
        valueRange = 0f..maxBp / 100f,
        steps = sliderSteps(0, maxBp, 50),
        startLabel = "0%",
        endLabel = RetirementDisplay.percent(maxBp),
        accessibilityValue = "$text a year",
    )
}

private val catalogToday = YearMonth(2026, 12)

/** Month grid inline (the wizard's birth date): months after Dec 2008 (under 18) are off. */
@Composable
fun CatalogMonthPicker() = CatalogPage("Month picker") {
    Caption("Birth month and year")
    var picked by remember { mutableStateOf(YearMonth(2008, 9)) }
    MonthGridPicker(selected = picked, onPick = { picked = it }, isEnabled = { it <= YearMonth(2008, 12) })
}

/** Year in review's month cards: past, current ("so far") and not started; then loading. */
@Composable
fun CatalogMonthAmounts() = CatalogPage("Month amounts") {
    Caption("A year by month")
    val today = kotlinx.datetime.LocalDate(2026, 11, 28)
    val months = (1..12).map { SpendingMonth(YearMonth(2026, it), Money(if (it == 2) 0 else if (it < 12) 1_998_765L / it else 0)) }
    MonthAmountGrid(YearReviewDisplay.model(SpendingYear(2026, months, Money.ZERO, firstYear = 2025), today).months, onOpen = {})
    Caption("Loading")
    MonthAmountGridSkeleton()
}

/** Month grid in a sheet (stop-working editor): months before this month or after withdrawals start are off. */
@Composable
fun CatalogMonthPickerSheet() = Column(Modifier.fillMaxSize().background(QsTheme.colors.scrim)) {
    Column(Modifier.weight(1f)) {}
    var picked by remember { mutableStateOf(YearMonth(2026, 12)) }
    MonthGridPickerSheet(
        title = "Matt stops working",
        subtitle = "Now Dec 2026 · tapping a month saves",
        selected = picked,
        onPick = { picked = it },
        onDismiss = {},
        isEnabled = { it >= catalogToday && it <= YearMonth(2039, 9) },
        asSheet = false,
    ) {
        Text("Latest: Sep 2039, when withdrawals start at 60.", style = QsTheme.type.caption, color = QsTheme.colors.muted)
    }
}

/** QsStepProgress (the Add person wizard), QsStepper (Retirement's withdrawal age and years), the dock's compact slider and the inline confirm dialog. */
@Composable
fun CatalogStepper() = CatalogPage("Stepper & dialog") {
    Caption("Step progress (2 of 5)")
    QsStepProgress(done = 2, total = 5)
    Caption("Stepper")
    var age by remember { mutableStateOf(60) }
    QsStepper(value = age.toString(), label = "Age", onDecrement = { age-- }, onIncrement = { age++ }, canDecrement = age > 56, valueDescription = "$age years old")
    QsStepper(value = "1 yr", label = "Years", onDecrement = {}, onIncrement = {}, canDecrement = false)
    Caption("Compact slider (side label)")
    QsSlider(
        label = "Before retirement",
        value = 7f,
        valueText = "7%",
        onValueChange = {},
        valueRange = 0f..15f,
        steps = sliderSteps(0, 1500, 50),
        sideLabelWidth = 118.dp,
        valueNote = "of 15%",
    )
    Caption("Confirm dialog")
    QsConfirmDialog(
        title = "Delete Matt?",
        body = "Household income drops to \$4,402 a month after tax (spend it down). This can't be undone.",
        confirmLabel = "Delete",
        onConfirm = {},
        onDismiss = {},
        destructive = true,
        inline = true,
    )
}

/** Family: the neutral role chips on a person row, and the invite QR (dark on a light tile in both themes). */
@Composable
fun CatalogFamily() = CatalogPage("Family") {
    Caption("Role chips")
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.qualityspend.app.ui.designsystem.components.RoleChip("You")
        com.qualityspend.app.ui.designsystem.components.RoleChip("Owner")
    }
    Caption("Invite QR code")
    com.qualityspend.app.ui.designsystem.components.QrCodeImage(
        "https://qualityspend.web.app/join?code=K7MP2QXR", "QR code with the invite link",
        Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally),
    )
}

@Composable
fun CatalogPrivacy() = CatalogPage("Hide balances") {
    Caption("Switch with an icon (lines up with NavigationRow icons)")
    QsListCard {
        QsLabeledSwitch(
            "Hide balances", checked = true, onCheckedChange = {},
            description = "Bank balances and retirement amounts stay hidden on this device until you tap the eye.",
            icon = QsIcons.EyeOff, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
        QsDivider()
        NavigationRow("Notifications", {}, icon = QsIcons.Bell, trailing = "Off")
        QsDivider()
        NavigationRow("Rules", {}, icon = QsIcons.Rules, trailing = "3")
    }
    Caption("Bell and BellOff (the notifications banner's muted icon)")
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(QsIcons.Bell, contentDescription = null, tint = QsTheme.colors.ink)
        Icon(QsIcons.BellOff, contentDescription = null, tint = QsTheme.colors.muted)
    }
    Caption("PeekButton: masked (Eye) and peeked (EyeOff)")
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.qualityspend.app.ui.designsystem.components.PeekButton(hidden = true, label = "Show amounts", onClick = {})
        com.qualityspend.app.ui.designsystem.components.PeekButton(hidden = false, label = "Hide amounts", onClick = {})
    }
}

/**
 * BalanceAreaChart (Retirement's stacked bands; the 529 projection's one accent series) with its key, shown and with
 * Hide balances' blank value labels (`yLabelChars` keeps the plot where it was), and MonthGridPicker's example hint.
 */
@Composable
fun CatalogCharts() = CatalogPage("Charts") {
    val c = QsTheme.colors
    val x = (0..8).map { it.toFloat() }
    val tops = listOf(20f, 26f, 33f, 41f, 50f, 38f, 26f, 13f, 0f)
    val series = listOf(com.qualityspend.app.ui.designsystem.components.BalanceSeries(tops, line = c.accent, fill = c.accentSoft))
    val markers = listOf(
        com.qualityspend.app.ui.designsystem.components.BalanceMarker(0f, 20f, c.accent, filled = false),
        com.qualityspend.app.ui.designsystem.components.BalanceMarker(4f, 50f, c.accent, filled = true),
    )
    val xTicks = listOf(com.qualityspend.app.ui.designsystem.components.ChartTick(0f, "2026"), com.qualityspend.app.ui.designsystem.components.ChartTick(8f, "2034"))
    for (hidden in listOf(false, true)) {
        Caption(if (hidden) "Value labels hidden (same plot width)" else "One accent series with markers")
        com.qualityspend.app.ui.designsystem.components.QsCard {
            com.qualityspend.app.ui.designsystem.components.BalanceAreaChart(
                x = x, series = series, yMax = 60f,
                yTicks = listOf(0, 20, 40, 60).map { com.qualityspend.app.ui.designsystem.components.ChartTick(it.toFloat(), if (hidden) "" else "\$${it}K") },
                xTicks = xTicks, xTicksLarge = xTicks, description = "Projected balance", scrub = null, onScrub = {},
                markers = markers, yLabelChars = 5,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                com.qualityspend.app.ui.designsystem.components.ChartKeyItem("Today") { com.qualityspend.app.ui.designsystem.components.MarkerDot(filled = false) }
                com.qualityspend.app.ui.designsystem.components.ChartKeyItem("Draws start") { com.qualityspend.app.ui.designsystem.components.MarkerDot(filled = true) }
            }
        }
    }
    Caption("Month grid with an example hint (not selected)")
    MonthGridPicker(selected = null, onPick = {}, initialYear = 2036, hint = YearMonth(2036, 8), hintLabel = "Example")
}

@Preview(widthDp = 390, heightDp = 844) @Composable private fun P1() = QualitySpendTheme { CatalogButtons() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P2() = QualitySpendTheme { CatalogChips() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P3() = QualitySpendTheme { CatalogRows() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P4() = QualitySpendTheme { CatalogProgress() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P5() = QualitySpendTheme { CatalogInputs() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P6() = QualitySpendTheme { CatalogStates() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P7() = QualitySpendTheme(darkTheme = true) { CatalogRows() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P8() = QualitySpendTheme { CatalogSliders() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P9() = QualitySpendTheme { CatalogMonthPicker() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P10() = QualitySpendTheme { CatalogMonthPickerSheet() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P11() = QualitySpendTheme { CatalogStepper() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P12() = QualitySpendTheme { CatalogFamily() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P13() = QualitySpendTheme { CatalogPrivacy() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P14() = QualitySpendTheme { CatalogCharts() }
@Preview(widthDp = 390, heightDp = 844) @Composable private fun P15() = QualitySpendTheme { CatalogMonthAmounts() }
