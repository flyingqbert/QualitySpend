package com.qualityspend.app.feature.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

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
    /** Money set aside in savings goals: a piggy bank (body, snout, ear, two legs, coin slot). */
    val Savings = icon(
        "Savings",
        "M19 11.5c0 3.6-3.1 6-7 6s-7-2.4-7-6 3.1-6 7-6c1.5 0 2.9.3 4 .9l2-1.4v2.9c.6.8 1 1.6 1 2.6z",
        "M19 10.5h1.5v2.5H19",
        "M8.5 17v2.5M15.5 17v2.5",
        "M10 8.5h4",
    )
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
