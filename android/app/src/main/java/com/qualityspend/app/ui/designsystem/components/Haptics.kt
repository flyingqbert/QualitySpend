package com.qualityspend.app.ui.designsystem.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * The app's few haptics, through the view so they follow the system's touch-feedback setting.
 * [confirm]: something finished (Mark reviewed, a swipe that reviews, a goal reaching its target).
 * [tick]: a light tap that files something (a category).
 */
@Stable
class QsHaptics internal constructor(private val view: View) {
    fun confirm() {
        // CONFIRM is API 30+; before that, the key-press click.
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }
}

@Composable
fun rememberQsHaptics(): QsHaptics {
    val view = LocalView.current
    return remember(view) { QsHaptics(view) }
}
