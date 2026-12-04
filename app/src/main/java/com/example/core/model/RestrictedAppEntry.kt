package com.example.core.model

import com.example.engine.appcontrol.AppProtectionTier

data class RestrictedAppEntry(
    val packageName: String,
    val userId: Int,
    val appLabel: String,
    val mode: AppControlMode,
    val originalStateSnapshotJson: String,
    val isCurrentlyRestricted: Boolean,
    val temporaryBypassUntil: Long,
    val lastAppliedAt: Long,
    val rememberOnReinstall: Boolean,
    val currentFreezeState: AppFreezeState = AppFreezeState.INACTIVE
)

data class InstalledAppInfo(
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val versionCode: Long,
    val userId: Int,
    val isSystemApp: Boolean,
    val isEnabled: Boolean,
    val isSuspended: Boolean,
    val installerPackage: String?,
    val isExternalInstaller: Boolean,
    val lastUpdateTime: Long,
    val grantedSensitivePermissions: List<String>,
    val isAccessibilityEnabled: Boolean,
    val isDeviceAdmin: Boolean,
    val isNotificationListener: Boolean,
    val hasOverlayPermission: Boolean,
    val hasAllFilesAccess: Boolean,
    val canInstallUnknownApps: Boolean,
    val isCriticalProtected: Boolean,
    val protectionReason: String?,
    val protectionTier: AppProtectionTier = AppProtectionTier.THIRD_PARTY,
    val canDetermineProtectionSafely: Boolean = true,
    val signingSha256: String
)

enum class AuditSeverity {
    INFO,
    ADVISORY,
    ATTENTION
}

data class AuditFinding(
    val id: String,
    val title: String,
    val description: String,
    val severity: AuditSeverity,
    val category: String,
    val packageName: String? = null,
    val canRemediateWithShizuku: Boolean = false,
    val remediationActionId: String? = null,
    val settingsIntentAction: String? = null
)

data class SystemSecurityStatus(
    val usbDebuggingEnabled: Boolean,
    val wirelessDebuggingEnabled: Boolean?,
    val encryptionStatusLabel: String,
    val securityPatchLevel: String,
    val isDeviceSecureLock: Boolean,
    val enabledAccessibilityServices: List<String>,
    val activeDeviceAdmins: List<String>,
    val findings: List<AuditFinding>
)

data class PrivacyCategoryGroup(
    val categoryId: String,
    val title: String,
    val apps: List<PrivacyAppAccess>
)

data class PrivacyAppAccess(
    val packageName: String,
    val appLabel: String,
    val permissionName: String,
    val isGranted: Boolean,
    val isSystemApp: Boolean,
    val protectionTier: AppProtectionTier = AppProtectionTier.THIRD_PARTY,
    val isProtectedCritical: Boolean = false,
    val isRevocableByAndroid: Boolean = true,
    val protectionLevelLabel: String = "dangerous",
    val protectionReason: String = ""
)

data class ActivityProcessMetric(
    val processName: String,
    val pid: Int,
    val memoryKb: Long,
    val cpuPercent: String?,
    val detail: String
)

data class ActivityAuditSnapshot(
    val available: Boolean,
    val statusNote: String,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val topMemoryConsumers: List<ActivityProcessMetric>,
    val topCpuConsumers: List<ActivityProcessMetric>,
    val persistentServices: List<String>
)

data class NetworkAuditSnapshot(
    val hasActiveConnection: Boolean,
    val transportSummary: String,
    val interfaces: List<String>,
    val dnsServers: List<String>,
    val privateDnsMode: String,
    val privateDnsHost: String?,
    val isVpnActive: Boolean,
    val totalRxBytesSinceBoot: Long,
    val totalTxBytesSinceBoot: Long,
    val note: String
)

data class IntegrityChangeEntry(
    val packageName: String,
    val appLabel: String,
    val changeSummary: String,
    val previousVersionCode: Long?,
    val currentVersionCode: Long,
    val previousSignature: String?,
    val currentSignature: String,
    val previousInstaller: String?,
    val currentInstaller: String?,
    val permissionDelta: List<String>
)
