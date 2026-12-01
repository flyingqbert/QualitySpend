package com.qualityspend.service

import com.qualityspend.shared.model.ConnectionStatus

/** A Plaid item's state as stored in `plaid_items.status` (see the CHECK constraint in V1). */
enum class ItemStatus(val db: String) {
    Connected("connected"),
    /** Plaid says the bank needs the person to sign in again (ITEM_LOGIN_REQUIRED, revoked access). */
    LoginRequired("login_required"),
    /** The login is about to stop working; a successful sync doesn't clear it, only re-auth does. */
    PendingDisconnect("pending_disconnect");

    /** What the apps see: anything but Connected asks them to fix the connection. */
    val connectionStatus: ConnectionStatus get() = if (this == Connected) ConnectionStatus.Connected else ConnectionStatus.NeedsReauth

    companion object {
        fun parse(s: String) = entries.first { it.db == s }
    }
}
