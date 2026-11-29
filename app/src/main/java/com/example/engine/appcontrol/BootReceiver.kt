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
                app.container.shizukuConnectionManager.refreshStatus()
                val prefs = app.container.preferencesStore.preferencesFlow.first()
                app.container.foregroundAppWatcher.syncPeriodicMonitor(prefs.autoRestrictOnExitEnabled)

                // Reconcile persisted restricted entries with actually installed packages
                val entries = app.container.database.restrictedAppDao().getAll()
                for (entry in entries) {
                    val stillInstalled = runCatching {
                        context.packageManager.getPackageInfo(entry.packageName, 0)
                        true
                    }.getOrDefault(false)
                    if (!stillInstalled) {
                        app.container.database.restrictedAppDao().deleteByPackage(entry.packageName)
                    }
                }
            } finally {
                pending?.finish()
            }
        }
    }
}
