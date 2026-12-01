package com.qualityspend.app.snapshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.NightMode
import com.qualityspend.app.ui.designsystem.theme.LocalStaticVisuals
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme

/**
 * Shared Paparazzi setup. Phone = Pixel 5 (393×851dp, close to the 390×844 wireframes).
 *
 * Record:  gradle :android:app:recordPaparazziDebug
 * Verify:  gradle :android:app:verifyPaparazziDebug
 * Output:  android/app/src/test/snapshots/images/com.qualityspend.app.snapshots_<Class>_<testMethod>_<name>_<look>.png
 */
val Phone: DeviceConfig = DeviceConfig.PIXEL_5

/** A very tall phone, for rows far down a scrolling screen (the detail screen's "Paid from savings"). */
val TallPhone: DeviceConfig = Phone.copy(screenHeight = 5200)

fun phonePaparazzi() = Paparazzi(deviceConfig = Phone, maxPercentDifference = 0.1)

enum class Look(val suffix: String, val dark: Boolean, val fontScale: Float) {
    Light("light", false, 1f),
    Dark("dark", true, 1f),
    /** Accessibility check: 1.5× font scale (one per screen family). */
    LargeFont("font150", false, 1.5f),
}

/** Snapshot [content] inside the app theme with the given [look]. File name: `<name>_<look>`. */
fun Paparazzi.snap(name: String, look: Look = Look.Light, content: @Composable () -> Unit) = snap(name, look, Phone, content)

/** [snap] on another [device] (e.g. [TallPhone]). */
fun Paparazzi.snap(name: String, look: Look, device: DeviceConfig, content: @Composable () -> Unit) {
    unsafeUpdateConfig(
        deviceConfig = device.copy(
            nightMode = if (look.dark) NightMode.NIGHT else NightMode.NOTNIGHT,
            fontScale = look.fontScale,
        ),
    )
    snapshot("${name}_${look.suffix}") {
        QualitySpendTheme(darkTheme = look.dark) {
            // In the app the Scaffold paints the ground color; screens are snapshotted without it.
            CompositionLocalProvider(LocalStaticVisuals provides true) {
                Box(Modifier.fillMaxSize().background(QsTheme.colors.ground)) { content() }
            }
        }
    }
}
