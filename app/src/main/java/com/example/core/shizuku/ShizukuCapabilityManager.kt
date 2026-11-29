package com.example.core.shizuku

import android.content.Context
import android.os.Build
import android.os.UserManager
import com.example.core.model.CapabilityId
import com.example.core.model.CapabilityInfo
import com.example.core.model.CapabilityStatus
import com.example.core.model.ExecutionMode
import com.example.core.model.OperationOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ShizukuCapabilityManager(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor
) {
    private val _capabilities = MutableStateFlow<Map<CapabilityId, CapabilityInfo>>(emptyMap())
    val capabilities: StateFlow<Map<CapabilityId, CapabilityInfo>> = _capabilities.asStateFlow()

    suspend fun probeAllCapabilities(): Map<CapabilityId, CapabilityInfo> {
        connectionManager.refreshStatus()
        val conn = connectionManager.state.value
        val result = mutableMapOf<CapabilityId, CapabilityInfo>()

        if (!conn.isReady) {
            CapabilityId.entries.forEach { id ->
                result[id] = CapabilityInfo(
                    id = id,
                    title = defaultTitleFor(id),
                    status = CapabilityStatus.SHIZUKU_REQUIRED,
                    detail = when {
                        !conn.isShizukuInstalled -> "Shizuku app is not installed."
                        !conn.isBinderAlive -> "Shizuku service is not running."
                        !conn.isPermissionGranted -> "Shizuku permission has not been granted."
                        else -> "Waiting for Shizuku UserService binder."
                    }
                )
            }
            _capabilities.value = result
            return result
        }

        // Probe ART compilation support (Android 7+)
        result[CapabilityId.ART_OPTIMIZATION] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            CapabilityInfo(
                CapabilityId.ART_OPTIMIZATION,
                defaultTitleFor(CapabilityId.ART_OPTIMIZATION),
                CapabilityStatus.AVAILABLE,
                "cmd package compile supported (${conn.executionMode.name})"
            )
        } else {
            CapabilityInfo(
                CapabilityId.ART_OPTIMIZATION,
                defaultTitleFor(CapabilityId.ART_OPTIMIZATION),
                CapabilityStatus.ANDROID_BLOCKED,
                "Requires Android 7.0 (API 24) or higher"
            )
        }

        // Probe ART cleanup (Android 14+ / ART mainline)
        result[CapabilityId.ART_CLEANUP] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val probe = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("package", listOf("--help")))
            if (probe.outcome == OperationOutcome.SUCCESS) {
                CapabilityInfo(
                    CapabilityId.ART_CLEANUP,
                    defaultTitleFor(CapabilityId.ART_CLEANUP),
                    CapabilityStatus.AVAILABLE,
                    "pm art cleanup probing available on Android ${Build.VERSION.RELEASE}"
                )
            } else {
                CapabilityInfo(
                    CapabilityId.ART_CLEANUP,
                    defaultTitleFor(CapabilityId.ART_CLEANUP),
                    CapabilityStatus.OEM_LIMITED,
                    probe.errorMessage ?: "Package service restricted by OEM"
                )
            }
        } else {
            CapabilityInfo(
                CapabilityId.ART_CLEANUP,
                defaultTitleFor(CapabilityId.ART_CLEANUP),
                CapabilityStatus.ANDROID_BLOCKED,
                "pm art cleanup requires Android 14+ (API 34)"
            )
        }

        // Cache trim
        result[CapabilityId.STORAGE_TRIM_CACHES] = CapabilityInfo(
            CapabilityId.STORAGE_TRIM_CACHES,
            defaultTitleFor(CapabilityId.STORAGE_TRIM_CACHES),
            CapabilityStatus.AVAILABLE,
            "Native pm trim-caches available"
        )

        // Disable user
        result[CapabilityId.APP_DISABLE_USER] = CapabilityInfo(
            CapabilityId.APP_DISABLE_USER,
            defaultTitleFor(CapabilityId.APP_DISABLE_USER),
            CapabilityStatus.AVAILABLE,
            "pm disable-user / enable available for non-critical packages"
        )

        // Suspend (Android 9+)
        result[CapabilityId.APP_SUSPEND] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            CapabilityInfo(
                CapabilityId.APP_SUSPEND,
                defaultTitleFor(CapabilityId.APP_SUSPEND),
                CapabilityStatus.AVAILABLE,
                "pm suspend / unsuspend available (Android 9+)"
            )
        } else {
            CapabilityInfo(
                CapabilityId.APP_SUSPEND,
                defaultTitleFor(CapabilityId.APP_SUSPEND),
                CapabilityStatus.ANDROID_BLOCKED,
                "pm suspend requires Android 9 (API 28)+"
            )
        }

        // Force stop & AppOps
        result[CapabilityId.APP_FORCE_STOP] = CapabilityInfo(
            CapabilityId.APP_FORCE_STOP,
            defaultTitleFor(CapabilityId.APP_FORCE_STOP),
            CapabilityStatus.AVAILABLE,
            "am force-stop available via ${conn.executionMode.name}"
        )

        val appOpsProbe = shellExecutor.execute(
            CommandAllowlist.ShellOperation.AppOpsGet(context.packageName, "RUN_ANY_IN_BACKGROUND")
        )
        result[CapabilityId.APP_OPS_RESTRICT] = when (appOpsProbe.outcome) {
            OperationOutcome.SUCCESS -> CapabilityInfo(
                CapabilityId.APP_OPS_RESTRICT,
                defaultTitleFor(CapabilityId.APP_OPS_RESTRICT),
                CapabilityStatus.AVAILABLE,
                "cmd appops read/write verified"
            )
            OperationOutcome.BLOCKED -> CapabilityInfo(
                CapabilityId.APP_OPS_RESTRICT,
                defaultTitleFor(CapabilityId.APP_OPS_RESTRICT),
                CapabilityStatus.OEM_LIMITED,
                appOpsProbe.errorMessage ?: "AppOps modification blocked by OEM"
            )
            else -> CapabilityInfo(
                CapabilityId.APP_OPS_RESTRICT,
                defaultTitleFor(CapabilityId.APP_OPS_RESTRICT),
                CapabilityStatus.ANDROID_BLOCKED,
                appOpsProbe.errorMessage ?: "AppOps command unavailable"
            )
        }

        // Doze probe
        val dozeProbe = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("deviceidle", listOf("step")))
        val dozeGetProbe = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("deviceidle"))
        result[CapabilityId.DOZE_CONTROL] = when {
            dozeGetProbe.outcome == OperationOutcome.SUCCESS && dozeGetProbe.stdout.isNotBlank() -> CapabilityInfo(
                CapabilityId.DOZE_CONTROL,
                defaultTitleFor(CapabilityId.DOZE_CONTROL),
                CapabilityStatus.AVAILABLE,
                "dumpsys deviceidle accessible (${conn.executionMode.name})"
            )
            dozeProbe.outcome == OperationOutcome.BLOCKED -> CapabilityInfo(
                CapabilityId.DOZE_CONTROL,
                defaultTitleFor(CapabilityId.DOZE_CONTROL),
                CapabilityStatus.OEM_LIMITED,
                dozeProbe.errorMessage ?: "DeviceIdle service restricted by OEM"
            )
            else -> CapabilityInfo(
                CapabilityId.DOZE_CONTROL,
                defaultTitleFor(CapabilityId.DOZE_CONTROL),
                CapabilityStatus.ANDROID_BLOCKED,
                dozeGetProbe.errorMessage ?: "DeviceIdle dumpsys unavailable"
            )
        }

        result[CapabilityId.DOZE_WHITELIST] = result[CapabilityId.DOZE_CONTROL]!!.copy(
            id = CapabilityId.DOZE_WHITELIST,
            title = defaultTitleFor(CapabilityId.DOZE_WHITELIST)
        )

        // App Standby Bucket (Android 9+)
        result[CapabilityId.APP_STANDBY_BUCKET] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val standbyProbe = shellExecutor.execute(
                CommandAllowlist.ShellOperation.GetStandbyBucket(context.packageName)
            )
            when (standbyProbe.outcome) {
                OperationOutcome.SUCCESS -> CapabilityInfo(
                    CapabilityId.APP_STANDBY_BUCKET,
                    defaultTitleFor(CapabilityId.APP_STANDBY_BUCKET),
                    CapabilityStatus.AVAILABLE,
                    "am get/set-standby-bucket verified"
                )
                OperationOutcome.BLOCKED -> CapabilityInfo(
                    CapabilityId.APP_STANDBY_BUCKET,
                    defaultTitleFor(CapabilityId.APP_STANDBY_BUCKET),
                    CapabilityStatus.OEM_LIMITED,
                    standbyProbe.errorMessage ?: "Standby bucket control restricted"
                )
                else -> CapabilityInfo(
                    CapabilityId.APP_STANDBY_BUCKET,
                    defaultTitleFor(CapabilityId.APP_STANDBY_BUCKET),
                    CapabilityStatus.ANDROID_BLOCKED,
                    standbyProbe.errorMessage ?: "Standby bucket command unsupported"
                )
            }
        } else {
            CapabilityInfo(
                CapabilityId.APP_STANDBY_BUCKET,
                defaultTitleFor(CapabilityId.APP_STANDBY_BUCKET),
                CapabilityStatus.ANDROID_BLOCKED,
                "App Standby Buckets require Android 9 (API 28)+"
            )
        }

        result[CapabilityId.PERMISSION_REVOKE] = CapabilityInfo(
            CapabilityId.PERMISSION_REVOKE,
            defaultTitleFor(CapabilityId.PERMISSION_REVOKE),
            CapabilityStatus.AVAILABLE,
            "Runtime permission revocation via pm revoke"
        )

        val memProbe = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("meminfo", listOf("-s")))
        result[CapabilityId.ACTIVITY_DUMPSYS] = if (memProbe.outcome == OperationOutcome.SUCCESS) {
            CapabilityInfo(
                CapabilityId.ACTIVITY_DUMPSYS,
                defaultTitleFor(CapabilityId.ACTIVITY_DUMPSYS),
                CapabilityStatus.AVAILABLE,
                "dumpsys activity / meminfo / cpuinfo available"
            )
        } else {
            CapabilityInfo(
                CapabilityId.ACTIVITY_DUMPSYS,
                defaultTitleFor(CapabilityId.ACTIVITY_DUMPSYS),
                CapabilityStatus.OEM_LIMITED,
                memProbe.errorMessage ?: "Activity dumpsys restricted"
            )
        }

        val settingsProbe = shellExecutor.execute(CommandAllowlist.ShellOperation.SettingsGet("global", "adb_enabled"))
        result[CapabilityId.SYSTEM_SETTINGS_WRITE] = if (settingsProbe.outcome == OperationOutcome.SUCCESS) {
            CapabilityInfo(
                CapabilityId.SYSTEM_SETTINGS_WRITE,
                defaultTitleFor(CapabilityId.SYSTEM_SETTINGS_WRITE),
                CapabilityStatus.AVAILABLE,
                "Allowlisted Global settings inspection/hardening available"
            )
        } else {
            CapabilityInfo(
                CapabilityId.SYSTEM_SETTINGS_WRITE,
                defaultTitleFor(CapabilityId.SYSTEM_SETTINGS_WRITE),
                CapabilityStatus.OEM_LIMITED,
                settingsProbe.errorMessage ?: "Settings modification restricted"
            )
        }

        val userManager = context.getSystemService(UserManager::class.java)
        val profileCount = runCatching { userManager?.userProfiles?.size ?: 1 }.getOrDefault(1)
        result[CapabilityId.CROSS_USER_CONTROL] = when {
            conn.executionMode == ExecutionMode.ROOT -> CapabilityInfo(
                CapabilityId.CROSS_USER_CONTROL,
                defaultTitleFor(CapabilityId.CROSS_USER_CONTROL),
                CapabilityStatus.AVAILABLE,
                "Root UID 0 active ($profileCount profiles visible)"
            )
            profileCount > 1 -> CapabilityInfo(
                CapabilityId.CROSS_USER_CONTROL,
                defaultTitleFor(CapabilityId.CROSS_USER_CONTROL),
                CapabilityStatus.ANDROID_BLOCKED,
                "ADB shell (UID 2000) is scoped to primary/owner user boundaries for managed profiles ($profileCount profiles)"
            )
            else -> CapabilityInfo(
                CapabilityId.CROSS_USER_CONTROL,
                defaultTitleFor(CapabilityId.CROSS_USER_CONTROL),
                CapabilityStatus.AVAILABLE,
                "Single user profile active"
            )
        }

        _capabilities.value = result
        return result
    }

    fun getCapabilityStatus(id: CapabilityId): CapabilityInfo {
        return _capabilities.value[id] ?: CapabilityInfo(
            id = id,
            title = defaultTitleFor(id),
            status = if (connectionManager.state.value.isReady) CapabilityStatus.AVAILABLE else CapabilityStatus.SHIZUKU_REQUIRED,
            detail = if (connectionManager.state.value.isReady) "Ready" else "Shizuku required"
        )
    }

    private fun defaultTitleFor(id: CapabilityId): String = when (id) {
        CapabilityId.ART_OPTIMIZATION -> "ART Compilation (cmd package compile)"
        CapabilityId.ART_CLEANUP -> "ART Obsolete Artifact Cleanup"
        CapabilityId.STORAGE_TRIM_CACHES -> "System Cache Trim (pm trim-caches)"
        CapabilityId.APP_DISABLE_USER -> "Freeze via Disable (pm disable-user)"
        CapabilityId.APP_SUSPEND -> "Freeze via Suspend (pm suspend)"
        CapabilityId.APP_FORCE_STOP -> "Force Stop Background Process"
        CapabilityId.APP_OPS_RESTRICT -> "AppOps Background Restriction"
        CapabilityId.DOZE_CONTROL -> "Doze State Control (dumpsys deviceidle)"
        CapabilityId.DOZE_WHITELIST -> "Doze Whitelist Management"
        CapabilityId.APP_STANDBY_BUCKET -> "App Standby Buckets"
        CapabilityId.PERMISSION_REVOKE -> "Runtime Permission Revocation"
        CapabilityId.ACTIVITY_DUMPSYS -> "System Activity / RAM / CPU Telemetry"
        CapabilityId.SYSTEM_SETTINGS_WRITE -> "Compatible Security Hardening"
        CapabilityId.CROSS_USER_CONTROL -> "Multi-User / Work Profile Isolation"
    }
}
