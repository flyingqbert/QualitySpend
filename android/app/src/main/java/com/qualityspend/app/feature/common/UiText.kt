package com.qualityspend.app.feature.common

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalContext
import com.qualityspend.shared.core.AppError

/**
 * Text a ViewModel produces without a Context: a string resource (with args), a plural, or plain
 * text that is already user-facing (e.g. `AppError.message`, shared display helpers). Resolved in
 * the composable, so every word a screen shows lives in `strings_*.xml` (or in `:shared`, where iOS
 * reuses it).
 */
@Immutable
sealed interface UiText {
    data class Plain(val text: String) : UiText
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plural(@PluralsRes val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText

    fun resolve(context: Context): String = when (this) {
        is Plain -> text
        is Res -> context.getString(id, *args.map { it.resolveArg(context) }.toTypedArray())
        is Plural -> context.resources.getQuantityString(id, count, *args.map { it.resolveArg(context) }.toTypedArray())
    }

    companion object {
        fun res(@StringRes id: Int, vararg args: Any): UiText = Res(id, args.toList())
    }
}

private fun Any.resolveArg(context: Context): Any = if (this is UiText) resolve(context) else this

@Composable
fun UiText.asString(): String = resolve(LocalContext.current)

/**
 * A one-off snackbar. [undo] is an opaque token the screen hands back to its ViewModel when the
 * person taps "Undo"; null shows no action. [until] returns when the message no longer holds (a bulk change's Undo, once a
 * newer edit would be wiped by it): the snackbar goes away then, whatever screen is showing.
 */
@Immutable
data class UiMessage(val text: UiText, val undo: Any? = null, val until: (suspend () -> Unit)? = null) {
    companion object {
        fun error(message: String) = UiMessage(UiText.Plain(message))
        /** A failed edit (rolled back): "Changes weren't saved"-style text. */
        fun writeFailed(error: AppError) = UiMessage(UiText.Plain(error.writeMessage))
        /** A failed load / refresh: "Couldn't load. Try again."-style text. */
        fun readFailed(error: AppError) = UiMessage(UiText.Plain(error.readMessage))
    }
}
