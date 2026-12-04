package com.example.engine.appcontrol

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ShizukuSecurityApp
import com.example.core.model.AppControlMode
import com.example.core.model.OperationOutcome
import com.example.core.model.StandbyBucket
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Background auto-freeze worker executing every six hours when enabled.
 *
 * Implements strict safety rules:
 * - Disabled by default.
 * - Processes at most 5 candidate user applications per pass.
 * - Only selects user applications with a launcher icon (launchable apps).
 * - Excludes critical, system, or user-excluded applications.
 * - Excludes applications with recent foreground usage, active foreground services, or UNKNOWN usage state.
 * - Never duplicates restrictions or overrides active temporary manual bypasses.
 */
class AutoFreezeWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ShizukuSecurityApp ?: return Result.failure()
        val prefs = app.container.preferencesStore.preferencesFlow.first()

        // 1. Must be enabled by user explicitly
        if (!prefs.autoFreezeEnabled) {
            return Result.success()
        }

        // 2. Requires Shizuku connection
        if (!app.container.shizukuConnectionManager.state.value.isReady) {
            app.container.operationManager.recordPassiveResult(
                packageName = null,
                operationType = "AUTO_FREEZE_PASS",
                previousState = "idle",
                newState = "skipped_shizuku_not_ready",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Shizuku is not connected or authorized; auto-freeze pass skipped",
                capabilityUsed = "AUTO_FREEZE",
                executionMode = app.container.shizukuConnectionManager.state.value.executionMode
            )
            return Result.success()
        }

        val pm = app.packageManager
        val now = System.currentTimeMillis()

        // 3. Find user applications with a launcher icon
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }

        val launchableUserPackages = resolveInfos.mapNotNull { it.activityInfo?.packageName }
            .distinct()
            .filter { pkg ->
                pkg != app.packageName && runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                        (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                }.getOrDefault(false)
            }

        val restrictedMap = app.container.database.restrictedAppDao().getAll().associateBy { it.packageName }
        val candidatePackages = mutableListOf<String>()

        for (pkg in launchableUserPackages) {
            if (candidatePackages.size >= MAX_CANDIDATES_PER_PASS) break

            // Skip if protected or excluded
            val protection = app.container.criticalAppProtector.checkProtection(pkg)
            if (protection.isProtected) continue

            // Skip if currently has an active temporary manual bypass
            val existingRestricted = restrictedMap[pkg]
            if (existingRestricted != null && existingRestricted.temporaryBypassUntil > now) continue

            // Skip if already restricted/frozen/sleeping
            val freezeState = app.container.appLifecycleController.resolveFreezeState(pkg)
            if (freezeState.isRestricted || freezeState.isFrozenOrSuspended) continue

            // Classify usage: must be conclusively IDLE. If IN_USE or UNKNOWN, omit!
            val usage = app.container.foregroundAppWatcher.classifyAppUsage(pkg)
            if (usage != AppUsageClassification.IDLE) continue

            // Check foreground services (e.g. music playing, active downloads)
            if (hasActiveForegroundService(app, pkg)) continue

            candidatePackages.add(pkg)
        }

        if (candidatePackages.isEmpty()) {
            return Result.success()
        }

        var processedCount = 0
        for (pkg in candidatePackages) {
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)

            // Choose appropriate control mode: FREEZE_SUSPEND on Android 9+ if supported, else SLEEP
            val targetMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                AppControlMode.FREEZE_SUSPEND
            } else {
                AppControlMode.SLEEP
            }

            val ok = app.container.appLifecycleController.restrictApp(
                packageName = pkg,
                userId = 0,
                appLabel = label,
                mode = targetMode,
                rememberOnReinstall = prefs.rememberRulesOnReinstall
            )
            if (ok) {
                processedCount++
            }
        }

        app.container.operationManager.recordPassiveResult(
            packageName = null,
            operationType = "AUTO_FREEZE_PASS",
            previousState = "candidates=${candidatePackages.size}",
            newState = "frozen=$processedCount",
            outcome = if (processedCount > 0) OperationOutcome.SUCCESS else OperationOutcome.PARTIAL,
            exitCode = 0,
            errorMessage = "Auto-freeze periodic pass restricted $processedCount out of ${candidatePackages.size} candidate apps",
            capabilityUsed = "AUTO_FREEZE",
            executionMode = app.container.shizukuConnectionManager.state.value.executionMode
        )

        return Result.success()
    }

    private fun hasActiveForegroundService(context: Context, packageName: String): Boolean {
        return runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return false
            @Suppress("DEPRECATION")
            val runningServices = am.getRunningServices(100)
            runningServices.any {
                it.service.packageName == packageName && it.foreground
            }
        }.getOrDefault(false)
    }

    companion object {
        const val MAX_CANDIDATES_PER_PASS = 5
        const val AUTO_FREEZE_PERIODIC_WORK = "auto_freeze_periodic_work"

        fun syncPeriodicWorker(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(AUTO_FREEZE_PERIODIC_WORK)
                return
            }
            // Six-hour periodic auto-freeze
            val req = PeriodicWorkRequestBuilder<AutoFreezeWorker>(6, TimeUnit.HOURS)
                .build()
            wm.enqueueUniquePeriodicWork(
                AUTO_FREEZE_PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
