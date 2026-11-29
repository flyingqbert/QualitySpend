package com.qualityspend.shared.di

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO

internal actual fun platformHttpEngine(): HttpClientEngine = CIO.create()
