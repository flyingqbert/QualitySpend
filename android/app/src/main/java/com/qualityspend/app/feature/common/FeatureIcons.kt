package com.qualityspend.app.feature.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons

/**
 * Icons the feature screens need that `QsIcons` doesn't have yet. Same construction as QsIcons
 * (24×24, 1.75 stroke, round caps). Candidates for promotion into the design system.
 */
object FeatureIcons {
    val ChevronUp = icon("ChevronUp", "m6 15 6-6 6 6")
    val Archive = icon("Archive", "M3.5 4.5h17v4h-17z", "M5 8.5V19.5h14V8.5", "M10 12.5h4")
    val Merge = icon("Merge", "M6 4v4.5a5 5 0 0 0 5 5h7", "M6 20v-5", "m15 10.5 3 3-3 3")
    val Note = icon("Note", "M5 4h14v16H5z", "M8.5 9h7M8.5 13h7M8.5 17h4")
    val ArrowLeftRight = icon("ArrowLeftRight", "M4 8h16M16 4l4 4-4 4", "M20 16H4M8 12l-4 4 4 4")
    val Minus = icon("Minus", "M5 12h14")
    // Bill cards (Budgets › Bills), picked by the card's name.
    val Bolt = icon("Bolt", "M13 3 5 13.5h6L10 21l8-10.5h-6z")
    val Flame = icon("Flame", "M12 21c3.3 0 6-2.4 6-6 0-3.5-2.5-5.5-3.5-8.5-.6 1.8-1.6 3-3 3.8C11 8 10 5.5 10 3 7 5.5 6 9.6 6 15c0 3.6 2.7 6 6 6z")
    val Wifi = icon("Wifi", "M3.5 9.5a12 12 0 0 1 17 0", "M6.5 12.8a7.5 7.5 0 0 1 11 0", "M9.5 16a3.2 3.2 0 0 1 5 0", "M12 19.2v.1")
    val Tv = icon("Tv", "M4.5 5h15A1.5 1.5 0 0 1 21 6.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 15.5v-9A1.5 1.5 0 0 1 4.5 5z", "M8.5 20.5h7")
    val Phone = icon("Phone", "M8 3h8a1.5 1.5 0 0 1 1.5 1.5v15A1.5 1.5 0 0 1 16 21H8a1.5 1.5 0 0 1-1.5-1.5v-15A1.5 1.5 0 0 1 8 3z", "M11 18h2")
    val Droplet = icon("Droplet", "M12 3.5s-6 6.6-6 11a6 6 0 0 0 12 0c0-4.4-6-11-6-11z")
    val Shield = icon("Shield", "M12 3 5 6v5.5c0 4.6 3 8 7 9.5 4-1.5 7-4.9 7-9.5V6z")
    val Home = icon("Home", "M4 11 12 4l8 7", "M6 9.5V20h12V9.5", "M10 20v-5h4v5")
    val Card = icon("Card", "M4 6h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z", "M3 10h18", "M7 14.5h3")
    /** "About this": a circled i. */
    val Info = icon("Info", "M12 3a9 9 0 1 0 0.001 0z", "M12 11v5.5", "M12 7.6v0.1")
    /** Money set aside in savings goals: a piggy bank. Now in the design system (the "Paid from" chip uses it). */
    val Savings = QsIcons.Savings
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
