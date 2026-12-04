package com.example.engine.appcontrol

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.view.inputmethod.InputMethodManager
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ShizukuSecurityApp
import com.example.core.model.OperationOutcome
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max

enum class AppUsageClassification {
    IN_USE,
    IDLE,
    UNKNOWN
}

/**
 * Monitors application foreground state, user interaction, and transitions with deep reconstruction
 * of UsageEvents over a six-hour window, combined with OEM-tolerant dumpsys verification.
 *
 * Implements defensive checks:
 * - Differentiates intra-app activity transitions from true app exit.
 * - Detects transient system dialogs, file pickers, permission controllers, and IMEs without misclassifying underlying apps.
 * - Adopts a fail-safe UNKNOWN state whenever data is ambiguous or permissions are missing, strictly blocking auto-freeze.
 */
class ForegroundAppWatcher(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager? = null,
    private val shellExecutor: ShellCommandExecutor? = null
) {
    private val recentRestrictedTimestamps = ConcurrentHashMap<String, Long>()

    // Transient system overlays, dialogs, pickers, and frameworks that must not cause
    // the underlying application to be classified as exited or idle.
    private val transientSystemPackages = setOf(
        "com.android.systemui",
        "android",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.providers.media.module",
        "com.google.android.providers.media.module",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.settings",
        "com.google.android.settings",
        "com.android.keyguard"
    )

    fun hasUsageStatsPermission(): Boolean {
        return runCatching {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    private fun getActiveImePackages(): Set<String> {
        return runCatching {
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm?.enabledInputMethodList?.map { it.packageName }?.toSet().orEmpty()
        }.getOrDefault(emptySet())
    }

    /**
     * Inspects UsageEvents over a six-hour window and reconstructs activity states, transitions,
     * and visible overlays. If ambiguous or without usage permission, queries dumpsys or returns UNKNOWN.
     */
    suspend fun classifyAppUsage(
        packageName: String,
        windowMs: Long = SIX_HOURS_MS
    ): AppUsageClassification {
        // Step 1: Dumpsys activity verification if Shizuku is ready (fastest and most accurate for live visible activities)
        val dumpsysCheck = queryDumpsysTopOrVisible(packageName)
        if (dumpsysCheck == AppUsageClassification.IN_USE) {
            return AppUsageClassification.IN_USE
        }

        // Step 2: UsageEvents inspection
        if (!hasUsageStatsPermission()) {
            // No usage access and dumpsys didn't confirm IN_USE: state cannot be verified safely.
            return AppUsageClassification.UNKNOWN
        }

        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return AppUsageClassification.UNKNOWN
        val end = System.currentTimeMillis()
        val start = end - windowMs
        val events = runCatching { usm.queryEvents(start, end) }.getOrNull()
            ?: return if (dumpsysCheck != AppUsageClassification.UNKNOWN) dumpsysCheck else AppUsageClassification.UNKNOWN

        val event = UsageEvents.Event()
        var eventCount = 0
        var packageResumedCount = 0
        var packageLastResumedTime = 0L
        var packageLastPausedTime = 0L
        var packageLastStoppedTime = 0L

        var lastNonTransientUserPackage: String? = null
        var lastNonTransientResumedTime = 0L
        var lastOverallPackage: String? = null
        var lastOverallEventType = 0

        val imePackages = getActiveImePackages()
        val allTransientPackages = transientSystemPackages + imePackages

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            eventCount++
            val pkg = event.packageName ?: continue
            val time = event.timeStamp
            val type = event.eventType

            lastOverallPackage = pkg
            lastOverallEventType = type

            val isResumed = type == UsageEvents.Event.ACTIVITY_RESUMED ||
                @Suppress("DEPRECATION") (type == UsageEvents.Event.MOVE_TO_FOREGROUND)
            val isPaused = type == UsageEvents.Event.ACTIVITY_PAUSED ||
                @Suppress("DEPRECATION") (type == UsageEvents.Event.MOVE_TO_BACKGROUND)
            val isStopped = type == UsageEvents.Event.ACTIVITY_STOPPED

            if (isResumed && pkg !in allTransientPackages) {
                lastNonTransientUserPackage = pkg
                lastNonTransientResumedTime = time
            }

            if (pkg == packageName) {
                if (isResumed) {
                    packageResumedCount++
                    packageLastResumedTime = time
                } else if (isPaused) {
                    packageResumedCount = max(0, packageResumedCount - 1)
                    packageLastPausedTime = time
                } else if (isStopped) {
                    packageResumedCount = 0
                    packageLastStoppedTime = time
                }
            }
        }

        if (eventCount == 0) {
            // Empty usage events buffer; cannot determine safely
            return AppUsageClassification.UNKNOWN
        }

        // Scenario A: Package currently has an unpaused/unstopped resumed activity
        if (packageResumedCount > 0 || (packageLastResumedTime > 0 && packageLastResumedTime >= packageLastPausedTime)) {
            return AppUsageClassification.IN_USE
        }

        // Scenario B: Intra-app activity transition detection
        // If package was paused very recently (< 4000ms ago) and was the last user app,
        // it may be transitioning between activities or waiting for the next activity window.
        val timeSincePause = end - packageLastPausedTime
        if (packageLastPausedTime > 0 && timeSincePause < 4_000L && lastNonTransientUserPackage == packageName) {
            return AppUsageClassification.IN_USE
        }

        // Scenario C: Transient system dialogs, file pickers, permission controllers, or keyboards overlaying the app
        // If the current top package is a transient system package and the underlying user app was this package:
        if (lastOverallPackage in allTransientPackages && lastNonTransientUserPackage == packageName) {
            // User is interacting with a file picker, permission prompt, or keyboard within this app!
            return AppUsageClassification.IN_USE
        }

        // Scenario D: App has been stopped or overtaken by another user app
        if (lastNonTransientUserPackage != null && lastNonTransientUserPackage != packageName) {
            return AppUsageClassification.IDLE
        }

        if (packageLastStoppedTime > packageLastResumedTime && (end - packageLastStoppedTime) > 10_000L) {
            return AppUsageClassification.IDLE
        }

        // If no conclusive transition exists or timestamps are indeterminate:
        return AppUsageClassification.UNKNOWN
    }

    /**
     * Queries dumpsys activity activities using tolerant multi-OEM regex matching.
     */
    private suspend fun queryDumpsysTopOrVisible(packageName: String): AppUsageClassification {
        val executor = shellExecutor ?: return AppUsageClassification.UNKNOWN
        val ready = connectionManager?.state?.value?.isReady ?: false
        if (!ready) return AppUsageClassification.UNKNOWN

        val res = runCatching {
            executor.execute(CommandAllowlist.ShellOperation.Dumpsys("activity", listOf("activities")))
        }.getOrNull() ?: return AppUsageClassification.UNKNOWN

        if (res.outcome != OperationOutcome.SUCCESS || res.stdout.isBlank()) {
            return AppUsageClassification.UNKNOWN
        }

        val stdout = res.stdout
        val cleanPkg = Regex.escape(packageName)

        // Tolerant patterns across AOSP, Pixel, Samsung OneUI, Xiaomi MIUI, Oppo ColorOS, Huawei:
        // 1. Resumed activity record matching target package
        val resumedPatterns = listOf(
            Regex("""(?:mResumedActivity|topResumedActivity|ResumedActivity|mFocusedApp).*?$cleanPkg/"""),
            Regex("""ActivityRecord\{[0-9a-fA-F]+\s+u\d+\s+$cleanPkg/.*?\}"""),
            Regex("""mVisible=true.*?$cleanPkg/""")
        )

        for (regex in resumedPatterns) {
            if (regex.containsMatchIn(stdout)) {
                return AppUsageClassification.IN_USE
            }
        }

        return AppUsageClassification.IDLE
    }

    fun queryCurrentForegroundPackage(windowMs: Long = SIX_HOURS_MS): String? {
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
        // Debounce / loop protection: avoid rapid re-scheduling within 5 seconds
        if (now - last < 5_000L) return
        recentRestrictedTimestamps[packageName] = now

        val input = Data.Builder()
            .putString(AutoRestrictWorker.KEY_PACKAGE_NAME, packageName)
            .putInt(AutoRestrictWorker.KEY_DELAY_SECONDS, delaySeconds)
            .build()

        val request = OneTimeWorkRequestBuilder<AutoRestrictWorker>()
            .setInitialDelay(delaySeconds.toLong().coerceAtLeast(3L), TimeUnit.SECONDS)
            .setInputData(input)
            .build()

        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "auto_restrict_$packageName",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    fun syncPeriodicMonitor(enabled: Boolean) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(PERIODIC_WATCH_WORK)
                return@runCatching
            }
            val req = PeriodicWorkRequestBuilder<ForegroundCheckWorker>(15, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniquePeriodicWork(
                PERIODIC_WATCH_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }

    companion object {
        const val SIX_HOURS_MS = 6L * 60 * 60 * 1000L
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

        // 1. Check temporary bypass: manual opening ALWAYS has priority
        if (entry.temporaryBypassUntil > now) {
            val remainingSec = ((entry.temporaryBypassUntil - now) / 1000L).toInt().coerceAtLeast(3)
            app.container.foregroundAppWatcher.scheduleExitReapply(pkg, remainingSec)
            return Result.success()
        }

        // 2. Classify app usage with 6-hour reconstructed events and dumpsys
        val usage = app.container.foregroundAppWatcher.classifyAppUsage(pkg)
        if (usage == AppUsageClassification.IN_USE) {
            // User is still using the app; reschedule check
            app.container.foregroundAppWatcher.scheduleExitReapply(pkg, prefs.autoRestrictDelaySeconds)
            return Result.success()
        }

        if (usage == AppUsageClassification.UNKNOWN) {
            // Uncertain state: strictly cancel/omit auto-freeze
            return Result.success()
        }

        // 3. Confirm exit with debounce check
        delay(1200L)
        val usageConfirm = app.container.foregroundAppWatcher.classifyAppUsage(pkg)
        if (usageConfirm != AppUsageClassification.IDLE) {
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

        val now = System.currentTimeMillis()
        val entries = app.container.database.restrictedAppDao().getAll()

        for (entry in entries) {
            if (!entry.isCurrentlyRestricted && now > entry.temporaryBypassUntil) {
                val usage = app.container.foregroundAppWatcher.classifyAppUsage(entry.packageName)
                if (usage == AppUsageClassification.IDLE) {
                    app.container.appLifecycleController.reapplyRestrictionIfNeeded(entry.packageName)
                }
            }
        }
        return Result.success()
    }
}
