package com.example.engine.appcontrol

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ShizukuSecurityApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class ForegroundAppWatcher(private val context: Context) {

    private val recentRestrictedTimestamps = ConcurrentHashMap<String, Long>()

    fun queryCurrentForegroundPackage(windowMs: Long = 120_000L): String? {
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val end = System.currentTimeMillis()
        val start = end - windowMs
        val events = runCatching { usm.queryEvents(start, end) }.getOrNull() ?: return null
        val event = UsageEvents.Event()
        var lastForeground: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            @Suppress("DEPRECATION")
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            ) {
                lastForeground = event.packageName
            }
        }
        return lastForeground
    }

    fun scheduleExitReapply(packageName: String, delaySeconds: Int) {
        val now = System.currentTimeMillis()
        val last = recentRestrictedTimestamps[packageName] ?: 0L
        // Debounce / loop protection: avoid rapid re-scheduling within 8 seconds
        if (now - last < 8_000L) return
        recentRestrictedTimestamps[packageName] = now

        val input = Data.Builder()
            .putString(AutoRestrictWorker.KEY_PACKAGE_NAME, packageName)
            .putInt(AutoRestrictWorker.KEY_DELAY_SECONDS, delaySeconds)
            .build()

        val request = OneTimeWorkRequestBuilder<AutoRestrictWorker>()
            .setInitialDelay(delaySeconds.toLong().coerceAtLeast(3L), TimeUnit.SECONDS)
            .setInputData(input)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "auto_restrict_$packageName",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun syncPeriodicMonitor(enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(PERIODIC_WATCH_WORK)
            return
        }
        val req = PeriodicWorkRequestBuilder<ForegroundCheckWorker>(15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC_WATCH_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            req
        )
    }

    companion object {
        private const val PERIODIC_WATCH_WORK = "periodic_foreground_check"
    }
}

class AutoRestrictWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val pkg = inputData.getString(KEY_PACKAGE_NAME) ?: return Result.failure()
        val app = applicationContext as? ShizukuSecurityApp ?: return Result.failure()
        val prefs = app.container.preferencesStore.preferencesFlow.first()
        if (!prefs.autoRestrictOnExitEnabled && !prefs.floatingMenuEnabled) {
            return Result.success()
        }

        val entry = app.container.database.restrictedAppDao().getByPackage(pkg) ?: return Result.success()
        val now = System.currentTimeMillis()
        if (entry.temporaryBypassUntil > now) {
            // Re-check after temporary bypass expires if still outside foreground
            val fg = app.container.foregroundAppWatcher.queryCurrentForegroundPackage()
            if (fg == pkg) {
                // User is still inside the temporarily opened app; reschedule check
                app.container.foregroundAppWatcher.scheduleExitReapply(pkg, prefs.autoRestrictDelaySeconds)
                return Result.success()
            }
        }

        // Verify user genuinely left the app (debounce check)
        val fgNow = app.container.foregroundAppWatcher.queryCurrentForegroundPackage()
        if (fgNow == pkg) {
            app.container.foregroundAppWatcher.scheduleExitReapply(pkg, prefs.autoRestrictDelaySeconds)
            return Result.success()
        }

        delay(1000L)
        val fgConfirm = app.container.foregroundAppWatcher.queryCurrentForegroundPackage()
        if (fgConfirm == pkg) {
            return Result.success()
        }

        app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        return Result.success()
    }

    companion object {
        const val KEY_PACKAGE_NAME = "package_name"
        const val KEY_DELAY_SECONDS = "delay_seconds"
    }
}

class ForegroundCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ShizukuSecurityApp ?: return Result.failure()
        val prefs = app.container.preferencesStore.preferencesFlow.first()
        if (!prefs.autoRestrictOnExitEnabled) return Result.success()

        val fg = app.container.foregroundAppWatcher.queryCurrentForegroundPackage()
        val now = System.currentTimeMillis()
        val entries = app.container.database.restrictedAppDao().getAll()

        for (entry in entries) {
            if (!entry.isCurrentlyRestricted &&
                entry.packageName != fg &&
                now > entry.temporaryBypassUntil
            ) {
                app.container.appLifecycleController.reapplyRestrictionIfNeeded(entry.packageName)
            }
        }
        return Result.success()
    }
}
