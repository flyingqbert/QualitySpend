package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.platform.LocalDensity
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import androidx.compose.ui.draw.rotate
import com.qualityspend.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import com.qualityspend.shared.display.BulkDisplay
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/** Everything a transaction row shows, already formatted (moved to `shared` so iOS uses the same mapper). */
typealias TransactionRowModel = com.qualityspend.shared.display.TransactionRowModel

/**
 * Merchant row from m-transactions: merchant (15/500), then chips (category, Pending, Needs review,
 * Split · 2, labels), amount on the right (tabular; muted when pending), chevron when tappable.
 * The whole row is one TalkBack node ("Chipotle, Dining out, Needs review, $23.85").
 * Use inside a [QsListCard] with [QsDivider]s between rows. On real screens pass [onClick] for every
 * row (even chevron-less ones need to open to recategorize, label or add a note).
 *
 * [selected] not null: selecting. The row is a checkbox ([onClick] toggles it); its box takes exactly the width the chevron
 * gives up, so no text rewraps and the row keeps its height. [onLongClick] starts selecting (TalkBack: "Select").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionRow(
    model: TransactionRowModel,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val c = QsTheme.colors
    val clickLabel = if (model.needsReview) "Categorize" else "Open details"
    // A row already here when selecting starts fades its box in; one scrolled to later just has it.
    val hereBefore = remember { selected == null }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(
                when {
                    onClick == null -> Modifier
                    selected != null -> Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })
                    // The caller plays the long press's haptic (QsHaptics follows the app's own few).
                    onLongClick != null -> Modifier.combinedClickable(
                        role = Role.Button, onClickLabel = clickLabel, onLongClickLabel = BulkDisplay.SELECT, onLongClick = onLongClick,
                        hapticFeedbackEnabled = false, onClick = onClick,
                    )
                    else -> Modifier.clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
                },
            )
            .semantics(mergeDescendants = true) {}
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selected != null) {
            // At large text rows get tall: the box stays with the merchant's (first) line.
            val firstLine = with(LocalDensity.current) { QsTheme.type.bodyMedium.lineHeight.toDp() }
            Box(
                (if (hereBefore) Modifier.qsFadeIn() else Modifier)
                    .width(ROW_END_SLOT)
                    .then(if (isLargeFontScale()) Modifier.align(Alignment.Top).height(firstLine) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(checkedColor = c.accent, uncheckedColor = c.muted, checkmarkColor = c.onAccent),
                    modifier = Modifier.requiredSize(20.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column {
                Text(model.merchant, style = QsTheme.type.bodyMedium, color = c.ink)
                model.splitCategories?.let { split ->
                    Text(split, style = QsTheme.type.caption, color = c.muted)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (model.splitCount >= 2) {
                    SplitChip(model.splitCount)
                } else {
                    CategoryChip(model.category, uncategorized = model.uncategorized)
                }
                if (model.pending) PendingChip()
                if (model.needsReview) NeedsReviewChip()
                model.paidFrom?.let { PaidFromChip(it) }
                model.labels.forEach { LabelChip(it) }
            }
            model.note?.takeIf { it.isNotBlank() }?.let { note ->
                Text(
                    // One line: a multi-line note shows its first line(s) joined, then "…".
                    note.lines().filter { it.isNotBlank() }.joinToString(" ").trim(),
                    style = QsTheme.type.caption,
                    color = c.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MoneyText(model.amount, muted = model.pending)
        when {
            selected != null -> {}
            onClick != null -> Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(ROW_END_SLOT))
            else -> Spacer(Modifier.width(ROW_END_SLOT))
        }
    }
}

/** A transaction row's chevron, or its checkbox while selecting. */
private val ROW_END_SLOT = 18.dp

/**
 * Settings-style navigation row (Accounts: "Rules 3 >", "Manage categories", "Sign out of this device").
 * 48dp min height, leading icon, optional trailing value, chevron when [showChevron].
 *
 * [amount]: money the row is about ("$15.49", "about $84"; Upcoming's rows), drawn like a transaction's amount (ink,
 * tabular, `MoneyText`) before the chevron. At large text ([isLargeFontScale]) it moves under the subtitle, left-aligned,
 * so the title keeps the width. [trailing] stays a muted caption (counts, values), never money.
 */
