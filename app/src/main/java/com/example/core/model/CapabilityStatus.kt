package com.example.core.model

enum class CapabilityStatus {
    AVAILABLE,
    OEM_LIMITED,
    ANDROID_BLOCKED,
    SHIZUKU_REQUIRED
}

enum class ExecutionMode {
    NONE,
    ADB_SHELL,
    ROOT,
    OTHER
}

enum class CapabilityId {
    ART_OPTIMIZATION,
    ART_CLEANUP,
    STORAGE_TRIM_CACHES,
    APP_DISABLE_USER,
    APP_SUSPEND,
    APP_FORCE_STOP,
    APP_OPS_RESTRICT,
    DOZE_CONTROL,
    DOZE_WHITELIST,
    APP_STANDBY_BUCKET,
    PERMISSION_REVOKE,
    ACTIVITY_DUMPSYS,
    SYSTEM_SETTINGS_WRITE,
    CROSS_USER_CONTROL
}

data class CapabilityInfo(
    val id: CapabilityId,
    val title: String,
    val status: CapabilityStatus,
    val detail: String,
    val requiresShizuku: Boolean = true
)

data class ShizukuConnectionState(
    val isShizukuInstalled: Boolean = false,
    val isServiceRunning: Boolean = false,
    val isBinderAlive: Boolean = false,
    val isPermissionGranted: Boolean = false,
    val shouldShowRationale: Boolean = false,
    val isUserServiceBound: Boolean = false,
    val executionMode: ExecutionMode = ExecutionMode.NONE,
    val uid: Int = -1,
    val seLinuxContext: String = "unknown",
    val shizukuVersion: Int = -1,
    val lastError: String? = null
) {
    val isReady: Boolean
        get() = isShizukuInstalled && isBinderAlive && isPermissionGranted && isUserServiceBound
}
