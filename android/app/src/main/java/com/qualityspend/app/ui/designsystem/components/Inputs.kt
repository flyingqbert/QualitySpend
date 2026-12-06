package com.qualityspend.app.ui.designsystem.components

import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/** Search box from m-transactions: 48dp, search icon, placeholder, clear button when non-empty. */
@Composable
fun QsSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search merchant, note or label",
    label: String = "Search transactions",
    onSearch: () -> Unit = {},
) {
    val c = QsTheme.colors
    val shape = QsTheme.shapes.control
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = label },
        singleLine = true,
        textStyle = QsTheme.type.body.copy(color = c.ink),
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        decorationBox = { inner ->
            Row(
                Modifier
                    .clip(shape)
                    .background(c.surface)
                    .border(if (focused) 2.dp else 1.dp, if (focused) c.accent else c.hairline, shape)
                    .heightIn(min = 48.dp)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(QsIcons.Search, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = QsTheme.type.body, color = c.muted, maxLines = 1)
                    inner()
                }
                if (value.isNotEmpty()) {
                    QsIconButton(QsIcons.Close, contentDescription = "Clear search", onClick = { onValueChange("") }, tint = c.muted)
                }
            }
        },
    )
}

/**
 * Text input with a visible label above (m-txn-detail "Note", m-split "Amount").
 * [prefix] renders inside the box ("$" for money); [numeric] right-aligns with tabular figures.
 *
 * TalkBack announces [label] as the field's name (the visible label itself is hidden from
 * accessibility so it isn't read twice). Borders: hairline at rest, 2dp accent when focused,
 * 2dp ink with an error line below when [error] is set (orange is reserved, R1 §1).
 *
 * [keyboardType] overrides the default (Decimal when [numeric], else Text); use
 * `KeyboardType.Email` + [contentType] `ContentType.EmailAddress` + `autoCorrect = false` for email.
 *
 * The keyboard's action runs [onImeAction] and then the default for [imeAction]: Next moves to the next field,
 * Done hides the keyboard. So a form's last field passes a "save if valid" lambda; when it isn't valid the
 * keyboard still goes away and the field errors stay in view.
 */
@Composable
fun QsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    prefix: String? = null,
    numeric: Boolean = false,
    showLabel: Boolean = true,
    error: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    keyboardType: KeyboardType? = null,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    autoCorrect: Boolean = true,
    /** Autofill hint, e.g. `ContentType.EmailAddress`. */
    contentType: ContentType? = null,
    /** Snapshot/preview only: draw the focused border without real focus. */
    showFocused: Boolean = false,
    /**
     * False: [error] still draws the error border and is read by TalkBack, but its words aren't shown
     * under this field (a narrow field inside a sentence, "On day [1] of the month"; the caller shows them).
     */
    showErrorText: Boolean = true,
    /**
     * Fewest taps: take focus and show the keyboard once, when the field first appears. Use it for the first field
     * when creating something (or its first empty required field), or on a screen whose sole purpose is entering
     * values (Edit budgets); not when editing an existing item in a general-purpose form. A value
     * already there is selected, so typing replaces it. Skipped in previews and Paparazzi.
     */
    autoFocus: Boolean = false,
) {
    val c = QsTheme.colors
    val shape = QsTheme.shapes.control
    var focused by remember { mutableStateOf(false) }
    // Opens with the cursor at the end (the String overload starts it at 0); a value changed from outside does the same.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    val focusRequester = remember { FocusRequester() }
    if (autoFocus && !LocalInspectionMode.current) {
        val keyboard = LocalSoftwareKeyboardController.current
        val current by rememberUpdatedState(value)
        // Unit key: focuses once per composition of this field (not again on recomposition or when the value changes).
        LaunchedEffect(Unit) {
            val atStart = current
            // After a sheet's enter animation, so the keyboard doesn't fight it.
            delay(AutoFocusDelayMillis)
            // Select what's there so typing replaces it, unless the user already typed during the delay.
            if (current == atStart) field = TextFieldValue(current, TextRange(0, current.length))
            // The sheet may have closed (or the modifier not be attached yet): then just don't focus.
            if (runCatching { focusRequester.requestFocus() }.isSuccess) keyboard?.show()
        }
    }
    val (borderWidth, borderColor) = when {
        error != null -> 2.dp to c.ink
        focused || showFocused -> 2.dp to c.accent
        else -> 1.dp to c.hairline
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showLabel) FieldLabel(label, Modifier.clearAndSetSemantics {})
        BasicTextField(
            value = shown,
            onValueChange = {
                field = it
                if (it.text != value) onValueChange(it.text)
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    contentDescription = label
                    if (error != null) stateDescription = error
                    if (contentType != null) this.contentType = contentType
                },
            singleLine = true,
            textStyle = (if (numeric) QsTheme.type.body.copy(fontFeatureSettings = "tnum", textAlign = TextAlign.End) else QsTheme.type.body)
                .copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType ?: if (numeric) KeyboardType.Decimal else KeyboardType.Text,
                imeAction = imeAction,
                capitalization = capitalization,
                autoCorrectEnabled = autoCorrect,
            ),
            keyboardActions = KeyboardActions(onAny = {
                onImeAction()
                defaultKeyboardAction(imeAction)
            }),
            decorationBox = { inner ->
                Row(
                    Modifier
                        .clip(shape)
                        .background(c.surface)
                        .border(borderWidth, borderColor, shape)
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (prefix != null) Text(prefix, style = QsTheme.type.body, color = c.muted)
                    Box(Modifier.weight(1f), contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart) {
                        if (value.isEmpty() && placeholder != null) Text(placeholder, style = QsTheme.type.body, color = c.muted)
                        inner()
                    }
                }
            },
        )
        // Field errors are ink + icon: orange is reserved for over budget / needs re-auth (R1 §1).
        if (error != null && showErrorText) FieldError(error)
    }
}

