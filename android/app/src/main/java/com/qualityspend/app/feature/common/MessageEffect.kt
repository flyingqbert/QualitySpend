package com.qualityspend.app.feature.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.qualityspend.app.R
import com.qualityspend.app.navigation.LocalSnackbarHostState

/**
 * Shows [message] in the app snackbar once, then calls [onShown] (which clears it in the VM).
 * With an undo token the snackbar offers "Undo" and reports the tap through [onUndo]. [UiMessage.until] takes it away early.
 *
 * The snackbar runs in [SnackbarScope], not the screen's composition, so a confirmation shown just
 * before the screen pops ("Split saved") stays on screen after navigating back.
 */
@Composable
fun MessageEffect(message: UiMessage?, onShown: () -> Unit, onUndo: (Any) -> Unit = {}) {
    val snackbar = LocalSnackbarHostState.current
    val context = LocalContext.current
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        onShown()
        val undo = m.undo
        val text = m.text.resolve(context)
        val action = if (undo != null) context.getString(R.string.common_undo) else null
        SnackbarScope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val show = suspend {
                snackbar.showSnackbar(
                    message = text,
                    actionLabel = action,
                    duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
            }
            val until = m.until
            // Whichever ends first cancels the other; cancelling showSnackbar takes the snackbar away.
            val result = if (until == null) show() else channelFlow {
                launch { send(show()) }
                launch {
                    until()
                    send(SnackbarResult.Dismissed)
                }
            }.first()
            if (result == SnackbarResult.ActionPerformed && undo != null) onUndo(undo)
        }
    }
}

/** Outlives individual screens (see [MessageEffect]). */
private val SnackbarScope = MainScope()
