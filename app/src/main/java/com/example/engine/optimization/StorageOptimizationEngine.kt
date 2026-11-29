package com.example.engine.optimization

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import com.example.core.common.ManagedOperationReport
import com.example.core.common.OperationManager
import com.example.core.model.AppStorageEntry
import com.example.core.model.CleanupCategory
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OperationOutcome
import com.example.core.model.SafeCleanupCandidate
import com.example.core.model.StorageSummary
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class StorageCleanupResult(
    val success: Boolean,
    val spaceBeforeBytes: Long,
    val spaceAfterBytes: Long,
    val message: String
)

class StorageOptimizationEngine(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor,
    private val operationManager: OperationManager
) {
    suspend fun loadStorageSummary(apps: List<InstalledAppInfo>): StorageSummary =
        withContext(Dispatchers.IO) {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes
            val free = stat.availableBytes
            val used = (total - free).coerceAtLeast(0L)

            val usageGranted = hasUsageStatsPermission()
            val appEntries = if (usageGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                queryAppStorageStats(apps)
            } else {
                emptyList()
            }

            val candidates = scanSafeCandidates(appEntries)

            StorageSummary(
                totalBytes = total,
                usedBytes = used,
                freeBytes = free,
                usageStatsGranted = usageGranted,
                appEntries = appEntries,
                cleanupCandidates = candidates
            )
        }

    suspend fun trimSystemCaches(): StorageCleanupResult {
        val before = getFreeBytes()
        if (!connectionManager.state.value.isReady) {
            return StorageCleanupResult(
                success = false,
                spaceBeforeBytes = before,
                spaceAfterBytes = before,
                message = "Shizuku is required to run pm trim-caches."
            )
        }

        val ok = operationManager.runSystemOperation(
            packageName = null,
            operationType = "PM_TRIM_CACHES",
            capabilityUsed = "STORAGE_TRIM_CACHES",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val desiredFree = (before + 4L * 1024 * 1024 * 1024).coerceAtLeast(1024L * 1024 * 1024)
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.TrimCaches(desiredFree))
            val after = getFreeBytes()
            val success = res.outcome == OperationOutcome.SUCCESS
            ManagedOperationReport(
                outcome = res.outcome,
                previousState = "free=${formatMb(before)}",
                newState = "free=${formatMb(after)}",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to success
        } ?: false

        val after = getFreeBytes()
        val delta = (after - before).coerceAtLeast(0L)
        return StorageCleanupResult(
            success = ok,
            spaceBeforeBytes = before,
            spaceAfterBytes = after,
            message = if (ok) {
                "pm trim-caches completed. Free space delta: +${formatMb(delta)}"
            } else {
                "pm trim-caches could not be completed."
            }
        )
    }

    suspend fun runArtCleanup(): StorageCleanupResult {
        val before = getFreeBytes()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return StorageCleanupResult(
                success = false,
                spaceBeforeBytes = before,
                spaceAfterBytes = before,
                message = "pm art cleanup requires Android 14 (API 34) or higher."
            )
        }
        if (!connectionManager.state.value.isReady) {
            return StorageCleanupResult(
                success = false,
                spaceBeforeBytes = before,
                spaceAfterBytes = before,
                message = "Shizuku is required to run pm art cleanup."
            )
        }

        val ok = operationManager.runSystemOperation(
            packageName = null,
            operationType = "PM_ART_CLEANUP",
            capabilityUsed = "ART_CLEANUP",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.ArtCleanup)
            val after = getFreeBytes()
            val success = res.outcome == OperationOutcome.SUCCESS
            ManagedOperationReport(
                outcome = res.outcome,
                previousState = "free=${formatMb(before)}",
                newState = "free=${formatMb(after)}",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to success
        } ?: false

        val after = getFreeBytes()
        return StorageCleanupResult(
            success = ok,
            spaceBeforeBytes = before,
            spaceAfterBytes = after,
            message = if (ok) "ART obsolete artifact cleanup finished." else "ART cleanup unsupported or failed on this build."
        )
    }

    suspend fun deleteSafeCandidate(candidate: SafeCleanupCandidate): StorageCleanupResult =
        withContext(Dispatchers.IO) {
            val before = getFreeBytes()
            if (!candidate.canDeleteDirectly) {
                return@withContext StorageCleanupResult(
                    success = false,
                    spaceBeforeBytes = before,
                    spaceAfterBytes = before,
                    message = "Candidate is read-only or managed by system trim."
                )
            }
            val file = File(candidate.path)
            val allowedRoots = listOfNotNull(
                context.cacheDir.canonicalPath,
                context.externalCacheDir?.canonicalPath
            )
            val canonical = runCatching { file.canonicalPath }.getOrNull()
            if (canonical == null || allowedRoots.none { canonical.startsWith(it) }) {
                return@withContext StorageCleanupResult(
                    success = false,
                    spaceBeforeBytes = before,
                    spaceAfterBytes = before,
                    message = "Refused deletion outside app-accessible cache/temp directories."
                )
            }

            val deleted = if (file.isDirectory) file.deleteRecursively() else file.delete()
            val after = getFreeBytes()
            operationManager.recordPassiveResult(
                packageName = context.packageName,
                operationType = "SAFE_LOCAL_CLEANUP",
                previousState = "${candidate.label} (${candidate.sizeBytes}B)",
                newState = if (deleted) "deleted" else "unchanged",
                outcome = if (deleted) OperationOutcome.SUCCESS else OperationOutcome.SYSTEM_ERROR,
                exitCode = if (deleted) 0 else 1,
                errorMessage = if (deleted) null else "Could not remove file",
                capabilityUsed = "STORAGE_SAFE_CLEANUP",
                executionMode = connectionManager.state.value.executionMode
            )
            StorageCleanupResult(
                success = deleted,
                spaceBeforeBytes = before,
                spaceAfterBytes = after,
                message = if (deleted) "Removed ${candidate.label}" else "Failed to remove ${candidate.label}"
            )
        }

    fun hasUsageStatsPermission(): Boolean {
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
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun queryAppStorageStats(apps: List<InstalledAppInfo>): List<AppStorageEntry> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
        val ssm = context.getSystemService(StorageStatsManager::class.java) ?: return emptyList()
        val uuid = StorageManager.UUID_DEFAULT
        val userHandle = Process.myUserHandle()

        return apps.mapNotNull { app ->
            runCatching {
                val stats = ssm.queryStatsForPackage(uuid, app.packageName, userHandle)
                AppStorageEntry(
                    packageName = app.packageName,
                    appLabel = app.appLabel,
                    appBytes = stats.appBytes,
                    dataBytes = stats.dataBytes,
                    cacheBytes = stats.cacheBytes,
                    isSystemApp = app.isSystemApp
                )
            }.getOrNull()
        }.sortedByDescending { it.cacheBytes + it.totalBytes }
    }

    private fun scanSafeCandidates(appEntries: List<AppStorageEntry>): List<SafeCleanupCandidate> {
        val list = mutableListOf<SafeCleanupCandidate>()

        // App's own accessible cache/temp/APK/empty dirs
        val roots = listOfNotNull(context.cacheDir, context.externalCacheDir)
        for (root in roots) {
            root.listFiles()?.forEach { child ->
                when {
                    child.isDirectory && (child.listFiles()?.isEmpty() == true) -> {
                        list.add(
                            SafeCleanupCandidate(
                                id = "empty_${child.absolutePath}",
                                path = child.absolutePath,
                                label = "Empty dir: ${child.name}",
                                category = CleanupCategory.EMPTY_DIRECTORY,
                                sizeBytes = 0L,
                                canDeleteDirectly = true
                            )
                        )
                    }
                    child.isFile && child.name.endsWith(".apk", ignoreCase = true) -> {
                        list.add(
                            SafeCleanupCandidate(
                                id = "apk_${child.absolutePath}",
                                path = child.absolutePath,
                                label = "Cached APK: ${child.name}",
                                category = CleanupCategory.OLD_APK,
                                sizeBytes = child.length(),
                                canDeleteDirectly = true
                            )
                        )
                    }
                    child.isFile && (child.name.endsWith(".tmp", ignoreCase = true) || child.name.endsWith(".temp", ignoreCase = true)) -> {
                        list.add(
                            SafeCleanupCandidate(
                                id = "tmp_${child.absolutePath}",
                                path = child.absolutePath,
                                label = "Temp file: ${child.name}",
                                category = CleanupCategory.TEMP_FILE,
                                sizeBytes = child.length(),
                                canDeleteDirectly = true
                            )
                        )
                    }
                }
            }
        }

        // Report top app cache consumers (cleaned safely via pm trim-caches, NOT pm clear!)
        appEntries.filter { it.cacheBytes > 5L * 1024 * 1024 }
            .take(15)
            .forEach { entry ->
                list.add(
                    SafeCleanupCandidate(
                        id = "cache_${entry.packageName}",
                        path = entry.packageName,
                        label = "${entry.appLabel} cache (${formatMb(entry.cacheBytes)})",
                        category = CleanupCategory.APP_CACHE_ACCESSIBLE,
                        sizeBytes = entry.cacheBytes,
                        canDeleteDirectly = false
                    )
                )
            }

        return list
    }

    private fun getFreeBytes(): Long {
        return runCatching {
            StatFs(Environment.getDataDirectory().path).availableBytes
        }.getOrDefault(0L)
    }

    private fun formatMb(bytes: Long): String = "${bytes / (1024 * 1024)} MB"
}
