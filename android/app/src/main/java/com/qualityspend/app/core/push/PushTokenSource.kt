package com.qualityspend.app.core.push

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.auth.await

/** Where this install's push token comes from (Firebase Cloud Messaging in the app; a fake in tests). */
interface PushTokenSource {
    /** The current FCM registration token, or null when it can't be had (no Play services, offline first run). */
    suspend fun token(): String?

    /** Invalidates the token at FCM, so the next [token] is a fresh one. Best effort. */
    suspend fun deleteToken()
}

/** [PushTokenSource] on Firebase Messaging. Null from [create] without `google-services.json`: registration is skipped. */
class FirebasePushTokenSource private constructor(private val messaging: FirebaseMessaging) : PushTokenSource {
    override suspend fun token(): String? =
        runCatching { messaging.token.await() }.onFailure { Log.w(TAG, "No push token: ${it.javaClass.simpleName}") }.getOrNull()

    override suspend fun deleteToken() {
        runCatching { messaging.deleteToken().await() }.onFailure { Log.w(TAG, "deleteToken failed: ${it.javaClass.simpleName}") }
    }

    companion object {
        private const val TAG = "PushTokenSource"

        fun create(context: Context): PushTokenSource? {
            if (!BuildConfig.FIREBASE_CONFIGURED) return null
            return runCatching {
                FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context) ?: return null
                FirebasePushTokenSource(FirebaseMessaging.getInstance())
            }.getOrNull()
        }
    }
}
