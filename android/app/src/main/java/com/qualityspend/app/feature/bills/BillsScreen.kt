package com.qualityspend.app.feature.bills

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.LocalSnackbarClearance
import com.qualityspend.app.ui.designsystem.components.QsAnimatedVisibility
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.TalkBackFocus
import com.qualityspend.app.ui.designsystem.components.rememberTalkBackFocus
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BillsEditButton
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillSuggestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

/**
 * Budgets › Bills: the month's bill cards in their fixed places (two across; one at large text), withholding, and the month's
 * math once there's a "Balance before". Tapping a card opens its sheet. A section's Edit button opens its tools (suggestions
 * and add buttons) between its header and its cards; without cards they show by themselves. Goes inside the Budgets scroll
 * column, under the month switcher.
 */
@Composable
fun BillsContent(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    when {
        state.loading -> SkeletonList(rows = 6)
        state.error != null -> ErrorState(state.error, onRetry = { onAction(BillsAction.Retry) })
        else -> {
            val focus = rememberTalkBackFocus()
            val places = remember { BillsPlaces(focus) }
            val billTools = toolsMotion(state, state.sections.bills.tools)
            val withholdingTools = toolsMotion(state, state.sections.withholding.tools)
            RevealCard(state, places, listOf(billTools, withholdingTools), onAction)
            MoveFocus(state, focus, onAction)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BillsSection(state, onAction, places, billTools)
                // A past month's lock sits above Withholding (it also locks withholding and "Balance before").
                if (state.lockable) LockButton(state, onAction)
                if (state.sections.withholding.shown) WithholdingSection(state, onAction, places, withholdingTools)
                if (!state.locked) BalanceBeforeField(state, onAction)
                // The math needs this month's "Balance before" (imported months have one; new months, once it's typed).
                if (state.balanceBefore != null && state.left != null) {
                    MonthMath(state.balanceBefore, state.billsTotal, state.withholdingTotal, state.left, state.leftNegative)
                }
            }
        }
    }
}

/** Reports when Bills leaves the screen (another side of Budgets, another tab), but not when the activity is rebuilt. */
@Composable
internal fun BillsVisit(onLeft: () -> Unit) {
    val activity = LocalActivity.current
    val left by rememberUpdatedState(onLeft)
    DisposableEffect(activity) { onDispose { if (activity?.isChangingConfigurations != true) left() } }
}

private const val ADD_BILL = "add-bill"
private const val SUGGESTED = "suggested"
private fun cardFocus(key: String) = "card-$key"
private fun suggestionKey(key: String) = "suggestion-$key"

/** How long a section's tools take to open and close. */
private const val TOOLS_MS = 200

// ---------- Showing a card that was just added

private class CardPlace {
    val requester = BringIntoViewRequester()
    var size = IntSize.Zero
}

/** Where the cards are, by [BillsUiState.cardKey], so a card that's saved while the page scrolls to it keeps its place. */
private class BillsPlaces(val focus: TalkBackFocus) {
    private val cards = HashMap<String, CardPlace>()

    fun card(key: String): Modifier {
        val place = cards.getOrPut(key) { CardPlace() }
        return Modifier.onSizeChanged { place.size = it }.bringIntoViewRequester(place.requester).then(focus.target(cardFocus(key)))
    }

    /** Scrolls just far enough to show the whole card, with [below] px free under it. */
    suspend fun show(key: String, below: Int) {
        val place = cards[key] ?: return
        place.requester.bringIntoView(Rect(0f, 0f, place.size.width.toFloat(), (place.size.height + below).toFloat()))
    }
}

/** A section's tools opening and closing. Another month's show at once. */
@Composable
private fun toolsMotion(state: BillsUiState, visible: Boolean): MutableTransitionState<Boolean> =
    remember(state.monthTitle) { MutableTransitionState(visible) }.apply { targetState = visible }

