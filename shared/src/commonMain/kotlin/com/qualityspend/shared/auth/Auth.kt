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

enum class DevicePlatform(val header: String) { Android("android"), Ios("ios"), Web("web") }

/** Sent as X-Device-Id / X-Device-Name / X-Device-Platform so one device can be signed out alone. */
data class DeviceInfo(val id: String, val name: String, val platform: DevicePlatform)

data class ApiConfig(val baseUrl: String)
