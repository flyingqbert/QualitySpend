package com.qualityspend.shared.auth

/** Supplies the bearer token for every API call. Android: Firebase ID token; debug: [DevAuthProvider]. */
interface AuthProvider {
    /** The current token without "Bearer ", or null when signed out. [forceRefresh] is set after a 401. */
    suspend fun token(forceRefresh: Boolean = false): String?
}

/** "Continue as dev user": the backend accepts `Bearer dev-<name>` when APP_ENV=local. */
class DevAuthProvider(private val name: String) : AuthProvider {
    override suspend fun token(forceRefresh: Boolean): String = "dev-$name"
}

/**
 * The platforms a device can be (sent as X-Device-Platform). Locked to the server's `ClientPlatform` minus `Other`
 * by a backend test, so the two lists can't drift.
 */
enum class DevicePlatform(val header: String) {
    Android("android"), Ios("ios"), Web("web");

    companion object {
        /** A device's `platform` from the API; null for null, blank or a value this build doesn't know. */
        fun fromWire(raw: String?): DevicePlatform? {
            val v = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.header == v }
        }
    }
}

/** Sent as X-Device-Id / X-Device-Name / X-Device-Platform so one device can be signed out alone. */
data class DeviceInfo(val id: String, val name: String, val platform: DevicePlatform)

/**
 * [clientVersion] is the app's version name ("0.1.0"), sent as X-Client-Version with X-Client-Platform so the
 * server can ask builds older than its minimum to update (426 `upgrade_required` → [com.qualityspend.shared.core.AppError.UpgradeRequired]).
 */
data class ApiConfig(val baseUrl: String, val clientVersion: String? = null)
