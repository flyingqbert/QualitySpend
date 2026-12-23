package com.qualityspend.app.core.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.prefs.PushTokenStore
import kotlinx.coroutines.runBlocking
import org.koin.java.KoinJavaComponent

/**
 * Push display (delivery.md §6.1). The server sends Android data-only messages, so this always runs and draws the
 * notification itself: parse with shared [PushPayload.parse] (unknown version or type → dropped), the recipient guard
 * ([PushNotifications.accept]: only what was sent to this install's registered device row, readable in a cold process
 * without the network), then [PushNotifier] on the payload's channel, tagged with `nid` so a resend replaces it.
 * The system drops the post when notifications or the channel are off.
 */
class QsMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        KoinJavaComponent.get<PushTokenSync>(PushTokenSync::class.java).onNewToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = PushPayload.parse(message.data)
        if (payload == null) {
            Log.w(TAG, "Dropped a push this version can't read (type ${message.data[PushPayload.TYPE]})")
            return
        }
        // onMessageReceived runs off the main thread and must finish quickly; DataStore's read is local.
        val deviceId = runBlocking { KoinJavaComponent.get<PushTokenStore>(PushTokenStore::class.java).registration()?.deviceId }
        if (!PushNotifications.accept(payload, deviceId)) {
            Log.i(TAG, "Dropped a push for another device row or a signed-out install")
            return
        }
        PushNotifier(this).post(PushNotifications.fromPayload(payload))
    }

    private companion object {
        const val TAG = "QsMessagingService"
    }
}