/** Once an add's sheet has closed: the page goes to the new card, and TalkBack too. */
@Composable
private fun RevealCard(state: BillsUiState, places: BillsPlaces, tools: List<MutableTransitionState<Boolean>>, onAction: (BillsAction) -> Unit) {
    val clearance = LocalSnackbarClearance.current
    val message by rememberUpdatedState(state.message)
    val motion by rememberUpdatedState(tools)
    LaunchedEffect(state.revealCard) {
        val key = state.revealCard ?: return@LaunchedEffect
        // The tools open first, or the page would stop short; and the add's message has to be there to stay clear of it.
        snapshotFlow { message == null && motion.all { it.isIdle } }.first { it }
        repeat(SETTLE_FRAMES) { withFrameNanos { } }
        try {
            places.show(key, clearance.covered)
        } catch (e: CancellationException) {
            // A drag stopped the scroll: the page is where the person wants it.
            currentCoroutineContext().ensureActive()
        } finally {
            onAction(BillsAction.CardRevealed(key))
        }
        places.focus.moveTo(cardFocus(key))
    }
}

/** For the snackbar and the opened tools to be laid out. */
private const val SETTLE_FRAMES = 4

@Composable
private fun MoveFocus(state: BillsUiState, focus: TalkBackFocus, onAction: (BillsAction) -> Unit) {
    val shown = state.sections.bills.suggestions
    LaunchedEffect(state.focus, shown) {
        val key = when (val to = state.focus) {
            null -> return@LaunchedEffect
            // Nothing to go to until the month has them again.
            BillsFocus.Suggested -> if (shown) SUGGESTED else return@LaunchedEffect
            is BillsFocus.Suggestion -> if (shown && state.suggestions.any { it.key == to.key }) suggestionKey(to.key) else ADD_BILL
        }
        focus.moveTo(key)
        onAction(BillsAction.FocusMoved)
    }
}

// ---------- Sections

/** A section's tools, under its header. While they close they stay as they were. [apart]: cards follow. */
@Composable
private fun <T> ColumnScope.Tools(motion: MutableTransitionState<Boolean>, now: T, apart: Boolean, content: @Composable ColumnScope.(T) -> Unit) {
    val last = remember(motion) { arrayOf<Any?>(now) }
    if (motion.targetState) last[0] = now
    key(motion) {
        QsAnimatedVisibility(motion, TOOLS_MS) {
            @Suppress("UNCHECKED_CAST")
            Column(Modifier.padding(top = 4.dp, bottom = if (apart) 8.dp else 0.dp), Arrangement.spacedBy(12.dp)) { content(last[0] as T) }
        }
    }
}

@Composable
private fun Cards(cards: List<BillCardModel>, state: BillsUiState, onAction: (BillsAction) -> Unit, places: BillsPlaces) {
    Box(Modifier.padding(top = 4.dp)) {
        BillGrid(cards) { card ->
            BillCardView(card, Modifier.weight(1f).then(places.card(state.cardKey(card.typeId))), onOpen = { onAction(BillsAction.Open(card.typeId)) })
        }
    }
}

@Composable
private fun BillsSection(state: BillsUiState, onAction: (BillsAction) -> Unit, places: BillsPlaces, motion: MutableTransitionState<Boolean>) {
    val focus = places.focus
    val section = state.sections.bills
    val addBill = { onAction(BillsAction.OpenAdd(BillKind.Bill)) }
    val showSuggestions = { onAction(BillsAction.ShowSuggestions) }
    val cards = state.bills.isNotEmpty()
    Column {
        SectionTotal(
            stringResource(R.string.bills_section), state.billsTotal.takeIf { cards },
            infoLabel = stringResource(R.string.bills_about_cards_a11y), onInfo = { onAction(BillsAction.OpenHint(BillsHint.Cards)) },
            kind = BillKind.Bill, button = section.button, onToggle = { onAction(BillsAction.ToggleEditing(BillKind.Bill)) },
        )
        Tools(motion, section to state.suggestions, apart = cards) { (shown, suggestions) ->
            if (shown.suggestions) Suggestions(suggestions, onAction, focus)
            Column {
                if (shown.addBill) {
                    QsSecondaryButton(
                        stringResource(R.string.bills_add_bill), addBill,
                        icon = QsIcons.Plus, modifier = focus.target(ADD_BILL).fillMaxWidth(),
                    )
                }
                if (shown.showSuggestions) QsTextButton(stringResource(R.string.bills_show_suggestions), showSuggestions, Modifier.align(Alignment.CenterHorizontally))
            }
            if (shown.tapACard) HelperText(BillsText.TAP_A_CARD)
        }
        if (cards) Cards(state.bills, state, onAction, places)
        section.empty?.let { empty ->
            val past = state.emptyPastTitle
            EmptyState(
                title = past ?: stringResource(R.string.bills_empty_title),
                body = stringResource(if (past != null) R.string.bills_empty_past_body else R.string.bills_empty_body),
                modifier = Modifier.padding(top = 4.dp),
                icon = FeatureIcons.Card,
                actionLabel = if (empty.addBill) stringResource(R.string.bills_add_bill) else null,
                onAction = addBill,
                secondActionLabel = if (empty.showSuggestions) stringResource(R.string.bills_show_suggestions) else null,
                onSecondAction = showSuggestions,
                actionModifier = focus.target(ADD_BILL),
            )
        }
    }
}