/** How long [QsTextField]'s `autoFocus` waits: a bottom sheet's enter animation. */
private const val AutoFocusDelayMillis = 300L

/** A field's error line: ink + warning icon (orange is reserved, R1 §1). For groups without their own field too. */
@Composable
fun FieldError(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(QsIcons.Warning, contentDescription = null, tint = QsTheme.colors.ink, modifier = Modifier.size(14.dp))
        Text(text, style = QsTheme.type.captionMedium, color = QsTheme.colors.ink)
    }
}

/**
 * Filter chip (m-transactions filter row): 48dp pill. Selected = accent fill + check icon + white text.
 * [dropdown] adds a chevron for chips that open a picker ("Category", "Account").
 */
@Composable
fun QsFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    dropdown: Boolean = false,
    /** `Role.Checkbox` for filters that narrow a list (announced as checked / not checked); default is a view tab. */
    role: Role? = null,
) {
    val c = QsTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics {
                if (role == Role.Checkbox) {
                    toggleableState = ToggleableState(selected)
                } else {
                    this.selected = selected
                }
                this.role = role ?: if (dropdown) Role.DropdownList else Role.Tab
            },
        shape = QsTheme.shapes.pill,
        color = if (selected) c.accent else c.surface,
        contentColor = if (selected) c.onAccent else c.ink,
        border = BorderStroke(1.dp, if (selected) c.accent else c.hairline),
    ) {
        Row(
            Modifier.padding(PaddingValues(horizontal = 14.dp, vertical = 8.dp)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val leading = if (selected) QsIcons.Check else icon
            if (leading != null) Icon(leading, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(text, style = if (selected) QsTheme.type.labelStrong else QsTheme.type.label, maxLines = 1)
            if (dropdown) Icon(QsIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * Toggle chip for labels on the detail/split screens. Off: surface + hairline + tag icon.
 * On: accent-soft fill + accent border + check icon. 48dp target; TalkBack says "Kids, selected".
 */
@Composable
fun QsToggleChip(
    text: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = QsIcons.Tag,
) {
    val c = QsTheme.colors
    val shape = QsTheme.shapes.pill
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (checked) c.accentSoft else c.surface)
            .border(1.dp, if (checked) c.accent else c.hairline, shape)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val tint = if (checked) c.accent else c.ink
        Icon(if (checked) QsIcons.Check else icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, style = if (checked) QsTheme.type.labelStrong else QsTheme.type.label, color = tint)
    }
}

/**
 * A form field that opens a picker instead of taking text (split line's category, a rule's category):
 * control shape, hairline border, the current [value] and a chevron. [placeholder] = nothing chosen yet
 * (muted text). [error] = 2dp ink border and a TalkBack state; the caller shows the words below.
 * TalkBack reads "[label], [value]".
 */
@Composable
fun QsSelectField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: Boolean = false,
    error: String? = null,
) {
    val c = QsTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
            contentDescription = "$label, $value"
            if (error != null) stateDescription = error
        },
        shape = QsTheme.shapes.control,
        color = c.surface,
        border = BorderStroke(if (error != null) 2.dp else 1.dp, if (error != null) c.ink else c.hairline),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = QsTheme.type.body, color = if (placeholder) c.muted else c.ink, modifier = Modifier.weight(1f))
            Icon(QsIcons.ChevronDown, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
        }
    }
}

