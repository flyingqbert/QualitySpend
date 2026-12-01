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
)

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
)

val LocalQsColors = staticCompositionLocalOf { LightQsColors }
