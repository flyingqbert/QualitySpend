package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.theme.LocalStaticVisuals
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.icons.QsIcons

/** Button sizes. Every size keeps a ≥ 48dp touch target. */
enum class QsButtonSize(val minHeight: Dp, val horizontalPadding: Dp) {
    /** Full-width primary actions ("Mark reviewed", "Continue with Google"): 52dp. */
    Large(52.dp, 20.dp),
    /** Standard: 48dp. */
    Medium(48.dp, 16.dp),
    /** Compact inline actions ("Sync now", "Sign out" in a list): 48dp tall, tighter padding. */
    Small(48.dp, 12.dp),
}

@Composable
private fun QsButtonBase(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    loading: Boolean,
    container: Color,
    content: Color,
    border: BorderStroke?,
    size: QsButtonSize,
    textStyle: TextStyle,
    icon: ImageVector?,
    text: String,
    accessibilityLabel: String?,
    loadingText: String? = null,
    disabledAlpha: Float = 0.45f,
    textAlign: TextAlign = TextAlign.Center,
    logo: Painter? = null,
) {
    val alpha = if (enabled) 1f else disabledAlpha
    Surface(
        onClick = { if (!loading) onClick() },
        modifier = modifier
            .defaultMinSize(minHeight = size.minHeight)
            .semantics {
                if (accessibilityLabel != null) contentDescription = if (loading && loadingText != null) loadingText else accessibilityLabel
                if (loadingText != null) liveRegion = LiveRegionMode.Polite
                if (loading) {
                    stateDescription = "In progress"
                    disabled()
                }
            },
        enabled = enabled,
        shape = QsTheme.shapes.control,
        color = container.copy(alpha = container.alpha * alpha),
        contentColor = content.copy(alpha = alpha),
        border = border,
    ) {
        Row(
            Modifier.padding(PaddingValues(horizontal = size.horizontalPadding)),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ButtonContent(loading, icon, if (loading && loadingText != null) loadingText else text, textStyle, textAlign, logo)
        }
    }
}

@Composable
private fun RowScope.ButtonContent(
    loading: Boolean,
    icon: ImageVector?,
    text: String,
    textStyle: TextStyle,
    textAlign: TextAlign = TextAlign.Center,
    logo: Painter? = null,
) {
    if (loading) {
        if (LocalInspectionMode.current || LocalStaticVisuals.current) {
            // Previews/Paparazzi: a determinate frame (the indeterminate one renders as a stray arc).
            CircularProgressIndicator(progress = { 0.7f }, modifier = Modifier.size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        } else {
            CircularProgressIndicator(Modifier.size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        }
    } else if (logo != null) {
        // A brand mark in its own colors (Google's G): never tinted, and faded like the rest when disabled.
        Image(logo, contentDescription = null, modifier = Modifier.size(20.dp), alpha = LocalContentColor.current.alpha)
    } else if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
    }
    Text(text, style = textStyle, textAlign = textAlign, modifier = Modifier.padding(vertical = 12.dp))
}

/** Filled accent button. One per screen: the main action ("Mark reviewed", "Save split", "Fix connection"). */
@Composable
fun QsPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    size: QsButtonSize = QsButtonSize.Large,
    accessibilityLabel: String? = null,
    /** Replaces [text] while [loading] ("Syncing…", "Opening Plaid…"); also announced. */
    loadingText: String? = null,
    /** Confirms something that can't be undone ("Delete my account"): danger fill instead of accent. */
    destructive: Boolean = false,
) {
    val c = QsTheme.colors
    QsButtonBase(
        onClick, modifier, enabled, loading, if (destructive) c.danger else c.accent, if (destructive) c.onDanger else c.onAccent, null, size,
        if (size == QsButtonSize.Large) QsTheme.type.button else QsTheme.type.bodyStrong, icon, text, accessibilityLabel, loadingText,
    )
}

/**
 * Surface + hairline button. [emphasis] = accent text ("Link another account", "Edit budgets");
 * otherwise ink text ("Sync now", "Sign out", "Continue with Google").
 */
