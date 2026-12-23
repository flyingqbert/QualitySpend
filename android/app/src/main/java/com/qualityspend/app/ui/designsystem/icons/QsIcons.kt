package com.qualityspend.app.ui.designsystem.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The wireframes' inline stroke icons (24×24, 1.75 stroke, round caps/joins), as ImageVectors.
 * The path data is copied verbatim from the approved `.dc.html` sources, so web, iOS and Android
 * share one icon set. Tint with `Icon(tint = …)`; they're stroke-only (no fill).
 *
 * Icons are decorative by default: pass `contentDescription = null` unless the icon is the only
 * label of a control (then the control needs a description).
 */
object QsIcons {
    // Tabs
    val Overview = icon("Overview", rect(3f, 3f, 7f, 9f, 1.5f), rect(14f, 3f, 7f, 5f, 1.5f), rect(14f, 12f, 7f, 9f, 1.5f), rect(3f, 16f, 7f, 5f, 1.5f))
    val Transactions = icon("Transactions", "M9 6h12M9 12h12M9 18h12", "M4 6h.01M4 12h.01M4 18h.01")
    /** Also the QualitySpend logo glyph. */
    val Budgets = icon("Budgets", "M21 13a9 9 0 1 1-10-10v10z", "M14.5 3.2A9 9 0 0 1 20.8 9.5H14.5z")
    val Accounts = icon("Accounts", rect(2.5f, 5f, 19f, 14f, 2f), "M2.5 10h19M6 15h4")

    // Navigation
    val ChevronRight = icon("ChevronRight", "m9 6 6 6-6 6")
    val ChevronLeft = icon("ChevronLeft", "m15 6-6 6 6 6")
    val ChevronDown = icon("ChevronDown", "m6 9 6 6 6-6")
    val ChevronUp = icon("ChevronUp", "m6 15 6-6 6 6")
    val ArrowRight = icon("ArrowRight", "M5 12h14M13 6l6 6-6 6")

    // Status
    val Check = icon("Check", "m5 12.5 4.5 4.5L19 7")
    /** Savings goal: "Pause saving" / paused. */
    val Pause = icon("Pause", "M9 6v12", "M15 6v12")
    /** Savings goal: "Resume saving". */
    val Play = icon("Play", "M8 5.5v13a.6.6 0 0 0 .9.5l10.2-6.5a.6.6 0 0 0 0-1L8.9 5a.6.6 0 0 0-.9.5z")
    val CheckCircle = icon("CheckCircle", circle(12f, 12f, 9f), "m8 12.5 2.8 2.8L16 10")
    val Calendar = icon("Calendar", "M5 6h14a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z", "M4 10h16", "M8 4v4", "M16 4v4")
    val Clock = icon("Clock", circle(12f, 12f, 9f), "M12 7.5V12l3 2")
    /** A neutral note ("Fidelity stopped sending 401(k) ••3318."): never a state color. */
    val Info = icon("Info", circle(12f, 12f, 9f), "M12 11v5.5M12 7.5h.01")
    val Warning = icon("Warning", "M12 3.5 2.5 20h19z", "M12 10v4.5M12 17.5h.01")

