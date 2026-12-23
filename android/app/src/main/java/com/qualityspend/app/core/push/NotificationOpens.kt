package com.qualityspend.app.core.push

import com.qualityspend.shared.model.NotificationRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A notification tap waiting for the signed-in shell, which builds its back stack once (`openNotification` in
 * AppNavHost.kt). [MainActivity] calls [open] with the route from the intent's extras; the shell calls [consumed].
 */
class NotificationOpens {
    private val _pending = MutableStateFlow<NotificationRoute?>(null)
    val pending: StateFlow<NotificationRoute?> = _pending.asStateFlow()

    fun open(route: NotificationRoute) {
        _pending.value = route
    }

    fun consumed() {
        _pending.value = null
    }
}
