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
    /** Not counted in Overview: an eye with a slash. */
    val EyeOff = icon(
        "EyeOff",
        "M10.585 10.587a2 2 0 0 0 2.829 2.828",
        "M16.681 16.673a8.717 8.717 0 0 1 -4.681 1.327c-3.6 0 -6.6 -2 -9 -6c1.272 -2.12 2.712 -3.678 4.32 -4.674m2.86 -1.146a9.055 9.055 0 0 1 1.82 -.18c3.6 0 6.6 2 9 6c-.666 1.11 -1.379 2.067 -2.138 2.87",
        "M3 3l18 18",
    )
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