@Composable
fun NavigationRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailing: String? = null,
    showChevron: Boolean = true,
    trailingIcon: ImageVector = QsIcons.ChevronRight,
    subtitle: String? = null,
    /** Action rows ("+ New category"): accent icon and title. */
    accent: Boolean = false,
    /** Destructive rows ("Delete account"): danger icon and title. Wins over [accent]. */
    destructive: Boolean = false,
    /** What TalkBack says the tap does ("Edit"), when it isn't obvious from the title. */
    onClickLabel: String? = null,
    amount: String? = null,
    /** Replaces what TalkBack reads from the row's texts ("Remove label Kids", where the title is only "Kids"). */
    accessibilityLabel: String? = null,
) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val stackAmount = amount != null && large
    val tint = when {
        destructive -> c.danger
        accent -> c.accent
        else -> c.ink
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .semantics(mergeDescendants = true) { if (accessibilityLabel != null) contentDescription = accessibilityLabel }
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = if (accent && !destructive) QsTheme.type.bodyStrong else QsTheme.type.bodyMedium, color = tint)
            if (subtitle != null) Text(subtitle, style = QsTheme.type.caption, color = c.muted)
            if (stackAmount) MoneyText(amount!!, Modifier.padding(top = 2.dp))
        }
        if (trailing != null) Text(trailing, style = QsTheme.type.caption, color = c.muted)
        if (amount != null && !stackAmount) MoneyText(amount)
        if (showChevron) Icon(trailingIcon, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * A [NavigationRow] that expands in place instead of navigating (Accounts: "Signed-in devices 2 ⌄").
 * The chevron points down when collapsed and up when expanded; TalkBack reads "Expanded"/"Collapsed"
 * and offers "Expand"/"Collapse". [content] shows under the row while [expanded].
 * [subtitle]: a muted caption under the title ("4 browsers · active now"). [contentPadding]: the row's own padding;
 * a nested header (a group inside another expansion) moves its start in so its title lines up with the rows above it.
 * At 1.5× font with a subtitle the chevron stays beside the title's first line while the text wraps.
 *
 * Slots for headers the string params can't draw (the connected banks summary): [leading] replaces [icon] (an
 * [IconTile], a muted icon), [supporting] replaces [subtitle] (a [ConnectionStatusText]); [supporting] top-aligns at
 * 1.5× exactly as [subtitle] does. [accessibilityLabel] replaces what TalkBack reads from the row's texts (one stop,
 * still a button with Expanded/Collapsed); [liveRegion] announces that name politely when it changes ("syncing…").
 *
 * [groupHeading]: a group heading inside a card (Accounts › "Cards and loans"), not a card title. The title is drawn in
 * `groupTitle` (Space Grotesk 600, 14: below the card title), the row is a TalkBack heading, 52dp tall with 16dp
 * above the title, and at 1.5× the [trailing] count moves under the (wrapping) title with the chevron on line 1.
 * Callers draw no hairline between the header and its first row.
 *
 * [below]: drawn under the header whether expanded or not, before [content] (the banks summary's "Sync all banks").
 */
@Composable
fun ExpandableNavigationRow(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailing: String? = null,
    subtitle: String? = null,
    contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 12.dp),
    leading: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    accessibilityLabel: String? = null,
    liveRegion: Boolean = false,
    groupHeading: Boolean = false,
    below: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = QsTheme.colors
    val state = stringResource(if (expanded) R.string.ds_expanded else R.string.ds_collapsed)
    val hasSupporting = subtitle != null || supporting != null
    val largeFont = isLargeFontScale()
    // Group headings at 1.5×: the count goes under the title so the title keeps the width.
    val stackTrailing = groupHeading && largeFont && trailing != null
    val topAligned = largeFont && (hasSupporting || stackTrailing)
    val titleStyle = if (groupHeading) QsTheme.type.groupTitle else QsTheme.type.bodyMedium
    // A group heading whose title wraps (narrow card) gets bottom padding too, so it never touches the line below.
    var titleWraps by remember { mutableStateOf(false) }
    // With an accessibilityLabel the texts are drawn only; the row's name is the label.
    val parts = if (accessibilityLabel != null) Modifier.clearAndSetSemantics {} else Modifier
    // Centers the 18dp chevron on the title's first line when the row is top-aligned.
    val chevronTop = if (topAligned) with(LocalDensity.current) { ((titleStyle.lineHeight.toDp() - 18.dp) / 2).coerceAtLeast(0.dp) } else 0.dp
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (groupHeading) 52.dp else 48.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(if (expanded) R.string.ds_collapse else R.string.ds_expand), onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    stateDescription = state
                    if (groupHeading) heading()
                    if (accessibilityLabel != null) contentDescription = accessibilityLabel
                    if (liveRegion) this.liveRegion = LiveRegionMode.Polite
                }
                .padding(contentPadding)
                .then(
                    if (groupHeading) Modifier.padding(top = 16.dp, bottom = if (stackTrailing || titleWraps) 8.dp else 0.dp)
                    else Modifier.padding(vertical = if (hasSupporting) 8.dp else 0.dp),
                ),
            verticalAlignment = if (topAligned) Alignment.Top else Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                leading != null -> Box(parts) { leading() }
                icon != null -> Icon(icon, contentDescription = null, tint = c.ink, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f).then(parts)) {
                Text(
                    title, style = titleStyle, color = c.ink,
                    onTextLayout = { if (groupHeading) titleWraps = it.lineCount > 1 },
                )
                when {
                    supporting != null -> supporting()
                    subtitle != null -> Text(subtitle, style = QsTheme.type.caption, color = c.muted)
                }
                if (stackTrailing) Text(trailing!!, style = QsTheme.type.caption, color = c.muted, maxLines = 1)
            }
            if (trailing != null && !stackTrailing) Text(trailing, style = QsTheme.type.caption, color = c.muted, modifier = parts)
            Icon(
                QsIcons.ChevronDown, contentDescription = null, tint = c.muted,
                modifier = Modifier.padding(top = chevronTop).size(18.dp).rotate(if (expanded) 180f else 0f),
            )
        }
        below?.invoke(this)
        if (expanded) content()
    }
}

