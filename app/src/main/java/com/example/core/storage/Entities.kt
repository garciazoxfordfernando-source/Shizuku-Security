package com.example.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.core.model.AppControlMode
import com.example.core.model.ExecutionMode
import com.example.core.model.OperationLogEntry
import com.example.core.model.OperationOutcome
import com.example.core.model.ReinstallRule
import com.example.core.model.RestrictedAppEntry

@Entity(tableName = "restricted_apps")
data class RestrictedAppEntity(
    @PrimaryKey val packageName: String,
    val userId: Int = 0,
    val appLabel: String,
    val mode: String,
    val originalStateSnapshotJson: String,
    val isCurrentlyRestricted: Boolean,
    val temporaryBypassUntil: Long = 0L,
    val lastAppliedAt: Long = 0L,
    val rememberOnReinstall: Boolean = false
) {
    fun toModel(): RestrictedAppEntry {
        val parsedMode = runCatching { AppControlMode.valueOf(mode) }.getOrDefault(AppControlMode.SLEEP)
        val computedState = when {
            !isCurrentlyRestricted && temporaryBypassUntil > System.currentTimeMillis() -> com.example.core.model.AppFreezeState.REACTIVATING
            !isCurrentlyRestricted -> com.example.core.model.AppFreezeState.ACTIVE
            parsedMode == AppControlMode.FREEZE_DISABLE -> com.example.core.model.AppFreezeState.FROZEN
            parsedMode == AppControlMode.FREEZE_SUSPEND -> com.example.core.model.AppFreezeState.SUSPENDED
            else -> com.example.core.model.AppFreezeState.SLEEPING
        }
        return RestrictedAppEntry(
            packageName = packageName,
            userId = userId,
            appLabel = appLabel,
            mode = parsedMode,
            originalStateSnapshotJson = originalStateSnapshotJson,
            isCurrentlyRestricted = isCurrentlyRestricted,
            temporaryBypassUntil = temporaryBypassUntil,
            lastAppliedAt = lastAppliedAt,
            rememberOnReinstall = rememberOnReinstall,
            currentFreezeState = computedState
        )
    }
}

@Entity(tableName = "reinstall_rules")
data class ReinstallRuleEntity(
    @PrimaryKey val packageName: String,
    val userId: Int = 0,
    val mode: String,
    val originalAppLabel: String,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toModel(): ReinstallRule = ReinstallRule(
        packageName = packageName,
        userId = userId,
        mode = runCatching { AppControlMode.valueOf(mode) }.getOrDefault(AppControlMode.SLEEP),
        originalAppLabel = originalAppLabel,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@Entity(tableName = "exclusions")
data class ExclusionEntity(
    @PrimaryKey val packageName: String,
    val reason: String,
    val isSystemProtected: Boolean = false,
    val addedAt: Long
)

@Entity(tableName = "baseline_packages")
data class BaselinePackageEntity(
    @PrimaryKey val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingDigestSha256: String,
    val enabledState: Int,
    val installerPackage: String?,
    val requestedPermissionsJson: String,
    val lastUpdatedAt: Long,
    val capturedAt: Long
)

@Entity(tableName = "operation_logs")
data class OperationLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val packageName: String?,
    val operationType: String,
    val previousState: String,
    val newState: String,
    val outcome: String,
    val exitCode: Int?,
    val errorMessage: String?,
    val capabilityUsed: String,
    val executionMode: String
) {
    fun toModel(): OperationLogEntry = OperationLogEntry(
        id = id,
        timestamp = timestamp,
        packageName = packageName,
        operationType = operationType,
        previousState = previousState,
        newState = newState,
        outcome = runCatching { OperationOutcome.valueOf(outcome) }.getOrDefault(OperationOutcome.SYSTEM_ERROR),
        exitCode = exitCode,
        errorMessage = errorMessage,
        capabilityUsed = capabilityUsed,
        executionMode = runCatching { ExecutionMode.valueOf(executionMode) }.getOrDefault(ExecutionMode.NONE)
    )
}
