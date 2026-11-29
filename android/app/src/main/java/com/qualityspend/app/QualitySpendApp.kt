package com.qualityspend.app

import android.app.Application
import com.qualityspend.app.core.auth.SessionController
import com.qualityspend.app.di.AppScope
import com.qualityspend.app.di.appModule
import com.qualityspend.app.di.viewModelsModule
import com.qualityspend.shared.di.sharedModule
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.startKoin

class QualitySpendApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@QualitySpendApp)
            modules(sharedModule, appModule, viewModelsModule)
        }
        // Resolving SessionController builds the API client, which reads the device id from
        // DataStore: keep that off the main thread.
        get<CoroutineScope>(AppScope).launch(Dispatchers.Default) { get<SessionController>().start() }
    }
}
