package com.example.engine.energy

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import com.example.core.common.ManagedOperationReport
import com.example.core.common.OperationManager
import com.example.core.model.AppStandbyEntry
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OperationOutcome
import com.example.core.model.StandbyBucket
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppStandbyManager(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor,
    private val operationManager: OperationManager
) {
    suspend fun loadStandbyEntries(apps: List<InstalledAppInfo>): List<AppStandbyEntry> =
        withContext(Dispatchers.IO) {
            val usm = context.getSystemService(UsageStatsManager::class.java)
            val now = System.currentTimeMillis()
            val sixtyDaysAgo = now - 60L * 24 * 60 * 60 * 1000
            val usageMap = runCatching {
                usm?.queryUsageStats(UsageStatsManager.INTERVAL_MONTHLY, sixtyDaysAgo, now)
                    ?.associateBy { it.packageName }
                    ?: emptyMap()
            }.getOrDefault(emptyMap())

            val shizukuReady = connectionManager.state.value.isReady
            val userApps = apps.filter { !it.isSystemApp || it.isCriticalProtected }

            userApps.map { app ->
                val usage = usageMap[app.packageName]
                val lastUsed = usage?.lastTimeUsed ?: 0L
                val fgTime = usage?.totalTimeInForeground ?: 0L

                val bucket = if (shizukuReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val res = shellExecutor.execute(
                        CommandAllowlist.ShellOperation.GetStandbyBucket(app.packageName, app.userId)
                    )
                    if (res.outcome == OperationOutcome.SUCCESS) {
                        StandbyBucket.fromCli(res.stdout)
                    } else {
                        StandbyBucket.UNKNOWN
                    }
                } else {
                    StandbyBucket.UNKNOWN
                }

                val inactive = if (shizukuReady) {
                    val res = shellExecutor.execute(
                        CommandAllowlist.ShellOperation.GetInactive(app.packageName, app.userId)
                    )
                    res.stdout.trim().toBooleanStrictOrNull()
                } else {
                    null
                }

                val (recBucket, recReason) = computeDeterministicRecommendation(
                    current = bucket,
                    lastUsedMs = lastUsed,
                    nowMs = now,
                    isProtected = app.isCriticalProtected
                )

                AppStandbyEntry(
                    packageName = app.packageName,
                    appLabel = app.appLabel,
                    currentBucket = bucket,
                    isInactive = inactive,
                    lastTimeUsedMs = lastUsed,
                    totalForegroundTimeMs = fgTime,
                    recommendedBucket = recBucket,
                    recommendationReason = recReason,
                    isProtected = app.isCriticalProtected
                )
            }.sortedWith(
                compareByDescending<AppStandbyEntry> { it.recommendedBucket != null }
                    .thenBy { it.isProtected }
                    .thenBy { it.appLabel.lowercase() }
            )
        }

    suspend fun setStandbyBucket(
        packageName: String,
        userId: Int,
        bucket: StandbyBucket,
        isProtected: Boolean
    ): Boolean {
        if (isProtected) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "SET_STANDBY_BUCKET",
                previousState = "protected",
                newState = "unchanged",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Protected system/essential app cannot be restricted",
                capabilityUsed = "APP_STANDBY_BUCKET",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = "SET_STANDBY_BUCKET_${bucket.name}",
            capabilityUsed = "APP_STANDBY_BUCKET",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val beforeRes = shellExecutor.execute(
                CommandAllowlist.ShellOperation.GetStandbyBucket(packageName, userId)
            )
            val prevBucket = StandbyBucket.fromCli(beforeRes.stdout)

            val setRes = shellExecutor.execute(
                CommandAllowlist.ShellOperation.SetStandbyBucket(packageName, bucket, userId)
            )
            val afterRes = shellExecutor.execute(
                CommandAllowlist.ShellOperation.GetStandbyBucket(packageName, userId)
            )
            val postBucket = StandbyBucket.fromCli(afterRes.stdout)
            val ok = setRes.outcome == OperationOutcome.SUCCESS &&
                (postBucket == bucket || postBucket != StandbyBucket.UNKNOWN)

            ManagedOperationReport(
                outcome = if (ok) OperationOutcome.SUCCESS else setRes.outcome,
                previousState = prevBucket.cliValue,
                newState = postBucket.cliValue,
                exitCode = setRes.exitCode,
                errorMessage = setRes.errorMessage
            ) to ok
        } ?: false
    }

    suspend fun setAppInactive(packageName: String, userId: Int, inactive: Boolean, isProtected: Boolean): Boolean {
        if (isProtected && inactive) return false
        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = "SET_APP_INACTIVE_$inactive",
            capabilityUsed = "APP_STANDBY_BUCKET",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val res = shellExecutor.execute(
                CommandAllowlist.ShellOperation.SetInactive(packageName, inactive, userId)
            )
            val check = shellExecutor.execute(
                CommandAllowlist.ShellOperation.GetInactive(packageName, userId)
            )
            val actual = check.stdout.trim().toBooleanStrictOrNull()
            val ok = res.outcome == OperationOutcome.SUCCESS && (actual == null || actual == inactive)
            ManagedOperationReport(
                outcome = if (ok) OperationOutcome.SUCCESS else res.outcome,
                previousState = "inactive=${!inactive}",
                newState = "inactive=${actual ?: inactive}",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to ok
        } ?: false
    }

    private fun computeDeterministicRecommendation(
        current: StandbyBucket,
        lastUsedMs: Long,
        nowMs: Long,
        isProtected: Boolean
    ): Pair<StandbyBucket?, String?> {
        if (isProtected) return null to null
        if (lastUsedMs <= 0L) {
            return if (current != StandbyBucket.RARE && current != StandbyBucket.RESTRICTED && current != StandbyBucket.UNKNOWN) {
                StandbyBucket.RARE to "No recorded foreground usage in last 60 days"
            } else {
                null to null
            }
        }
        val daysIdle = (nowMs - lastUsedMs) / (24L * 60 * 60 * 1000)
        return when {
            daysIdle >= 30 && current != StandbyBucket.RESTRICTED ->
                StandbyBucket.RESTRICTED to "Unused for ${daysIdle}d; eligible for RESTRICTED bucket"
            daysIdle in 14..29 && current != StandbyBucket.RARE && current != StandbyBucket.RESTRICTED ->
                StandbyBucket.RARE to "Unused for ${daysIdle}d; eligible for RARE bucket"
            else -> null to null
        }
    }
}