/**
 * One option in a pick-one sheet (category picker). Tapping **commits and dismisses**: no Done
 * button (categorize stays ≤ 2 taps). [selected] = accent check + "Selected" state; [suggested] =
 * a neutral "Suggested" chip (the rule/bank pick, shown first), which is not the same as selected.
 *
 * [enabled] false: it can't be picked, and [trailing] says why ("In use") next to a lock. Muted at full opacity, so it can
 * still be read. [accessibilityLabel] replaces what TalkBack reads from the texts.
 */
@Composable
fun OptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    suggested: Boolean = false,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    trailing: String? = null,
    accessibilityLabel: String? = null,
) {
    val c = QsTheme.colors
    val parts = if (accessibilityLabel != null) Modifier.clearAndSetSemantics {} else Modifier
    val selectedState = stringResource(if (selected) R.string.ds_selected else R.string.ds_not_selected)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {
                stateDescription = selectedState
                if (accessibilityLabel != null) contentDescription = accessibilityLabel
            }
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = c.accent, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f).then(parts)) {
            Text(
                title, style = if (selected) QsTheme.type.bodyStrong else QsTheme.type.bodyMedium,
                color = if (!enabled) c.muted else if (icon != null) c.accent else c.ink,
            )
            if (subtitle != null) Text(subtitle, style = QsTheme.type.caption, color = c.muted)
        }
        if (suggested) SuggestedChip()
        if (!enabled) Icon(QsIcons.Lock, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
        if (trailing != null) Text(trailing, style = QsTheme.type.caption, color = c.muted, modifier = parts)
        if (enabled) Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(QsIcons.Check, contentDescription = null, tint = c.accent, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Checkbox with a label and optional helper line; the whole row toggles (≥ 48dp) and TalkBack reads
 * it as one checkbox ("Always categorize Chipotle as Dining out, checkbox, not checked").
 *
 * [amount]: money the row is about ("$612,400.12"), tabular ink after the text; at `isLargeFontScale()` it moves under
 * the description. [inCard]: list-card padding (the box lines up 16dp in, like other rows in a [QsListCard]).
 * [onCheckedChange] null: a read-only row with no box (what a family member sees), still one TalkBack stop.
 * [accessibilityLabel] replaces what TalkBack reads from the texts (the state is still announced); [customActions]
 * adds TalkBack actions ("Move to Matt").
 */
@Composable
fun QsCheckboxRow(
    text: String,
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    description: String? = null,
    amount: String? = null,
    inCard: Boolean = false,
    accessibilityLabel: String? = null,
    customActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val c = QsTheme.colors
    val stackAmount = amount != null && isLargeFontScale()
    val interaction = if (onCheckedChange != null) {
        Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(interaction)
            .semantics(mergeDescendants = true) {
                if (accessibilityLabel != null) contentDescription = accessibilityLabel
                if (customActions.isNotEmpty()) this.customActions = customActions
            }
            .padding(
                start = if (inCard && onCheckedChange != null) 4.dp else if (inCard) 16.dp else 0.dp,
                end = if (inCard) 16.dp else 0.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = if (stackAmount) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onCheckedChange != null) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(checkedColor = c.accent, uncheckedColor = c.muted, checkmarkColor = c.onAccent),
                modifier = Modifier.padding(12.dp),
            )
        }
        Column(Modifier.weight(1f).padding(vertical = if (inCard) 8.dp else 0.dp)) {
            Text(text, style = QsTheme.type.bodyMedium, color = c.ink)
            if (description != null) Text(description, style = QsTheme.type.caption, color = c.muted)
            if (stackAmount) MoneyText(amount!!, Modifier.padding(top = 2.dp))
        }
        if (amount != null && !stackAmount) MoneyText(amount, Modifier.padding(start = 8.dp))
    }
}
