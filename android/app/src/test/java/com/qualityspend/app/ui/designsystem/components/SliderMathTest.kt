package com.qualityspend.app.ui.designsystem.components

import org.junit.Test
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SliderMathTest {
    @Test fun returnSliderStepCounts() {
        assertEquals(29, sliderSteps(0, 1500, 50)) // 0–15% in 0.5% steps
        assertEquals(23, sliderSteps(0, 1200, 50)) // 0–12% in 0.5% steps
        assertEquals(0, sliderSteps(0, 50, 50))
    }

    @Test fun stepCountsRejectRangesThatDontDivide() {
        assertFailsWith<IllegalArgumentException> { sliderSteps(0, 1500, 40) }
        assertFailsWith<IllegalArgumentException> { sliderSteps(0, 0, 50) }
        assertFailsWith<IllegalArgumentException> { sliderSteps(0, 1500, 0) }
    }

    @Test fun snapsToTheNearestHalfPercentOn0To15() {
        val range = 0f..15f
        val steps = sliderSteps(0, 1500, 50)
        assertEquals(700, (snapToStep(7.1f, range, steps) * 100).roundToInt())
        assertEquals(650, (snapToStep(6.4f, range, steps) * 100).roundToInt())
        assertEquals(750, (snapToStep(7.3f, range, steps) * 100).roundToInt())
        assertEquals(0f, snapToStep(-1f, range, steps))
        assertEquals(15f, snapToStep(20f, range, steps))
    }

    @Test fun everyStopOn0To12IsAWholeHalfPercent() {
        val range = 0f..12f
        val steps = sliderSteps(0, 1200, 50)
        val stops = (0..240).map { (snapToStep(it / 20f, range, steps) * 100).roundToInt() }.distinct()
        assertEquals((0..1200 step 50).toList(), stops)
    }

    @Test fun noStepsLeavesTheValueAloneButClamps() {
        assertEquals(0.37f, snapToStep(0.37f, 0f..1f, 0))
        assertEquals(1f, snapToStep(3f, 0f..1f, 0))
    }
}
