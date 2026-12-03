package com.qualityspend.shared.di

import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module

/**
 * Starts the global Koin context with [modules], first stopping any context that's already running, so the
 * last call wins instead of throwing `KoinApplicationAlreadyStartedException`. Used by the iOS entry points,
 * which SwiftUI previews and XCTest `setUp` call repeatedly in one process. Repositories resolved before a
 * restart keep pointing at the old graph; resolve them again afterwards.
 */
fun restartKoin(vararg modules: Module): KoinApplication {
    stopKoin() // no-op when nothing is running
    return startKoin { modules(modules.toList()) }
}
