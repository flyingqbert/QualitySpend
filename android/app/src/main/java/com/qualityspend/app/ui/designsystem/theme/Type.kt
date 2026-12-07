package com.qualityspend.app.ui.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.qualityspend.app.R

/**
 * Bundled fonts (SIL OFL 1.1; licenses in assets/licenses/). Static instances cut from the Google Fonts
 * variable fonts (Inter opsz 14) and subset to Latin, so they render identically in Paparazzi.
 */
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
)

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
)

/** Tabular figures so amounts line up in columns. */
const val TabularNumbers = "tnum"

private val trimNone = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private fun heading(size: Int, lineHeight: Double, letterSpacing: Double = 0.0) = TextStyle(
    fontFamily = SpaceGrotesk,
    fontWeight = FontWeight.SemiBold,
    fontSize = size.sp,
    lineHeight = (size * lineHeight).sp,
    letterSpacing = letterSpacing.em,
    lineHeightStyle = trimNone,
)

private fun body(size: Int, weight: FontWeight, lineHeight: Double = 1.4) = TextStyle(
    fontFamily = Inter,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * lineHeight).sp,
    lineHeightStyle = trimNone,
)

/**
 * Type scale taken from the wireframes (px → sp 1:1 at the 390dp design width).
 * Names say what the style is for, so screens don't pick sizes by eye.
 */
@Immutable
data class QsTypography(
    /** Sign-in wordmark, 40. */
    val brand: TextStyle = heading(40, 1.05, -0.02),
    /** Hero amount ("$2,219.36"), 34, tabular. */
    val heroAmount: TextStyle = heading(34, 1.1).copy(fontFeatureSettings = TabularNumbers),
    /** Screen title in the top bar ("Overview"), 26. */
    val screenTitle: TextStyle = heading(26, 1.15, -0.01),
    /** Detail header merchant / amount ("Chipotle  $23.85"), 24. */
    val detailTitle: TextStyle = heading(24, 1.2).copy(fontFeatureSettings = TabularNumbers),
    /** Month switcher title ("November 2026"), 18. */
    val monthTitle: TextStyle = heading(18, 1.3),
    /** Card title ("Top categories"), 17. */
    val cardTitle: TextStyle = heading(17, 1.3),
    /** Group heading inside a card ("Cards and loans"), 15. Stays below the 17sp card title at every scale. */
    val groupTitle: TextStyle = heading(15, 1.3),

    /** Sign-in tagline, 18. */
    val lead: TextStyle = body(18, FontWeight.Normal, 1.45),
    /** Default body text, 15. */
    val body: TextStyle = body(15, FontWeight.Normal),
    /** Row titles: merchant, category name, 15/500. */
    val bodyMedium: TextStyle = body(15, FontWeight.Medium),
    /** Emphasis: account name, review card title, 15/600. */
    val bodyStrong: TextStyle = body(15, FontWeight.SemiBold),
    /** Category value in the picker button, primary buttons; 16/600. */
    val button: TextStyle = body(16, FontWeight.SemiBold),
    /** Secondary buttons, chips in filter row, metadata lines; 14/500. */
    val label: TextStyle = body(14, FontWeight.Medium),
    /** "Connected", "See all budgets"; 14/600. */
    val labelStrong: TextStyle = body(14, FontWeight.SemiBold),
    /** 14/400 (detail meta line "Fri, Nov 27 · BCU Visa ••4417 · Posted"). */
    val small: TextStyle = body(14, FontWeight.Normal),
    /** Helper / secondary lines, 13/400. */
    val caption: TextStyle = body(13, FontWeight.Normal),
    /** Status chips, tab labels, 13/500. */
    val captionMedium: TextStyle = body(13, FontWeight.Medium),
    /** Section headers ("Yesterday · Fri, Nov 27"), field labels, 13/600. */
    val captionStrong: TextStyle = body(13, FontWeight.SemiBold),

    /** Row amount, 15/600 tabular. */
    val amount: TextStyle = body(15, FontWeight.SemiBold).copy(fontFeatureSettings = TabularNumbers),
)

val LocalQsTypography = staticCompositionLocalOf { QsTypography() }
