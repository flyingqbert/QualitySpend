package com.qualityspend.app.core.applock

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.qualityspend.app.MainActivity

/**
 * Turns the process's Activity callbacks into App lock's events (CONTRACT.md › App lock). It counts every Activity in our
 * process, so Plaid Link on top isn't leaving the app, and a rotation isn't either. [lock] is resolved with the first
 * Activity: a process started only for a push or Mute never needs it.
 */
class AppLifecycle(
    private val isMain: (Activity) -> Boolean = { it is MainActivity },
    lock: () -> AppLockController,
) : Application.ActivityLifecycleCallbacks {
    private val lock by lazy(LazyThreadSafetyMode.NONE, lock)
    private var started = 0

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) lock.returned() // does nothing without a left() before it
    }

    override fun onActivityStopped(activity: Activity) {
        started--
        if (started == 0 && !activity.isChangingConfigurations) lock.left()
    }

    override fun onActivityResumed(activity: Activity) {
        if (isMain(activity)) lock.active()
    }

    override fun onActivityPaused(activity: Activity) {
        if (isMain(activity)) lock.inactive()
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (isMain(activity) && activity.isFinishing) lock.closed()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
