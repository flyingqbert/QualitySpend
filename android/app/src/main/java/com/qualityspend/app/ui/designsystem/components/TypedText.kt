package com.qualityspend.app.ui.designsystem.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay

/** How long a field waits for its caller to answer the last key before it shows the caller's value. Long on purpose: on a stalled phone a late answer must not cost letters. */
private const val SETTLE_MS = 1_500L

/**
 * What a text field shows while the person types. The caller's `value` comes back late (it goes through a view model), so
 * the field's own text is the truth: a value it sent itself is only an echo, and never replaces newer text. Any other value
 * is a change from outside (a reset, a rollback, rewritten text) and shows at once; with several keys unanswered it can't be
 * told from an answer to an older one, so then, as for a key the caller refused, the field shows the caller's value once
 * [SETTLE_MS] pass without typing or an answer.
 */
@Stable
internal class TypedText(value: String) {
    /** [sent]: texts passed on that haven't come back, oldest first. [seen]: the caller's value now. */
    private data class State(val field: TextFieldValue, val seen: String, val sent: List<String> = emptyList())

    private var state by mutableStateOf(State(atEnd(value), value))

    val field: TextFieldValue get() = state.field
    internal val waitingFor: Any? get() = state.takeIf { it.sent.isNotEmpty() }?.let { Triple(it.field.text, it.seen, it.sent) }

    /** The caller's value, on every composition. */
    fun receive(value: String) {
        val s = state
        if (value == s.seen) return
        val echo = s.sent.indexOf(value)
        state = when {
            // Answers skip ahead: the ones before it won't come.
            echo >= 0 -> s.copy(seen = value, sent = s.sent.drop(echo + 1))
            s.sent.size > 1 -> s.copy(seen = value)
            else -> s.showing(value)
        }
    }

    /** A key, a paste or a cursor move, [clean]ed; [send] gets the text if it changed. */
    fun type(input: TextFieldValue, clean: (String) -> String, send: (String) -> Unit) {
        val text = clean(input.text)
        val new = if (text == input.text) input else TextFieldValue(text, TextRange(clean(input.text.take(input.selection.end)).length.coerceAtMost(text.length)))
        val changed = text != state.field.text
        state = state.copy(field = new, sent = if (changed) state.sent + text else state.sent)
        if (changed) send(text)
    }

    /** Selects everything, unless something was typed since [text] was there. */
    fun selectAll(text: String) {
        if (state.field.text == text) state = state.copy(field = TextFieldValue(text, TextRange(0, text.length)))
    }

    fun settle() { state = state.showing(state.seen) }

    private fun State.showing(value: String) = State(if (field.text == value) field else atEnd(value), value)
    private fun atEnd(text: String) = TextFieldValue(text, TextRange(text.length))
}

/** [TypedText] for a field with this [value]. Opens with the cursor at the end. */
@Composable
internal fun rememberTypedText(value: String): TypedText {
    val typed = remember { TypedText(value) }
    typed.receive(value)
    val waiting = typed.waitingFor
    LaunchedEffect(waiting) {
        if (waiting != null) {
            delay(SETTLE_MS)
            typed.settle()
        }
    }
    return typed
}
