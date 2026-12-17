package com.qualityspend.app.core.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.koin.java.KoinJavaComponent

/**
 * N2 (dark launch): only token rotation. Incoming messages are dropped on purpose: the server sends nothing yet
 * (`PUSH_SENDER=log`), and display, channels and the recipient guard arrive with N3. The server only ever sends data
 * messages (no `notification` block), so the SDK never posts anything on its own either.
 */
class QsMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        KoinJavaComponent.get<PushTokenSync>(PushTokenSync::class.java).onNewToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) = Unit
}
