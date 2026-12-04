package com.example.engine.appcontrol

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.core.common.ManagedOperationReport
import com.example.core.common.MultiUserProfileHelper
import com.example.core.common.OperationManager
import com.example.core.model.AppControlMode
import com.example.core.model.AppFreezeState
import com.example.core.model.OperationOutcome
import com.example.core.model.OriginalAppStateSnapshot
import com.example.core.model.StandbyBucket
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import com.example.core.storage.ReinstallRuleEntity
import com.example.core.storage.RestrictedAppEntity
import com.example.core.storage.dao.ReinstallRuleDao
import com.example.core.storage.dao.RestrictedAppDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

data class ReconcileSummary(
    val checkedCount: Int,
    val removedOrphanedCount: Int,
    val correctedStateCount: Int
)

class AppLifecycleController(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor,
    private val restrictedAppDao: RestrictedAppDao,
    private val reinstallRuleDao: ReinstallRuleDao,
    private val criticalAppProtector: CriticalAppProtector,
    private val multiUserHelper: MultiUserProfileHelper,
    private val operationManager: OperationManager,
    private val foregroundWatcherProvider: () -> ForegroundAppWatcher
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val managedOps = listOf("RUN_ANY_IN_BACKGROUND", "WAKE_LOCK", "START_FOREGROUND")
    private val reactivatingPackages = ConcurrentHashMap.newKeySet<String>()

    fun isReactivating(packageName: String): Boolean = packageName in reactivatingPackages

    /**
     * Resolves the real, observable freeze state of a package directly from Android PackageManager,
     * AppOps, and active runtime conditions, rather than relying on potentially stale database records.
     */
    suspend fun resolveFreezeState(packageName: String): AppFreezeState = withContext(Dispatchers.IO) {
        val protection = criticalAppProtector.checkProtection(packageName)
        if (protection.isProtected) {
            return@withContext AppFreezeState.PROTECTED
        }

        if (reactivatingPackages.contains(packageName)) {
            return@withContext AppFreezeState.REACTIVATING
        }

        val pm = context.packageManager
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull() ?: return@withContext AppFreezeState.INACTIVE

        if (!appInfo.enabled) {
            return@withContext AppFreezeState.FROZEN
        }

        val isSuspended = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (appInfo.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        } else {
            false
        }
        if (isSuspended) {
            return@withContext AppFreezeState.SUSPENDED
        }

        val entry = restrictedAppDao.getByPackage(packageName)
        val now = System.currentTimeMillis()
        if (entry != null && entry.temporaryBypassUntil > now) {
            return@withContext AppFreezeState.REACTIVATING
        }

        if (entry != null && entry.isCurrentlyRestricted && entry.mode == AppControlMode.SLEEP.name) {
            return@withContext AppFreezeState.SLEEPING
        }

        val usage = foregroundWatcherProvider().classifyAppUsage(packageName)
        return@withContext when (usage) {
            AppUsageClassification.IN_USE -> AppFreezeState.ACTIVE
            AppUsageClassification.IDLE -> AppFreezeState.INACTIVE
            AppUsageClassification.UNKNOWN -> AppFreezeState.ACTIVE // Conservative: never assume idle
        }
    }

    /**
     * Synchronizes Android's real system package states with the internal database without
     * mass unfreezing or running unverified privileged operations during device boot.
     */
    suspend fun reconcileRealState(): ReconcileSummary = withContext(Dispatchers.IO) {
        val entries = restrictedAppDao.getAll()
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        var orphaned = 0
        var corrected = 0

        for (entry in entries) {
            val appInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(entry.packageName, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(entry.packageName, 0)
                }
            }.getOrNull()

            if (appInfo == null) {
                // Package was uninstalled while device was off
                restrictedAppDao.deleteByPackage(entry.packageName)
                orphaned++
                continue
            }

            val isActuallyDisabled = !appInfo.enabled
            val isActuallySuspended = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                (appInfo.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
            } else {
                false
            }

            val expectedRestricted = entry.isCurrentlyRestricted && (entry.temporaryBypassUntil <= now)
            var needsCorrection = false
            var correctedRestricted = entry.isCurrentlyRestricted

            when (entry.mode) {
                AppControlMode.FREEZE_DISABLE.name -> {
                    if (expectedRestricted && !isActuallyDisabled) {
                        // Package was re-enabled outside or on boot; update DB
                        correctedRestricted = false
                        needsCorrection = true
                    } else if (!expectedRestricted && isActuallyDisabled && entry.temporaryBypassUntil <= now) {
                        correctedRestricted = true
                        needsCorrection = true
                    }
                }
                AppControlMode.FREEZE_SUSPEND.name -> {
                    if (expectedRestricted && !isActuallySuspended) {
                        correctedRestricted = false
                        needsCorrection = true
                    } else if (!expectedRestricted && isActuallySuspended && entry.temporaryBypassUntil <= now) {
                        correctedRestricted = true
                        needsCorrection = true
                    }
                }
                else -> Unit
            }

            if (needsCorrection) {
                restrictedAppDao.upsert(entry.copy(isCurrentlyRestricted = correctedRestricted))
                corrected++
            }
        }

        ReconcileSummary(
            checkedCount = entries.size,
            removedOrphanedCount = orphaned,
            correctedStateCount = corrected
        )
    }

    suspend fun restrictApp(
        packageName: String,
        userId: Int,
        appLabel: String,
        mode: AppControlMode,
        rememberOnReinstall: Boolean
    ): Boolean {
        val protection = criticalAppProtector.checkProtection(packageName)
        if (protection.isProtected) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "RESTRICT_${mode.name}",
                previousState = "unrestricted",
                newState = "blocked_by_protection",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Protected app: ${protection.reason}",
                capabilityUsed = "CRITICAL_APP_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        if (!multiUserHelper.isCrossUserOperationAllowed(userId, connectionManager.state.value.executionMode)) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "RESTRICT_${mode.name}",
                previousState = "user_$userId",
                newState = "cross_user_blocked",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Cross-profile control blocked under current privilege level",
                capabilityUsed = "CROSS_USER_CONTROL",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        if (!connectionManager.state.value.isReady) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "RESTRICT_${mode.name}",
                previousState = "unrestricted",
                newState = "shizuku_required",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Shizuku is not connected or authorized",
                capabilityUsed = mode.name,
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = "APPLY_${mode.name}",
            capabilityUsed = mode.name,
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val existing = restrictedAppDao.getByPackage(packageName)
            // CRITICAL: Preserve existing original snapshot if already saved!
            val snapshotJson = existing?.originalStateSnapshotJson?.takeIf { it.isNotBlank() }
                ?: json.encodeToString(captureOriginalSnapshot(packageName, userId))

            val snapshot = json.decodeFromString<OriginalAppStateSnapshot>(snapshotJson)

            // If switching from another freeze mode, undo previous freeze method first cleanly
            if (existing != null && existing.isCurrentlyRestricted && existing.mode != mode.name) {
                when (runCatching { AppControlMode.valueOf(existing.mode) }.getOrNull()) {
                    AppControlMode.FREEZE_DISABLE -> {
                        if (snapshot.wasEnabled) {
                            shellExecutor.execute(CommandAllowlist.ShellOperation.EnablePackage(packageName, userId))
                        }
                    }
                    AppControlMode.FREEZE_SUSPEND -> {
                        if (!snapshot.wasSuspended && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            shellExecutor.execute(CommandAllowlist.ShellOperation.UnsuspendPackage(packageName, userId))
                        }
                    }
                    else -> Unit
                }
            }

            val applyResult = applyModeInternal(packageName, userId, mode)
            val now = System.currentTimeMillis()
            val verifiedOk = applyResult.first == OperationOutcome.SUCCESS ||
                applyResult.first == OperationOutcome.PARTIAL

            if (verifiedOk) {
                restrictedAppDao.upsert(
                    RestrictedAppEntity(
                        packageName = packageName,
                        userId = userId,
                        appLabel = appLabel,
                        mode = mode.name,
                        originalStateSnapshotJson = snapshotJson,
                        isCurrentlyRestricted = true,
                        temporaryBypassUntil = 0L,
                        lastAppliedAt = now,
                        rememberOnReinstall = rememberOnReinstall
                    )
                )
                if (rememberOnReinstall) {
                    reinstallRuleDao.upsert(
                        ReinstallRuleEntity(
                            packageName = packageName,
                            userId = userId,
                            mode = mode.name,
                            originalAppLabel = appLabel,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }
            }

            ManagedOperationReport(
                outcome = applyResult.first,
                previousState = existing?.mode ?: "ACTIVE",
                newState = if (verifiedOk) mode.name else "FAILED",
                exitCode = applyResult.second,
                errorMessage = applyResult.third
            ) to verifiedOk
        } ?: false
    }

    suspend fun restoreAndRemove(packageName: String): Boolean {
        val entry = restrictedAppDao.getByPackage(packageName) ?: return false
        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = "RESTORE_REMOVE",
            capabilityUsed = "APP_RESTORE",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val (outcome, exitCode, error) = restoreFromSnapshotInternal(entry)
            if (outcome == OperationOutcome.SUCCESS || outcome == OperationOutcome.PARTIAL) {
                restrictedAppDao.deleteByPackage(packageName)
            }
            ManagedOperationReport(
                outcome = outcome,
                previousState = entry.mode,
                newState = if (outcome == OperationOutcome.SUCCESS) "RESTORED_ORIGINAL" else "PARTIAL_OR_FAILED",
                exitCode = exitCode,
                errorMessage = error
            ) to (outcome == OperationOutcome.SUCCESS || outcome == OperationOutcome.PARTIAL)
        } ?: false
    }

    /**
     * Temporarily wakes an app for manual user opening with priority over auto-freeze.
     * Accurately expands bypass timestamp and reschedules re-evaluation check after expiry.
     */
    suspend fun temporarilyWakeApp(packageName: String, bypassDurationMs: Long = 60_000L): Boolean {
        reactivatingPackages.add(packageName)
        return try {
            val entry = restrictedAppDao.getByPackage(packageName) ?: return false
            operationManager.runSystemOperation(
                packageName = packageName,
                operationType = "TEMPORARY_WAKE",
                capabilityUsed = "APP_TEMP_WAKE",
                executionModeProvider = { connectionManager.state.value.executionMode }
            ) {
                val (outcome, exitCode, error) = restoreFromSnapshotInternal(entry)
                val ok = outcome == OperationOutcome.SUCCESS || outcome == OperationOutcome.PARTIAL
                val now = System.currentTimeMillis()
                val newBypass = max(entry.temporaryBypassUntil, now + bypassDurationMs)

                if (ok) {
                    restrictedAppDao.upsert(
                        entry.copy(
                            isCurrentlyRestricted = false,
                            temporaryBypassUntil = newBypass
                        )
                    )
                    // Schedule check after the temporary bypass expires
                    val delaySec = ((newBypass - now) / 1000L).toInt().coerceAtLeast(3)
                    foregroundWatcherProvider().scheduleExitReapply(packageName, delaySec)
                }

                ManagedOperationReport(
                    outcome = outcome,
                    previousState = entry.mode,
                    newState = if (ok) "TEMP_AWAKE" else "WAKE_FAILED",
                    exitCode = exitCode,
                    errorMessage = error
                ) to ok
            } ?: false
        } finally {
            reactivatingPackages.remove(packageName)
        }
    }

    /**
     * Reapplies restriction with mandatory immediate validation before executing the shell command.
     * Cancels immediately if:
     * - Temporary manual bypass is still active
     * - Package is in the process of reactivating
     * - Package is currently in use (or state is UNKNOWN)
     * - Package is already frozen/suspended in Android
     * - Package is protected or excluded
     */
    suspend fun reapplyRestrictionIfNeeded(packageName: String): Boolean {
        // 1. Fetch fresh DB entry
        val entry = restrictedAppDao.getByPackage(packageName) ?: return false
        if (entry.isCurrentlyRestricted) return true

        val now = System.currentTimeMillis()

        // 2. Cancellation check A: active manual bypass
        if (entry.temporaryBypassUntil > now) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "REAPPLY_CHECK",
                previousState = "TEMP_AWAKE",
                newState = "CANCELLED_BYPASS_ACTIVE",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Active temporary manual bypass valid until ${entry.temporaryBypassUntil} (remaining: ${(entry.temporaryBypassUntil - now) / 1000}s)",
                capabilityUsed = "MANUAL_BYPASS_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            val remainingSec = ((entry.temporaryBypassUntil - now) / 1000L).toInt().coerceAtLeast(3)
            foregroundWatcherProvider().scheduleExitReapply(packageName, remainingSec)
            return false
        }

        // 3. Cancellation check B: currently reactivating
        if (reactivatingPackages.contains(packageName)) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "REAPPLY_CHECK",
                previousState = "REACTIVATING",
                newState = "CANCELLED_REACTIVATING",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Application is actively in the process of reactivating",
                capabilityUsed = "REACTIVATION_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        // 4. Cancellation check C: app is in use or unknown
        val usage = foregroundWatcherProvider().classifyAppUsage(packageName)
        if (usage == AppUsageClassification.IN_USE) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "REAPPLY_CHECK",
                previousState = "IN_USE",
                newState = "CANCELLED_IN_USE",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Application is currently in use by the user; re-freeze cancelled",
                capabilityUsed = "USAGE_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            foregroundWatcherProvider().scheduleExitReapply(packageName, 15)
            return false
        }

        if (usage == AppUsageClassification.UNKNOWN) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "REAPPLY_CHECK",
                previousState = "UNKNOWN",
                newState = "CANCELLED_UNKNOWN_STATE",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Foreground usage state cannot be verified safely (UNKNOWN); re-freeze cancelled as precaution",
                capabilityUsed = "USAGE_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        // 5. Cancellation check D: critical or excluded app
        val protection = criticalAppProtector.checkProtection(packageName)
        if (protection.isProtected) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "REAPPLY_CHECK",
                previousState = "PROTECTED",
                newState = "CANCELLED_PROTECTED",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Application is protected or excluded: ${protection.reason}",
                capabilityUsed = "CRITICAL_APP_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        // 6. Avoid repeated commands if already frozen/suspended in Android
        val realState = resolveFreezeState(packageName)
        val mode = runCatching { AppControlMode.valueOf(entry.mode) }.getOrDefault(AppControlMode.SLEEP)

        if (realState == AppFreezeState.FROZEN && mode == AppControlMode.FREEZE_DISABLE) {
            restrictedAppDao.upsert(entry.copy(isCurrentlyRestricted = true))
            return true
        }
        if (realState == AppFreezeState.SUSPENDED && mode == AppControlMode.FREEZE_SUSPEND) {
            restrictedAppDao.upsert(entry.copy(isCurrentlyRestricted = true))
            return true
        }

        return restrictApp(
            packageName = entry.packageName,
            userId = entry.userId,
            appLabel = entry.appLabel,
            mode = mode,
            rememberOnReinstall = entry.rememberOnReinstall
        )
    }

    suspend fun restoreAllFrozen(): Int {
        val frozen = restrictedAppDao.getAll().filter {
            it.isCurrentlyRestricted &&
                (it.mode == AppControlMode.FREEZE_DISABLE.name || it.mode == AppControlMode.FREEZE_SUSPEND.name)
        }
        var restored = 0
        for (entry in frozen) {
            val ok = temporarilyWakeApp(entry.packageName, bypassDurationMs = 120_000L)
            if (ok) restored++
        }
        return restored
    }

    suspend fun updateRememberOnReinstall(packageName: String, remember: Boolean) {
        val entry = restrictedAppDao.getByPackage(packageName) ?: return
        restrictedAppDao.upsert(entry.copy(rememberOnReinstall = remember))
        val now = System.currentTimeMillis()
        if (remember) {
            reinstallRuleDao.upsert(
                ReinstallRuleEntity(
                    packageName = entry.packageName,
                    userId = entry.userId,
                    mode = entry.mode,
                    originalAppLabel = entry.appLabel,
                    createdAt = now,
                    updatedAt = now
                )
            )
        } else {
            reinstallRuleDao.deleteByPackage(packageName)
        }
    }

    private suspend fun captureOriginalSnapshot(
        packageName: String,
        userId: Int
    ): OriginalAppStateSnapshot = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull()

        val enabledSetting = runCatching { pm.getApplicationEnabledSetting(packageName) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        val wasEnabled = appInfo?.enabled ?: true
        val wasSuspended = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && appInfo != null) {
            (appInfo.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        } else {
            false
        }

        val bucket = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.GetStandbyBucket(packageName, userId))
            if (res.outcome == OperationOutcome.SUCCESS) StandbyBucket.fromCli(res.stdout).cliValue else null
        } else {
            null
        }

        val inactive = shellExecutor.execute(CommandAllowlist.ShellOperation.GetInactive(packageName, userId))
            .takeIf { it.outcome == OperationOutcome.SUCCESS }
            ?.stdout?.trim()?.toBooleanStrictOrNull()

        val opsMap = mutableMapOf<String, String>()
        for (op in managedOps) {
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.AppOpsGet(packageName, op, userId))
            if (res.outcome == OperationOutcome.SUCCESS) {
                opsMap[op] = parseAppOpMode(res.stdout)
            }
        }

        OriginalAppStateSnapshot(
            packageName = packageName,
            userId = userId,
            wasEnabled = wasEnabled,
            enabledSetting = enabledSetting,
            wasSuspended = wasSuspended,
            originalStandbyBucket = bucket,
            originalInactive = inactive,
            originalAppOps = opsMap,
            capturedAt = System.currentTimeMillis()
        )
    }

    private suspend fun applyModeInternal(
        packageName: String,
        userId: Int,
        mode: AppControlMode
    ): Triple<OperationOutcome, Int?, String?> {
        return when (mode) {
            AppControlMode.SLEEP -> {
                var successCount = 0
                var lastErr: String? = null
                var lastCode: Int? = 0

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val bucketRes = shellExecutor.execute(
                        CommandAllowlist.ShellOperation.SetStandbyBucket(packageName, StandbyBucket.RESTRICTED, userId)
                    )
                    if (bucketRes.outcome == OperationOutcome.SUCCESS) successCount++ else lastErr = bucketRes.errorMessage
                    lastCode = bucketRes.exitCode
                }

                val opRes = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.AppOpsSet(packageName, "RUN_ANY_IN_BACKGROUND", "ignore", userId)
                )
                if (opRes.outcome == OperationOutcome.SUCCESS) successCount++ else lastErr = opRes.errorMessage
                lastCode = opRes.exitCode

                val inactiveRes = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.SetInactive(packageName, true, userId)
                )
                if (inactiveRes.outcome == OperationOutcome.SUCCESS) successCount++

                val stopRes = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.ForceStop(packageName, userId)
                )
                if (stopRes.outcome == OperationOutcome.SUCCESS) successCount++ else lastErr = stopRes.errorMessage

                val outcome = when {
                    successCount >= 3 -> OperationOutcome.SUCCESS
                    successCount > 0 -> OperationOutcome.PARTIAL
                    else -> OperationOutcome.SYSTEM_ERROR
                }
                Triple(outcome, lastCode, lastErr)
            }

            AppControlMode.FREEZE_SUSPEND -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    return Triple(
                        OperationOutcome.UNSUPPORTED,
                        null,
                        "pm suspend requires Android 9 (API 28) or higher"
                    )
                }
                val res = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.SuspendPackage(packageName, userId)
                )
                shellExecutor.execute(CommandAllowlist.ShellOperation.ForceStop(packageName, userId))
                Triple(res.outcome, res.exitCode, res.errorMessage)
            }

            AppControlMode.FREEZE_DISABLE -> {
                val res = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.DisableUser(packageName, userId)
                )
                val verifiedDisabled = runCatching {
                    val info = context.packageManager.getApplicationInfo(packageName, 0)
                    !info.enabled
                }.getOrDefault(res.outcome == OperationOutcome.SUCCESS)
                val outcome = if (res.outcome == OperationOutcome.SUCCESS && verifiedDisabled) {
                    OperationOutcome.SUCCESS
                } else if (res.outcome == OperationOutcome.SUCCESS) {
                    OperationOutcome.PARTIAL
                } else {
                    res.outcome
                }
                Triple(outcome, res.exitCode, res.errorMessage)
            }
        }
    }

    private suspend fun restoreFromSnapshotInternal(
        entry: RestrictedAppEntity
    ): Triple<OperationOutcome, Int?, String?> {
        if (!connectionManager.state.value.isReady) {
            return Triple(OperationOutcome.BLOCKED, null, "Shizuku is required to restore system restrictions")
        }

        val snapshot = runCatching {
            json.decodeFromString<OriginalAppStateSnapshot>(entry.originalStateSnapshotJson)
        }.getOrNull() ?: return Triple(
            OperationOutcome.SYSTEM_ERROR,
            null,
            "Corrupted original state snapshot"
        )

        var failures = 0
        var lastCode: Int? = 0
        var lastError: String? = null

        // Restore package enable state ONLY if originally enabled
        if (snapshot.wasEnabled) {
            val enableRes = shellExecutor.execute(
                CommandAllowlist.ShellOperation.EnablePackage(entry.packageName, entry.userId)
            )
            if (enableRes.outcome != OperationOutcome.SUCCESS) {
                failures++
                lastCode = enableRes.exitCode
                lastError = enableRes.errorMessage
            }
        }

        // Restore suspend state ONLY if originally not suspended
        if (!snapshot.wasSuspended && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val unsuspendRes = shellExecutor.execute(
                CommandAllowlist.ShellOperation.UnsuspendPackage(entry.packageName, entry.userId)
            )
            if (unsuspendRes.outcome != OperationOutcome.SUCCESS) {
                failures++
                lastCode = unsuspendRes.exitCode
                lastError = unsuspendRes.errorMessage
            }
        }

        // Restore exact AppOps modes captured before restriction
        for ((op, originalMode) in snapshot.originalAppOps) {
            val res = shellExecutor.execute(
                CommandAllowlist.ShellOperation.AppOpsSet(entry.packageName, op, originalMode, entry.userId)
            )
            if (res.outcome != OperationOutcome.SUCCESS) {
                failures++
                lastCode = res.exitCode
                lastError = res.errorMessage
            }
        }

        // Restore original standby bucket if captured
        snapshot.originalStandbyBucket?.let { bucketStr ->
            val bucket = StandbyBucket.fromCli(bucketStr)
            if (bucket != StandbyBucket.UNKNOWN && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val res = shellExecutor.execute(
                    CommandAllowlist.ShellOperation.SetStandbyBucket(entry.packageName, bucket, entry.userId)
                )
                if (res.outcome != OperationOutcome.SUCCESS) failures++
            }
        }

        // Restore original inactive state if captured
        snapshot.originalInactive?.let { wasInactive ->
            shellExecutor.execute(
                CommandAllowlist.ShellOperation.SetInactive(entry.packageName, wasInactive, entry.userId)
            )
        }

        val outcome = when {
            failures == 0 -> OperationOutcome.SUCCESS
            failures < 3 -> OperationOutcome.PARTIAL
            else -> OperationOutcome.SYSTEM_ERROR
        }
        return Triple(outcome, lastCode, lastError)
    }

    private fun parseAppOpMode(stdout: String): String {
        val lower = stdout.lowercase()
        return when {
            lower.contains(": default") -> "default"
            lower.contains(": ignore") -> "ignore"
            lower.contains(": deny") -> "deny"
            lower.contains(": allow") -> "allow"
            else -> "default"
        }
    }
}