@Composable
fun QsSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    emphasis: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    size: QsButtonSize = QsButtonSize.Medium,
    accessibilityLabel: String? = null,
    /** Replaces [text] while [loading] ("Syncing…", "Opening Plaid…"); also announced. */
    loadingText: String? = null,
    /** A multicolor brand mark drawn as is, in place of [icon] ("Continue with Google"'s G). */
    logo: Painter? = null,
    /** A quieter label and icon: muted instead of ink (a suggested bill's Add). Ignored with [emphasis]. */
    muted: Boolean = false,
) {
    val c = QsTheme.colors
    val style = when (size) {
        QsButtonSize.Large -> QsTheme.type.button
        QsButtonSize.Medium -> if (emphasis) QsTheme.type.bodyStrong else QsTheme.type.bodyMedium
        QsButtonSize.Small -> QsTheme.type.label
    }
    QsButtonBase(
        onClick, modifier, enabled, loading, c.surface, if (emphasis) c.accent else if (muted) c.muted else c.ink,
        BorderStroke(1.dp, c.hairline), size, style, icon, text, accessibilityLabel, loadingText, logo = logo,
    )
}

/** Ink-filled button ("Continue with Apple"). */
@Composable
fun QsInkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    accessibilityLabel: String? = null,
    /** Replaces [text] while [loading] ("Syncing…", "Opening Plaid…"); also announced. */
    loadingText: String? = null,
) {
    val c = QsTheme.colors
    QsButtonBase(
        onClick, modifier, enabled, loading, c.inverse, c.onInverse, BorderStroke(1.dp, c.inverse),
        QsButtonSize.Large, QsTheme.type.button, icon, text, accessibilityLabel, loadingText,
    )
}

/** Borderless text button ("Add split line" in accent, "Remove split" in muted). */
@Composable
fun QsTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    muted: Boolean = false,
    enabled: Boolean = true,
    accessibilityLabel: String? = null,
    /**
     * While disabled, show muted text at full opacity instead of faded accent: for labels that
     * carry information while waiting ("Resend in 0:24").
     */
    mutedWhenDisabled: Boolean = false,
    /** Confirms something that can't be undone ("Delete" in a confirm dialog): danger text. Wins over [muted]. */
    destructive: Boolean = false,
    /** A link that leads a card's text (Overview's Spent card): wrapped lines start under the first, not centered. */
    textAlign: TextAlign = TextAlign.Center,
) {
    val c = QsTheme.colors
    val quiet = !enabled && mutedWhenDisabled
    val tint = when {
        destructive -> c.danger
        muted || quiet -> c.muted
        else -> c.accent
    }
    QsButtonBase(
        onClick, modifier, enabled, false, Color.Transparent, tint, null,
        QsButtonSize.Small, if (muted) QsTheme.type.label else QsTheme.type.bodyStrong, icon, text, accessibilityLabel,
        disabledAlpha = if (mutedWhenDisabled) 1f else 0.45f,
        textAlign = textAlign,
    )
}

/** Icon-only button (48dp). [contentDescription] is required: it is the button's only label. */
@Composable
fun QsIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    tint: Color = QsTheme.colors.ink,
    enabled: Boolean = true,
) {
    val c = QsTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.size(48.dp).semantics { this.contentDescription = contentDescription },
        enabled = enabled,
        shape = QsTheme.shapes.control,
        color = if (outlined) c.surface else Color.Transparent,
        contentColor = tint,
        border = if (outlined) BorderStroke(1.dp, c.hairline) else null,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            }
        }
    }
}

/**
 * Hide balances: the one peek control of a group of masked amounts (48dp, muted like a chevron). [hidden] shows the Eye
 * (tap shows the real amounts for a few seconds); a peeked group shows EyeOff (tap masks it again). [label] says which:
 * "Show balance for BCU Visa Signature ••4417" / "Hide amounts".
 */
@Composable
fun PeekButton(hidden: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    QsIconButton(
        if (hidden) QsIcons.Eye else QsIcons.EyeOff,
        contentDescription = label,
        onClick = onClick,
        modifier = modifier,
        tint = QsTheme.colors.muted,
    )
}