@Composable
private fun Suggestions(suggestions: List<BillSuggestion>, onAction: (BillsAction) -> Unit, focus: TalkBackFocus) {
    val large = isLargeFontScale()
    val skip = stringResource(R.string.bills_skip_suggestions_a11y)
    val heading = @Composable { modifier: Modifier ->
        SectionHeader(
            stringResource(R.string.bills_suggested),
            modifier.then(focus.target(SUGGESTED)).semantics { customActions = listOf(CustomAccessibilityAction(skip) { focus.moveTo(ADD_BILL); true }) },
        )
    }
    val hideAll = @Composable { modifier: Modifier ->
        QsTextButton(
            stringResource(R.string.bills_hide_all),
            onClick = {
                onAction(BillsAction.HideAllSuggestions)
                focus.moveTo(ADD_BILL)
            },
            accessibilityLabel = stringResource(R.string.bills_hide_all_a11y),
            modifier = modifier,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (large) {
            Column(Modifier.padding(top = 16.dp)) {
                heading(Modifier)
                // Its words line up with the heading; the target keeps its padding.
                hideAll(Modifier.offset(x = (-8).dp))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                heading(Modifier.weight(1f))
                hideAll(Modifier.textToEnd())
            }
        }
        BillGrid(suggestions) { s ->
            SuggestedBillCard(
                s,
                onAdd = { onAction(BillsAction.AddSuggestion(s.key)) },
                onHide = {
                    val next = suggestions.getOrNull(suggestions.indexOf(s) + 1)
                    onAction(BillsAction.HideSuggestion(s.key))
                    focus.moveTo(next?.let { suggestionKey(it.key) } ?: ADD_BILL)
                },
                modifier = Modifier.weight(1f).then(focus.target(suggestionKey(s.key))),
            )
        }
    }
}

@Composable
private fun WithholdingSection(state: BillsUiState, onAction: (BillsAction) -> Unit, places: BillsPlaces, motion: MutableTransitionState<Boolean>) {
    val section = state.sections.withholding
    val cards = state.withholding.isNotEmpty()
    Column {
        SectionTotal(
            stringResource(R.string.bills_withholding), state.withholdingTotal.takeIf { cards },
            infoLabel = stringResource(R.string.bills_about_withholding_a11y), onInfo = { onAction(BillsAction.OpenHint(BillsHint.Withholding)) },
            kind = BillKind.Withholding, button = section.button, onToggle = { onAction(BillsAction.ToggleEditing(BillKind.Withholding)) },
        )
        Tools(motion, section, apart = cards) { shown ->
            if (shown.whatItIs) HelperText(stringResource(R.string.bills_withholding_empty))
            if (shown.add) {
                QsSecondaryButton(
                    stringResource(R.string.bills_add_withholding), { onAction(BillsAction.OpenAdd(BillKind.Withholding)) },
                    icon = QsIcons.Plus, modifier = Modifier.fillMaxWidth(),
                )
            }
            if (shown.tapACard) HelperText(BillsText.TAP_A_CARD)
        }
        if (cards) Cards(state.withholding, state, onAction, places)
    }
}

/**
 * A section's title, its ⓘ, its total and its Edit or Done [button]. The total and the button share a second line when they
 * don't fit on the first. TalkBack reads the title with the total as one heading; ⓘ and the button are their own stops.
 */
@Composable
private fun SectionTotal(
    title: String, total: String?, infoLabel: String, onInfo: () -> Unit,
    kind: BillKind, button: BillsEditButton?, onToggle: () -> Unit,
) {
    val c = QsTheme.colors
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, style = QsTheme.type.cardTitle, color = c.ink,
                    modifier = Modifier.weight(1f, fill = false).semantics {
                        heading()
                        if (total != null) contentDescription = "$title, $total"
                    },
                )
                QsIconButton(QsIcons.Info, infoLabel, onInfo, tint = c.muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (total != null) {
                    Text(
                        total, style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = c.ink,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
                if (button != null) EditButton(kind, button, onToggle)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { (titleRow, endRow), constraints ->
        val width = constraints.maxWidth
        val endWidth = endRow.maxIntrinsicWidth(Constraints.Infinity)
        val oneLine = titleRow.maxIntrinsicWidth(Constraints.Infinity) + endWidth <= width
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val start = titleRow.measure(loose)
        val end = endRow.measure(if (oneLine) loose else loose.copy(minWidth = width))
        val height = if (oneLine) maxOf(start.height, end.height) else start.height + end.height
        layout(width, height) {
            if (oneLine) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(width - end.width, (height - end.height) / 2)
            } else {
                start.placeRelative(0, 0)
                end.placeRelative(0, start.height)
            }
        }
    }
}

/** Always as wide as the wider word, so the total doesn't move. TalkBack stays on it and reads its new name. */
@Composable
private fun EditButton(kind: BillKind, button: BillsEditButton, onToggle: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = QsTheme.type.bodyStrong
    val density = LocalDensity.current
    val widest = remember(measurer, style, density) { with(density) { BillsEditButton.entries.maxOf { measurer.measure(BillsText.edit(it), style).size.width }.toDp() } }
    Box(Modifier.textToEnd().widthIn(min = widest + TEXT_BUTTON_PADDING * 2), contentAlignment = Alignment.CenterEnd) {
        QsTextButton(
            BillsText.edit(button), onToggle,
            accessibilityLabel = BillsText.editSpoken(kind, button),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

private val TEXT_BUTTON_PADDING = QsButtonSize.Small.horizontalPadding

/** For a text button at the end of a row: its words, not its padding, end where the row does. The padding past the row still answers a tap. */
private fun Modifier.textToEnd() = layout { measurable, constraints ->
    val past = TEXT_BUTTON_PADDING.roundToPx()
    val button = measurable.measure(constraints.offset(horizontal = past))
    layout(constraints.constrainWidth(button.width - past), button.height) { button.placeRelative(0, 0) }
}

/** A past month's lock: the icon shows the state (closed / open), the text says what a tap does. */
@Composable
private fun LockButton(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    QsSecondaryButton(
        stringResource(if (state.locked) R.string.bills_unlock else R.string.bills_lock, state.monthTitle),
        onClick = { onAction(BillsAction.ToggleLock) },
        icon = if (state.locked) QsIcons.Lock else QsIcons.Unlock,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The month's "Balance before": the person's own snapshot of the account (not the bank's). Saves on the keyboard's
 * Done or when the field loses focus; blank clears it.
 */
@Composable
private fun BalanceBeforeField(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(R.string.bills_balance_before)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The field says its own label.
            FieldLabel(label, Modifier.weight(1f, fill = false).clearAndSetSemantics {})
            QsIconButton(
                QsIcons.Info, stringResource(R.string.bills_about_balance_a11y), { onAction(BillsAction.OpenHint(BillsHint.Balance)) },
                tint = QsTheme.colors.muted,
            )
        }
        QsTextField(
            value = state.balanceText,
            onValueChange = { onAction(BillsAction.EditBalance(it)) },
            label = label,
            showLabel = false,
            placeholder = stringResource(R.string.bills_balance_placeholder),
            prefix = "$",
            numeric = true,
            error = if (state.balanceError) stringResource(R.string.bills_amount_error) else null,
            onImeAction = { onAction(BillsAction.SaveBalance) },
            modifier = Modifier.onFocusChanged { f ->
                if (focused && !f.isFocused) onAction(BillsAction.SaveBalance)
                focused = f.isFocused
            },
        )
        Text(stringResource(R.string.bills_balance_help), style = QsTheme.type.caption, color = QsTheme.colors.muted)
    }
}
