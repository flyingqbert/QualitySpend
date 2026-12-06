package com.qualityspend.app

/**
 * JUnit category for Robolectric tests: they run in their own JVM (`testDebugRobolectric`), because Robolectric and
 * Paparazzi can't share one. Mark the class `@Category(RobolectricTest::class)`.
 */
interface RobolectricTest
