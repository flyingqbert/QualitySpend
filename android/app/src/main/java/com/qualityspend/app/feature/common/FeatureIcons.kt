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
