package com.qualityspend.app.ui.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * QualitySpend color tokens. Light values are the approved wireframe palette, exactly.
 * Dark values are derived: same roles, every text/background pair ≥ 4.5:1.
 *
 * Use roles, never raw hex, in screens:
 * - [warning]/[warningSoft] are ONLY for "Over budget" and "Needs re-auth" (R1 decision 1).
 * - [danger]/[onDanger] are ONLY for destructive actions that can't be undone ("Delete account").
 * - Never signal state with color alone: pair it with an icon and words.
 */
@Immutable
data class QsColors(
    /** Page background. */
    val ground: Color,
    /** Cards, rows, inputs, tab bar. */
    val surface: Color,
    /** Primary text and icons. */
    val ink: Color,
    /** Secondary text (passes 4.5:1 on [surface] and [ground]). */
    val muted: Color,
    /** 1dp borders and dividers; progress-bar track. */
    val hairline: Color,
    /** Primary actions, links, progress fill, selected tab. */
    val accent: Color,
    /** Fill behind the Needs-review chip, the review card and the selected tab pill. */
    val accentSoft: Color,
    /** Text/icon on an [accent] fill (primary button, selected filter chip). */
    val onAccent: Color,
    /** Over budget and Needs re-auth only. */
    val warning: Color,
    val warningSoft: Color,
    /** Destructive actions only: the Delete account row's text and icon, and its confirm button's fill. */
    val danger: Color,
    /** Text/icon on a [danger] fill. */
    val onDanger: Color,
    /** "Connected", "Fully allocated". */
    val success: Color,
    /** Dark "Continue with Apple" button fill and the logo tile. */
    val inverse: Color,
    val onInverse: Color,
    /** Scrim behind bottom sheets. */
    val scrim: Color,
    val isDark: Boolean,
    /**
     * Category chart colors, by the server's color slot (the categories with the most spending get 0..9). Only for
     * the spending bar and the squares that tie a row to it; never for state, never for text.
     */
    val series: List<Color>,
    /** "Other": every category without a slot. */
    val seriesOther: Color,
    /**
     * Retirement person colors by person slot (0, 1): violet and green from [series]; dark mode lifts the green so it
     * keeps 3:1 on the surface. Only for the Retirement chart, timeline and the squares tying a person to them.
     */
    val people: List<Color> = listOf(series[5], series[1]),
) {
    /** The color for a category's slot; null (or out of range) is [seriesOther]. */
    fun category(slot: Int?): Color = slot?.let(series::getOrNull) ?: seriesOther

    /** The color for a retirement person's slot (0 or 1); anything else is [seriesOther]. */
    fun person(slot: Int): Color = people.getOrNull(slot) ?: seriesOther
}

val LightQsColors = QsColors(
    ground = Color(0xFFF6F6F3),
    surface = Color(0xFFFFFFFF),
    ink = Color(0xFF17181A),
    muted = Color(0xFF55575C),
    hairline = Color(0xFFDADBD6),
    accent = Color(0xFF2153C4),
    accentSoft = Color(0xFFE6ECFA),
    onAccent = Color(0xFFFFFFFF),
    warning = Color(0xFFA9480A),
    warningSoft = Color(0xFFFBEBDD),
    // danger #B3261E: 6.5:1 on surface, 6.0:1 on ground; white on it 6.5:1.
    danger = Color(0xFFB3261E),
    onDanger = Color(0xFFFFFFFF),
    success = Color(0xFF1E6B45),
    inverse = Color(0xFF17181A),
    onInverse = Color(0xFFFFFFFF),
    scrim = Color(0x6617181A),
    isDark = false,
    // Slots 0-5 validated (dataviz six checks) on #FFFFFF: CVD ΔE ≥ 9.1 between neighbours. Slots 6-9 (cyan, magenta,
    // olive, berry; Dec 2026) pass the lightness and chroma checks and don't lower the palette's worst normal-vision pair;
    // with ten colors some pairs are close under CVD, so the row name and square next to each piece carry identity.
    // Orange and red are left out: they'd read as warning (over budget) and danger.
    series = listOf(Color(0xFF2A78D6), Color(0xFF1BAF7A), Color(0xFFEDA100), Color(0xFFE87BA4), Color(0xFF008300), Color(0xFF6250D6),
        Color(0xFF0097B2), Color(0xFFB23FC2), Color(0xFF8A9A00), Color(0xFF9B3B74)),
    seriesOther = Color(0xFF9C9A92),
)

/*
 * Dark contrast (WCAG, against surface #1B1C1F / ground #111214):
 * ink #ECECEA 14.4:1 · muted #A4A6AB 7.0:1 (7.7:1 on ground) · accent #8FADF2 7.6:1 ·
 * warning #F2A46E 8.4:1 · success #6FCB9B 8.7:1 · accent on accentSoft #1F2B4A 6.3:1 ·
 * warning on warningSoft #3A2416 7.1:1 · onAccent #0F1A33 on accent 7.8:1 ·
 * danger #F2B8B5 10.0:1 (11.0:1 on ground) · onDanger #601410 on danger 7.7:1.
 */
val DarkQsColors = QsColors(
    ground = Color(0xFF111214),
    surface = Color(0xFF1B1C1F),
    ink = Color(0xFFECECEA),
    muted = Color(0xFFA4A6AB),
    hairline = Color(0xFF35373B),
    accent = Color(0xFF8FADF2),
    accentSoft = Color(0xFF1F2B4A),
    onAccent = Color(0xFF0F1A33),
    warning = Color(0xFFF2A46E),
    warningSoft = Color(0xFF3A2416),
    danger = Color(0xFFF2B8B5),
    onDanger = Color(0xFF601410),
    success = Color(0xFF6FCB9B),
    inverse = Color(0xFFECECEA),
    onInverse = Color(0xFF17181A),
    scrim = Color(0x99000000),
    isDark = true,
    // The same hues stepped for #1B1C1F: CVD ΔE ≥ 8.4, all ≥ 3:1 on the surface.
    series = listOf(Color(0xFF3987E5), Color(0xFF199E70), Color(0xFFC98500), Color(0xFFD55181), Color(0xFF0CA30C), Color(0xFF9085E9),
        Color(0xFF1AA9C4), Color(0xFFBF5FD0), Color(0xFF98AA12), Color(0xFFA6488A)),
    seriesOther = Color(0xFF6E7075),
    // Person 1 = series violet #9085E9; person 2's green lifted from #199E70 to #2DBA86 for 3:1 on the surface.
    people = listOf(Color(0xFF9085E9), Color(0xFF2DBA86)),
)

val LocalQsColors = staticCompositionLocalOf { LightQsColors }
