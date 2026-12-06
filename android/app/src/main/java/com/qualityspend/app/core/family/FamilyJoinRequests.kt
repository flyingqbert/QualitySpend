package com.qualityspend.app.core.family

import com.qualityspend.shared.display.InviteCodes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A request to open the Join a family sheet; [code] prefills it (an invite link), null opens it empty. */
data class JoinRequest(val code: String?)

/**
 * Opens the one Join a family sheet, which the signed-in shell hosts (so it can return to Overview after a join).
 * Screens call [open]; [MainActivity] calls [openLink] for `https://qualityspend.web.app/join?code=…`. A request made
 * while signed out waits until the shell shows (a spouse taps the invite link, signs in, and the sheet opens).
 */
class FamilyJoinRequests {
    private val _pending = MutableStateFlow<JoinRequest?>(null)
    val pending: StateFlow<JoinRequest?> = _pending.asStateFlow()

    fun open(code: String? = null) {
        _pending.value = JoinRequest(code?.let { InviteCodes.fromPayload(it) ?: it })
    }

    /** True if [url] is an invite link (it then opens the sheet, prefilled when the code is readable). */
    fun openLink(url: String): Boolean {
        if (!isJoinLink(url)) return false
        _pending.value = JoinRequest(InviteCodes.fromPayload(url))
        return true
    }

    /** The shell took the request. */
    fun consumed() {
        _pending.value = null
    }

    companion object {
        /** `https://qualityspend.web.app/join…` (the manifest's intent filter), any query. */
        fun isJoinLink(url: String): Boolean {
            val rest = url.trim().substringAfter("://", "")
            val hostAndPath = rest.substringBefore('?').substringBefore('#').trimEnd('/')
            return url.trim().startsWith("https://", ignoreCase = true) && hostAndPath.equals("qualityspend.web.app/join", ignoreCase = true)
        }
    }
}
