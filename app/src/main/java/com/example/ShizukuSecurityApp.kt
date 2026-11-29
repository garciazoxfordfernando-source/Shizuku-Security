package com.example

import android.app.Application
import com.example.core.common.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ShizukuSecurityApp : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.shizukuConnectionManager.initialize()

        appScope.launch {
            container.preferencesStore.preferencesFlow
                .map { it.dozeOnScreenOffEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    container.dozeScreenStateCoordinator.updateRegistration(enabled)
                }
        }
    }
}
