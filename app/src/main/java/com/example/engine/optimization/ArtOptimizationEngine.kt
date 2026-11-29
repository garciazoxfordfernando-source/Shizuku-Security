package com.example.engine.optimization

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.example.core.common.ManagedOperationReport
import com.example.core.common.OperationManager
import com.example.core.model.ArtAppStatus
import com.example.core.model.ArtCompileState
import com.example.core.model.ArtOptimizationProgress
import com.example.core.model.ArtOptimizationReport
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OperationOutcome
import com.example.core.model.OptimizationMode
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class ArtOptimizationEngine(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor,
    private val operationManager: OperationManager
) {
    private val _progress = MutableStateFlow(ArtOptimizationProgress())
    val progress: StateFlow<ArtOptimizationProgress> = _progress.asStateFlow()

    private val recentlyUpdatedPackages = ConcurrentHashMap.newKeySet<String>()

    fun markPackageRecentlyUpdated(packageName: String) {
        recentlyUpdatedPackages.add(packageName)
    }

    suspend fun inspectArtStatuses(apps: List<InstalledAppInfo>): List<ArtAppStatus> =
        withContext(Dispatchers.IO) {
            val dexoptMap: Map<String, Pair<String, String>> = if (connectionManager.state.value.isReady) {
                val res = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.Dumpsys("package", listOf("dexopt"))
                )
                if (res.outcome == OperationOutcome.SUCCESS) {
                    parseDexoptOutput(res.stdout)
                } else {
                    emptyMap()
                }
            } else {
                emptyMap()
            }

            val sevenDaysMs = 7L * 24 * 60 * 60 * 1000
            val now = System.currentTimeMillis()

            apps.map { app ->
                val (filter, reason) = dexoptMap[app.packageName] ?: ("unknown" to "unavailable")
                val state = classifyFilter(filter)
                val updatedRecently = app.packageName in recentlyUpdatedPackages ||
                    (now - app.lastUpdateTime in 0..sevenDaysMs && state != ArtCompileState.OPTIMIZED_FULL)
                val needsMaintenance = when {
                    state == ArtCompileState.NEEDS_MAINTENANCE -> true
                    app.packageName in recentlyUpdatedPackages -> true
                    state == ArtCompileState.UNKNOWN && updatedRecently -> true
                    else -> false
                }

                ArtAppStatus(
                    packageName = app.packageName,
                    appLabel = app.appLabel,
                    versionCode = app.versionCode,
                    lastUpdateTime = app.lastUpdateTime,
                    isSystemApp = app.isSystemApp,
                    currentFilter = filter,
                    compileReason = reason,
                    state = state,
                    needsReoptimization = needsMaintenance
                )
            }.sortedWith(
                compareByDescending<ArtAppStatus> { it.needsReoptimization }
                    .thenBy { it.isSystemApp }
                    .thenBy { it.appLabel.lowercase() }
            )
        }

    suspend fun reoptimizeApplications(
        statuses: List<ArtAppStatus>,
        mode: OptimizationMode = OptimizationMode.SPEED_PROFILE
    ): ArtOptimizationReport {
        val spaceBefore = getFreeDataBytes()
        if (!connectionManager.state.value.isReady) {
            return ArtOptimizationReport(
                timestamp = System.currentTimeMillis(),
                mode = mode,
                inspectedCount = statuses.size,
                queuedCount = 0,
                succeededCount = 0,
                failedCount = 0,
                skippedCount = statuses.size,
                spaceBeforeBytes = spaceBefore,
                spaceAfterBytes = spaceBefore,
                details = listOf("Shizuku is not connected or authorized; ART compilation cannot run.")
            )
        }

        if (mode == OptimizationMode.CACHE_CLEANUP) {
            val trimOk = runTrimCaches()
            val spaceAfter = getFreeDataBytes()
            return ArtOptimizationReport(
                timestamp = System.currentTimeMillis(),
                mode = mode,
                inspectedCount = statuses.size,
                queuedCount = 1,
                succeededCount = if (trimOk) 1 else 0,
                failedCount = if (trimOk) 0 else 1,
                skippedCount = statuses.size,
                spaceBeforeBytes = spaceBefore,
                spaceAfterBytes = spaceAfter,
                details = listOf(
                    if (trimOk) "System caches trimmed via pm trim-caches." else "Cache trim failed or blocked."
                )
            )
        }

        if (mode == OptimizationMode.COMBINED_MAINTENANCE) {
            runTrimCaches()
        }

        val queue = statuses.filter { it.needsReoptimization || (!it.isSystemApp && it.state == ArtCompileState.UNKNOWN) }
        val skipped = statuses.size - queue.size

        if (queue.isEmpty()) {
            val spaceAfter = getFreeDataBytes()
            return ArtOptimizationReport(
                timestamp = System.currentTimeMillis(),
                mode = mode,
                inspectedCount = statuses.size,
                queuedCount = 0,
                succeededCount = 0,
                failedCount = 0,
                skippedCount = skipped,
                spaceBeforeBytes = spaceBefore,
                spaceAfterBytes = spaceAfter,
                details = listOf("All inspected apps are already optimized; skipped unnecessary recompilation.")
            )
        }

        var succeeded = 0
        var failed = 0
        val details = mutableListOf<String>()

        _progress.value = ArtOptimizationProgress(
            isRunning = true,
            currentIndex = 0,
            totalCount = queue.size
        )

        try {
            queue.forEachIndexed { index, app ->
                _progress.value = _progress.value.copy(
                    currentIndex = index + 1,
                    currentPackage = app.packageName,
                    currentLabel = app.appLabel,
                    completedPackages = succeeded,
                    failedPackages = failed
                )

                val ok = optimizeSinglePackage(app.packageName, mode, app.currentFilter)
                if (ok) {
                    succeeded++
                    recentlyUpdatedPackages.remove(app.packageName)
                    details.add("OK: ${app.appLabel} (${mode.compilerFilter})")
                } else {
                    failed++
                    details.add("FAILED: ${app.appLabel}")
                }
            }
        } catch (c: CancellationException) {
            details.add("Cancelled by user/system.")
            throw c
        } finally {
            _progress.value = ArtOptimizationProgress(isRunning = false)
        }

        val spaceAfter = getFreeDataBytes()
        return ArtOptimizationReport(
            timestamp = System.currentTimeMillis(),
            mode = mode,
            inspectedCount = statuses.size,
            queuedCount = queue.size,
            succeededCount = succeeded,
            failedCount = failed,
            skippedCount = skipped,
            spaceBeforeBytes = spaceBefore,
            spaceAfterBytes = spaceAfter,
            details = details.take(40)
        )
    }

    suspend fun optimizeSinglePackage(
        packageName: String,
        mode: OptimizationMode,
        previousFilter: String = "unknown"
    ): Boolean {
        if (mode == OptimizationMode.CACHE_CLEANUP) {
            return runTrimCaches()
        }
        val filter = resolveCompatibleFilter(mode) ?: return false

        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = "ART_COMPILE_${filter.uppercase()}",
            capabilityUsed = "ART_OPTIMIZATION",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val res = shellExecutor.execute(
                CommandAllowlist.ShellOperation.ArtCompile(
                    packageName = packageName,
                    filter = filter,
                    force = true
                )
            )
            val verifiedSuccess = res.outcome == OperationOutcome.SUCCESS &&
                (res.stdout.contains("Success", ignoreCase = true) || res.exitCode == 0)

            val postFilter = if (verifiedSuccess) {
                val verifyRes = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.Dumpsys("package", listOf("dexopt"))
                )
                parseDexoptOutput(verifyRes.stdout)[packageName]?.first ?: filter
            } else {
                previousFilter
            }

            ManagedOperationReport(
                outcome = if (verifiedSuccess) OperationOutcome.SUCCESS else res.outcome,
                previousState = "filter=$previousFilter",
                newState = "filter=$postFilter",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage ?: if (!verifiedSuccess) res.stdout.take(200) else null
            ) to verifiedSuccess
        } ?: false
    }

    private suspend fun runTrimCaches(): Boolean {
        return operationManager.runSystemOperation(
            packageName = null,
            operationType = "STORAGE_TRIM_CACHES",
            capabilityUsed = "STORAGE_TRIM_CACHES",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val freeBefore = getFreeDataBytes()
            val targetBytes = (freeBefore + 2L * 1024 * 1024 * 1024).coerceAtLeast(1024L * 1024 * 1024)
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.TrimCaches(targetBytes))
            val freeAfter = getFreeDataBytes()
            val ok = res.outcome == OperationOutcome.SUCCESS
            ManagedOperationReport(
                outcome = res.outcome,
                previousState = "free=${freeBefore / (1024 * 1024)}MB",
                newState = "free=${freeAfter / (1024 * 1024)}MB",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to ok
        } ?: false
    }

    private fun resolveCompatibleFilter(mode: OptimizationMode): String? {
        return when (mode) {
            OptimizationMode.SPEED_PROFILE, OptimizationMode.COMBINED_MAINTENANCE -> "speed-profile"
            OptimizationMode.SPEED -> "speed"
            OptimizationMode.STORAGE_SAVER -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "verify" else "quicken"
            }
            OptimizationMode.CACHE_CLEANUP -> null
        }
    }

    private fun parseDexoptOutput(raw: String): Map<String, Pair<String, String>> {
        val map = mutableMapOf<String, Pair<String, String>>()
        var currentPkg: String? = null
        val pkgRegex = Regex("""^\s*\[([a-zA-Z0-9_.]+)\]""")
        val statusRegex = Regex("""status=([a-zA-Z0-9_-]+).*?reason=([a-zA-Z0-9_-]+)""")

        for (line in raw.lineSequence()) {
            pkgRegex.find(line)?.let { match ->
                currentPkg = match.groupValues[1]
            }
            val pkg = currentPkg ?: continue
            statusRegex.find(line)?.let { match ->
                map[pkg] = match.groupValues[1] to match.groupValues[2]
            }
        }
        return map
    }

    private fun classifyFilter(filter: String): ArtCompileState {
        return when (filter.lowercase()) {
            "speed-profile", "everything-profile" -> ArtCompileState.OPTIMIZED_PROFILE
            "speed", "everything" -> ArtCompileState.OPTIMIZED_FULL
            "verify", "quicken", "extract", "run-from-apk", "space-profile", "space", "assume-verified" ->
                ArtCompileState.NEEDS_MAINTENANCE
            else -> ArtCompileState.UNKNOWN
        }
    }

    fun getFreeDataBytes(): Long {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes
        }.getOrDefault(0L)
    }
}
