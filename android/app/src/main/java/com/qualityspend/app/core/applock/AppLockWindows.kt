package com.qualityspend.app.core.applock

import android.view.View
import android.view.ViewParent
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockView

/**
 * Hides everything behind the lock (design/app-lock/mobile.md §6.2): [app], the Activity's app view, and the window of
 * every open sheet and dialog, which would otherwise sit over a cover drawn inside the app. Nothing is closed, so sheets,
 * scroll and typed text are still there after unlocking. One per Activity.
 */
class AppLockWindows(private val app: View) {
    private class Window(val decor: View, val focus: FocusManager)

    private val windows = mutableListOf<Window>()
    private var appFocus: FocusManager? = null
    private var lock = AppLock.Start
    private var signInShown = false

    /** Sign in shows only once it has replaced the screens that were behind the lock ([SignInShown]). */
    private val shown: Boolean
        get() = when (lock.view) {
            AppLockView.Open -> true
            AppLockView.SignedOut -> lock.on != true || signInShown
            AppLockView.Waiting, AppLockView.Covered, AppLockView.Locked -> false
        }

    fun render(next: AppLock) {
        val locking = next.view == AppLockView.Locked && lock.view != AppLockView.Locked
        lock = next
        if (locking) clearFocus()
        apply()
    }

    private fun apply() {
        // An invisible child view loses its focus, a window's root doesn't. Within the minute the focus must stay, so
        // while covered (not on screen anyway) the app view is only transparent.
        app.alpha = if (shown) 1f else 0f
        app.visibility = if (shown || lock.view == AppLockView.Covered) View.VISIBLE else View.INVISIBLE
        windows.forEach { it.decor.visibility = if (shown) View.VISIBLE else View.INVISIBLE }
    }

    /** The keyboard closes and typed text stays; after unlocking, the field needs a tap (frame Q). */
    private fun clearFocus() {
        windows.forEach { clearFocus(it.focus, it.decor) }
        appFocus?.let { clearFocus(it, app) }
    }

    private fun clearFocus(focus: FocusManager, view: View) {
        focus.clearFocus(force = true)
        val token = view.windowToken ?: return
        view.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(token, 0)
    }

    /** Hidden at once if the app isn't open. Returns what to call when the window goes away. */
    fun register(decor: View, focus: FocusManager): () -> Unit {
        val window = Window(decor, focus)
        windows += window
        apply()
        return { windows -= window }
    }

    fun registerApp(focus: FocusManager): () -> Unit {
        appFocus = focus
        return { if (appFocus === focus) appFocus = null }
    }

    fun signInShown(shown: Boolean) {
        signInShown = shown
        apply()
    }
}

/** Provided by MainActivity's app view only. The lock screen has none, so its own dialog shows normally. */
val LocalAppLockWindows = staticCompositionLocalOf<AppLockWindows?> { null }

/** Call inside the content of every sheet and dialog window (only `Dialogs.kt` and `Sheets.kt` open any). */
@Composable
fun RegisterAppLockWindow() {
    val windows = LocalAppLockWindows.current ?: return
    val view = LocalView.current
    val focus = LocalFocusManager.current
    DisposableEffect(windows, view, focus) {
        val provider = generateSequence<ViewParent>(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()
        val unregister = windows.register(provider?.window?.decorView ?: view.rootView, focus)
        onDispose(unregister)
    }
}

/** At the root of the app view: its focus is cleared when the app locks. */
@Composable
fun RegisterAppLockContent() {
    val windows = LocalAppLockWindows.current ?: return
    val focus = LocalFocusManager.current
    DisposableEffect(windows, focus) { onDispose(windows.registerApp(focus)) }
}

/** Next to Sign in: what was behind the lock is gone from the app view. */
@Composable
fun SignInShown() {
    val windows = LocalAppLockWindows.current ?: return
    DisposableEffect(windows) {
        windows.signInShown(true)
        onDispose { windows.signInShown(false) }
    }
}
