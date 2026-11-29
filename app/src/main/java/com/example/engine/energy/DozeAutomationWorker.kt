package com.example.engine.energy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ShizukuSecurityApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class DozeScreenStateCoordinator(private val context: Context) {

    @Volatile
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val app = ctx.applicationContext as? ShizukuSecurityApp ?: return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        val prefs = app.container.preferencesStore.preferencesFlow.first()
                        if (prefs.dozeOnScreenOffEnabled && app.container.shizukuConnectionManager.state.value.isReady) {
                            val req = OneTimeWorkRequestBuilder<DozeScreenOffWorker>()
                                .setInitialDelay(prefs.dozeScreenOffDelaySeconds.toLong(), TimeUnit.SECONDS)
                                .build()
                            WorkManager.getInstance(ctx).enqueueUniqueWork(
                                WORK_SCREEN_OFF_DOZE,
                                ExistingWorkPolicy.REPLACE,
                                req
                            )
                        }
                    }
                }
                Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> {
                    WorkManager.getInstance(ctx).cancelUniqueWork(WORK_SCREEN_OFF_DOZE)
                    if (intent.action == Intent.ACTION_USER_PRESENT) {
                        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                            val prefs = app.container.preferencesStore.preferencesFlow.first()
                            if (prefs.dozeUnforceOnUnlock && app.container.shizukuConnectionManager.state.value.isReady) {
                                val status = app.container.dozeManager.queryDozeStatus()
                                if (status.isForcedIdle) {
                                    app.container.dozeManager.unforceIdle()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun updateRegistration(enabled: Boolean) {
        if (enabled && !registered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            context.registerReceiver(receiver, filter)
            registered = true
        } else if (!enabled && registered) {
            runCatching { context.unregisterReceiver(receiver) }
            WorkManager.getInstance(context).cancelUniqueWork(WORK_SCREEN_OFF_DOZE)
            registered = false
        }
    }

    companion object {
        private const val WORK_SCREEN_OFF_DOZE = "screen_off_doze_work"
    }
}

class DozeScreenOffWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ShizukuSecurityApp ?: return Result.failure()
        val pm = applicationContext.getSystemService(PowerManager::class.java)
        // Verify screen is still off before applying forced idle
        if (pm?.isInteractive == true) return Result.success()

        val prefs = app.container.preferencesStore.preferencesFlow.first()
        if (!prefs.dozeOnScreenOffEnabled) return Result.success()

        if (app.container.shizukuConnectionManager.state.value.isReady) {
            val current = app.container.dozeManager.queryDozeStatus()
            if (!current.isForcedIdle) {
                app.container.dozeManager.forceIdle()
            }
        }
        return Result.success()
    }
}