    // Objects & actions
    val Split = icon("Split", "M12 21v-6.5L6 8.5M12 14.5l6-6", "M6 13V8.5h4.5M18 13V8.5h-4.5")
    val Tag = icon("Tag", "M3 12.5V4h8.5L21 13.5 13.5 21z", circle(7.5f, 8f, 1.5f))
    /** Money set aside in savings goals: a piggy bank (body, snout, ear, two legs, coin slot). */
    val Savings = icon(
        "Savings",
        "M19 11.5c0 3.6-3.1 6-7 6s-7-2.4-7-6 3.1-6 7-6c1.5 0 2.9.3 4 .9l2-1.4v2.9c.6.8 1 1.6 1 2.6z",
        "M19 10.5h1.5v2.5H19",
        "M8.5 17v2.5M15.5 17v2.5",
        "M10 8.5h4",
    )
    val Plus = icon("Plus", "M12 5v14M5 12h14")
    val Minus = icon("Minus", "M5 12h14")
    /** Retirement: a person's settings (the gear next to the name). */
    /** A toothed gear (the old ray burst read as a sun). */
    val Settings = icon(
        "Settings",
        "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
        circle(12f, 12f, 3f),
    )
    /** Retirement: a person in the plan ("Add a person", "Two people max"). */
    val Person = icon("Person", circle(12f, 8f, 4f), "M4 20c1.5-4 4.5-6 8-6s6.5 2 8 6")
    /** Family: two people (the Family row, members). */
    val People = icon("People", circle(9f, 8f, 3.5f), "M2.5 20c1.2-3.6 3.6-5.5 6.5-5.5s5.3 1.9 6.5 5.5", "M15.5 4.8a3.5 3.5 0 0 1 0 6.4", "M18 14.9c1.6.8 2.8 2.5 3.5 5.1")
    /** Family invite: the QR code (Scan QR code). */
    val QrCode = icon("QrCode", rect(3.5f, 3.5f, 6.5f, 6.5f, 1f), rect(14f, 3.5f, 6.5f, 6.5f, 1f), rect(3.5f, 14f, 6.5f, 6.5f, 1f), "M14 14h2.5v2.5H14zM18 18h2.5v2.5H18zM14 20.5h.01M20.5 14h.01")
    /** Share an invite (system share sheet). */
    val Share = icon("Share", "M12 15V3.5", "m7.5 8 4.5-4.5L16.5 8", "M5 12.5V19a1.5 1.5 0 0 0 1.5 1.5h11A1.5 1.5 0 0 0 19 19v-6.5")
    val Search = icon("Search", circle(11f, 11f, 7f), "m20 20-3.5-3.5")
    val Sync = icon("Sync", "M20 12a8 8 0 1 1-2.34-5.66", "M20 4v5h-5")
    val Devices = icon("Devices", rect(2f, 4f, 14f, 10f, 1.5f), "M6 18h6", rect(17f, 8f, 5f, 12f, 1f))
    val SignOut = icon("SignOut", "M15 4h4a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-4M10 17l-5-5 5-5M5 12h11")
    val Rules = icon("Rules", "M4 6h9M17 6h3M4 12h3M11 12h9M4 18h9M17 18h3", circle(15f, 6f, 2f), circle(9f, 12f, 2f), circle(15f, 18f, 2f))
    val Mail = icon("Mail", rect(3f, 5f, 18f, 14f, 2f), "m3 7 9 6 9-6")
    val Trash = icon("Trash", "M4 7h16M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13")
    val Edit = icon("Edit", "M4 20h4L19 9l-4-4L4 16z", "m13.5 6.5 4 4")
    val Close = icon("Close", "M6 6l12 12M18 6 6 18")
    /** Categories (Manage categories row): stacked chips. */
    val Categories = icon("Categories", rect(3f, 4f, 18f, 6f, 3f), rect(3f, 14f, 12f, 6f, 3f))
    val Offline = icon("Offline", "M3 3l18 18", "M8.5 16.5a5 5 0 0 1 7 0", "M5 12.9a10 10 0 0 1 4.2-2.4M19 12.9a10 10 0 0 0-2.4-1.6", "M12 20h.01")
    val Archive = icon("Archive", "M3.5 4.5h17v4h-17z", "M5 8.5V19.5h14V8.5", "M10 12.5h4")
    val Merge = icon("Merge", "M6 4v4.5a5 5 0 0 0 5 5h7", "M6 20v-5", "m15 10.5 3 3-3 3")
    val Note = icon("Note", "M5 4h14v16H5z", "M8.5 9h7M8.5 13h7M8.5 17h4")
    val ArrowLeftRight = icon("ArrowLeftRight", "M4 8h16M16 4l4 4-4 4", "M20 16H4M8 12l-4 4 4 4")
    /** Bills: a past month, locked against edits. */
    val Lock = icon("Lock", rect(5f, 11f, 14f, 10f, 2f), "M8 11V7a4 4 0 0 1 8 0v4")
    /** Bills: a past month opened for edits. */
    val Unlock = icon("Unlock", rect(5f, 11f, 14f, 10f, 2f), "M8 11V7a4 4 0 0 1 7.75-1.4")
    /** Hide balances: "Show" (the amounts are masked; tapping shows them). */
    val Eye = icon("Eye", "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z", circle(12f, 12f, 3f))
    /** Hide balances: "Hide" (the setting, and a peeked group's button that masks it again). */
    val EyeOff = icon(
        "EyeOff",
        "M10.6 5.6A9.4 9.4 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a16.4 16.4 0 0 1-2.3 3.1",
        "M6.6 6.6C4 8.3 2.5 12 2.5 12S6 18.5 12 18.5a9 9 0 0 0 4.9-1.4",
        "M9.9 9.9a3 3 0 0 0 4.2 4.2",
        "M3 3l18 18",
    )
    /** Notifications: Accounts' row and the settings sheet. */
    val Bell = icon("Bell", "M6 16V10.5a6 6 0 0 1 12 0V16l1.5 2h-15z", "M10 20.5a2.2 2.2 0 0 0 4 0")
    /** Notifications are off on this phone (the settings sheet's permission banner; muted, never colored). */
    val BellOff = icon(
        "BellOff",
        "M8.2 5.9A6 6 0 0 1 18 10.5V14",
        "M6 10.5V16l-1.5 2h12.5",
        "M10 20.5a2.2 2.2 0 0 0 4 0",
        "M3 3l18 18",
    )
    val Bank = icon("Bank", "M3 10h18L12 4z", "M5 10v8M9.5 10v8M14.5 10v8M19 10v8M3 20h18")
}

private fun icon(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 1.75f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }
        .build()

/** SVG `<rect x y width height rx>` as path data. */
private fun rect(x: Float, y: Float, w: Float, h: Float, r: Float): String =
    "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 -$r ${r}h-${w - 2 * r}" +
        "a$r $r 0 0 1 -$r -${r}v-${h - 2 * r}a$r $r 0 0 1 $r -${r}z"

/** SVG `<circle cx cy r>` as path data. */
private fun circle(cx: Float, cy: Float, r: Float): String =
    "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 -${2 * r} 0z"