/** Dashed "+ Add label" style chip (an action, not a toggle). */
@Composable
fun QsAddChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(QsTheme.shapes.pill)
            .dashedBorder(c.muted, 100.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(QsIcons.Plus, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
        Text(text, style = QsTheme.type.labelStrong, color = c.accent)
    }
}

/** Themed switch colors: accent track when on; muted outline when off (never color alone — the label says what it is). */
@Composable
fun qsSwitchColors() = QsTheme.colors.let { c ->
    SwitchDefaults.colors(
        checkedThumbColor = c.onAccent,
        checkedTrackColor = c.accent,
        checkedBorderColor = c.accent,
        checkedIconColor = c.accent,
        uncheckedThumbColor = c.muted,
        uncheckedTrackColor = c.surface,
        uncheckedBorderColor = c.muted,
        uncheckedIconColor = c.surface,
        // Disabled (e.g. rollover on a no-budget row): the unchecked look, faded like disabled buttons.
        disabledUncheckedThumbColor = c.muted.copy(alpha = 0.45f),
        disabledUncheckedTrackColor = c.surface,
        disabledUncheckedBorderColor = c.hairline,
        disabledUncheckedIconColor = c.surface,
        disabledCheckedThumbColor = c.onAccent,
        disabledCheckedTrackColor = c.accent.copy(alpha = 0.45f),
        disabledCheckedBorderColor = c.accent.copy(alpha = 0.0f),
        disabledCheckedIconColor = c.accent.copy(alpha = 0.45f),
    )
}

/**
 * A switch with its label; the whole row is one toggle target (48dp) so TalkBack reads
 * "Rollover for Groceries, switch, on". Pass [label] even if the visible text is shorter
 * (e.g. visible "Rollover", label "Rollover for Groceries") via [accessibilityLabel].
 */
@Composable
fun QsLabeledSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    accessibilityLabel: String? = null,
    showLabel: Boolean = true,
    enabled: Boolean = true,
    /** Replaces TalkBack's "on"/"off", e.g. to say why a disabled switch can't change. */
    stateDescription: String? = null,
    /** Leading 20dp icon (decorative), lining up with [NavigationRow] icons in a settings list. */
    icon: ImageVector? = null,
) {
    Row(
        modifier
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .then(if (accessibilityLabel != null) Modifier.semantics { contentDescription = accessibilityLabel } else Modifier)
            .then(if (stateDescription != null) Modifier.semantics { this.stateDescription = stateDescription } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = QsTheme.colors.ink, modifier = Modifier.size(20.dp))
        if (showLabel) {
            Column(Modifier.weight(1f)) {
                Text(label, style = QsTheme.type.bodyMedium, color = QsTheme.colors.ink)
                if (description != null) Text(description, style = QsTheme.type.caption, color = QsTheme.colors.muted)
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = qsSwitchColors())
    }
}

