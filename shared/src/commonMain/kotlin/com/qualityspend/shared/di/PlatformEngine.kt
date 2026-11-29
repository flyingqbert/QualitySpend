package com.qualityspend.shared.di

import io.ktor.client.engine.HttpClientEngine

/** OkHttp on Android, Darwin on iOS, CIO on the JVM. */
internal expect fun platformHttpEngine(): HttpClientEngine
