package com.qualityspend.app.ui.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Radii from the visual language: 12 cards, 8 controls, pill chips. */
@Immutable
data class QsShapes(
    val card: RoundedCornerShape = RoundedCornerShape(12.dp),
    val control: RoundedCornerShape = RoundedCornerShape(8.dp),
    val pill: RoundedCornerShape = RoundedCornerShape(percent = 50),
    val sheet: RoundedCornerShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
)

/** 8dp rhythm (4 for tight inline gaps). */
@Immutable
data class QsSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val s: Dp = 8.dp,
    val m: Dp = 12.dp,
    val l: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    /** Horizontal screen gutter. */
    val gutter: Dp = 16.dp,
    /** Minimum touch target. */
    val touchTarget: Dp = 48.dp,
    val hairline: Dp = 1.dp,
)

/**
 * True at large text sizes (≥ 1.3×): rows should stack (text full width, action below) instead of
 * squeezing words beside a button. One threshold for every screen.
 */
@Composable
@ReadOnlyComposable
fun isLargeFontScale(): Boolean = LocalDensity.current.fontScale >= STACK_AT_FONT_SCALE

/** At or above this system font scale, rows and bars stack instead of squeezing words. Read it through [isLargeFontScale]. */
const val STACK_AT_FONT_SCALE = 1.3f

/** True in previews/screenshot tests: spinners render a still frame instead of animating. */
val LocalStaticVisuals = staticCompositionLocalOf { false }

val LocalQsShapes = staticCompositionLocalOf { QsShapes() }
val LocalQsSpacing = staticCompositionLocalOf { QsSpacing() }

/** Access tokens as `QsTheme.colors.accent`, `QsTheme.type.body`, … */
object QsTheme {
    val colors: QsColors
        @Composable @ReadOnlyComposable get() = LocalQsColors.current
    val type: QsTypography
        @Composable @ReadOnlyComposable get() = LocalQsTypography.current
    val shapes: QsShapes
        @Composable @ReadOnlyComposable get() = LocalQsShapes.current
    val spacing: QsSpacing
        @Composable @ReadOnlyComposable get() = LocalQsSpacing.current
}

@Composable
fun QualitySpendTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkQsColors else LightQsColors
    val type = QsTypography()
    CompositionLocalProvider(
        LocalQsColors provides colors,
        LocalQsTypography provides type,
        LocalQsShapes provides QsShapes(),
        LocalQsSpacing provides QsSpacing(),
    ) {
        // Material 3 is themed so any stock component we use (sheets, switches, snackbars,
        // pull-to-refresh) picks up our palette instead of the default purple.
        MaterialTheme(
            colorScheme = colors.toMaterial(),
            typography = type.toMaterial(),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(8.dp),
                small = RoundedCornerShape(8.dp),
                medium = RoundedCornerShape(12.dp),
                large = RoundedCornerShape(12.dp),
                extraLarge = RoundedCornerShape(16.dp),
            ),
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.ink, content = content)
        }
    }
}

private fun QsColors.toMaterial(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = accent,
        secondary = ink,
        onSecondary = surface,
        secondaryContainer = accentSoft,
        onSecondaryContainer = accent,
        tertiary = success,
        onTertiary = surface,
        background = ground,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceVariant = ground,
        onSurfaceVariant = muted,
        surfaceTint = surface,
        surfaceBright = surface,
        surfaceDim = ground,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = surface,
        inverseSurface = inverse,
        inverseOnSurface = onInverse,
        inversePrimary = accentSoft,
        error = warning,
        onError = surface,
        errorContainer = warningSoft,
        onErrorContainer = warning,
        outline = hairline,
        outlineVariant = hairline,
        scrim = scrim,
    )
}

private fun QsTypography.toMaterial(): Typography = Typography(
    displayLarge = brand,
    displayMedium = heroAmount,
    displaySmall = heroAmount,
    headlineLarge = screenTitle,
    headlineMedium = detailTitle,
    headlineSmall = monthTitle,
    titleLarge = screenTitle,
    titleMedium = cardTitle,
    titleSmall = bodyStrong,
    bodyLarge = body,
    bodyMedium = body,
    bodySmall = caption,
    labelLarge = label,
    labelMedium = captionMedium,
    labelSmall = captionMedium,
)
