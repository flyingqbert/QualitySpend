package com.qualityspend.app.core.device

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * The name other devices see in "Signed-in devices" (`X-Device-Name`).
 * Prefers the user-set device name ("Matt's Pixel"), falling back to the model ("Pixel 9",
 * "Samsung SM-S921U").
 */
object DeviceNames {
    fun current(context: Context): String {
        val userSet = runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.trim()
        if (!userSet.isNullOrEmpty()) return userSet
        val model = Build.MODEL.orEmpty().trim()
        val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
        return when {
            model.isEmpty() -> "Android device"
            maker.isEmpty() || model.startsWith(maker, ignoreCase = true) || maker.equals("Google", ignoreCase = true) -> model
            else -> "$maker $model"
        }
    }
}
