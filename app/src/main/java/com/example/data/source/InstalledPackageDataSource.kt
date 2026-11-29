package com.example.data.source

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.example.core.common.MultiUserProfileHelper
import com.example.core.model.InstalledAppInfo
import com.example.engine.appcontrol.CriticalAppProtector
import com.example.engine.appcontrol.SystemProtectionPolicyEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

class InstalledPackageDataSource(
    private val context: Context,
    private val criticalAppProtector: CriticalAppProtector,
    private val policyEngine: SystemProtectionPolicyEngine,
    private val multiUserHelper: MultiUserProfileHelper
) {
    private val trustedStoreInstallers = setOf(
        "com.android.vending",
        "com.google.android.feedback",
        "com.sec.android.app.samsungapps",
        "com.amazon.venezia",
        "com.huawei.appmarket",
        "com.xiaomi.market",
        "com.oppo.market",
        "com.vivo.appstore",
        "org.fdroid.fdroid"
    )

    private val sensitivePermissionSet = setOf(
        android.Manifest.permission.CAMERA,
        android.Manifest.permission.RECORD_AUDIO,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        android.Manifest.permission.READ_CONTACTS,
        android.Manifest.permission.READ_PHONE_STATE,
        android.Manifest.permission.CALL_PHONE,
        android.Manifest.permission.READ_SMS,
        android.Manifest.permission.SEND_SMS,
        android.Manifest.permission.RECEIVE_SMS,
        android.Manifest.permission.READ_CALL_LOG,
        android.Manifest.permission.READ_EXTERNAL_STORAGE,
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_SCAN",
        "android.permission.NEARBY_WIFI_DEVICES"
    )

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val currentUserId = multiUserHelper.getCurrentUserId()
        val protectedMap = criticalAppProtector.computeSystemProtectedMap()
        val notificationListeners = readEnabledNotificationListenerPackages()
        val accessibilityPackages = readEnabledAccessibilityPackages()
        val adminPackages = readDeviceAdminPackages()

        val flags = PackageManager.GET_PERMISSIONS or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }

        val packages: List<PackageInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        }

        packages.mapNotNull { pkgInfo ->
            val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
            val pkgName = pkgInfo.packageName
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(pkgName)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val installer = resolveInstallerPackage(pm, pkgName)
            val isExternal = !isSystem && (installer == null || installer !in trustedStoreInstallers)
            val isSuspended = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                (appInfo.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
            } else {
                false
            }

            val grantedSensitive = extractGrantedSensitivePermissions(pkgInfo)
            val hasOverlay = checkAppOpAllowed(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, appInfo.uid, pkgName)
            val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                checkAppOpAllowed("android:manage_external_storage", appInfo.uid, pkgName) ||
                    pm.checkPermission("android.permission.MANAGE_EXTERNAL_STORAGE", pkgName) == PackageManager.PERMISSION_GRANTED
            } else {
                false
            }
            val canInstallUnknown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                checkAppOpAllowed("android:request_install_packages", appInfo.uid, pkgName)
            } else {
                false
            }

            val assessment = policyEngine.evaluateAppProtection(
                packageName = pkgName,
                preloadedPackageInfo = pkgInfo,
                precomputedDynamicReasons = protectedMap
            )

            InstalledAppInfo(
                packageName = pkgName,
                appLabel = label,
                versionName = pkgInfo.versionName ?: "",
                versionCode = versionCode,
                userId = currentUserId,
                isSystemApp = isSystem,
                isEnabled = appInfo.enabled,
                isSuspended = isSuspended,
                installerPackage = installer,
                isExternalInstaller = isExternal,
                lastUpdateTime = pkgInfo.lastUpdateTime,
                grantedSensitivePermissions = grantedSensitive,
                isAccessibilityEnabled = pkgName in accessibilityPackages,
                isDeviceAdmin = pkgName in adminPackages,
                isNotificationListener = pkgName in notificationListeners,
                hasOverlayPermission = hasOverlay,
                hasAllFilesAccess = hasAllFiles,
                canInstallUnknownApps = canInstallUnknown,
                isCriticalProtected = assessment.isCriticalProtected,
                protectionReason = assessment.criticalReason,
                protectionTier = assessment.tier,
                canDetermineProtectionSafely = assessment.canDetermineSafely,
                signingSha256 = computeSigningDigest(pkgInfo)
            )
        }.sortedBy { it.appLabel.lowercase() }
    }

    private fun resolveInstallerPackage(pm: PackageManager, pkgName: String): String? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(pkgName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(pkgName)
            }
        }.getOrNull()
    }

    private fun extractGrantedSensitivePermissions(pkgInfo: PackageInfo): List<String> {
        val perms = pkgInfo.requestedPermissions ?: return emptyList()
        val flags = pkgInfo.requestedPermissionsFlags ?: return emptyList()
        val granted = mutableListOf<String>()
        for (i in perms.indices) {
            if (i < flags.size &&
                (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0 &&
                perms[i] in sensitivePermissionSet
            ) {
                granted.add(perms[i])
            }
        }
        return granted
    }

    private fun checkAppOpAllowed(opStr: String, uid: Int, pkgName: String): Boolean {
        return runCatching {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(opStr, uid, pkgName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(opStr, uid, pkgName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    private fun readEnabledNotificationListenerPackages(): Set<String> {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        return raw.split(':')
            .mapNotNull { it.substringBefore('/', "").takeIf { pkg -> pkg.isNotBlank() } }
            .toSet()
    }

    private fun readEnabledAccessibilityPackages(): Set<String> {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        return raw.split(':')
            .mapNotNull { it.substringBefore('/', "").takeIf { pkg -> pkg.isNotBlank() } }
            .toSet()
    }

    private fun readDeviceAdminPackages(): Set<String> {
        return runCatching {
            val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
            dpm?.activeAdmins?.map { it.packageName }?.toSet() ?: emptySet()
        }.getOrDefault(emptySet())
    }

    private fun computeSigningDigest(pkgInfo: PackageInfo): String {
        val certBytes = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = pkgInfo.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
        }.getOrNull() ?: return "unavailable"

        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(certBytes).joinToString("") { "%02x".format(it) }.take(24)
        }.getOrDefault("unavailable")
    }
}
