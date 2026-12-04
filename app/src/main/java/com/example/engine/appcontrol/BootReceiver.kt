package com.example.engine.appcontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.ShizukuSecurityApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as? ShizukuSecurityApp ?: return

        val pending: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handleBoot(app)
            } finally {
                pending?.finish()
            }
        }
    }

    suspend fun handleBoot(app: ShizukuSecurityApp) {
        // 1. Refresh Shizuku status safely without assuming connection
        app.container.shizukuConnectionManager.refreshStatus()

        // 2. Read user preferences and sync workers without running unverified privileged actions
        val prefs = app.container.preferencesStore.preferencesFlow.first()
        app.container.foregroundAppWatcher.syncPeriodicMonitor(prefs.autoRestrictOnExitEnabled)
        AutoFreezeWorker.syncPeriodicWorker(app, prefs.autoFreezeEnabled)

        // 3. Reconcile persisted database states with actual Android package manager status
        // Preserves user preferences and protection rules; avoids mass unfreezing and avoids
        // executing privileged operations before Shizuku availability is verified.
        app.container.appLifecycleController.reconcileRealState()
    }
}
