package com.example.engine.appcontrol

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import com.example.core.shizuku.ShizukuConnectionManager

enum class AppProtectionTier {
    THIRD_PARTY,
    SYSTEM_APP,
    CRITICAL_COMPONENT
}

data class AppProtectionAssessment(
    val packageName: String,
    val tier: AppProtectionTier,
    val isSystemApp: Boolean,
    val isPlatformSigned: Boolean,
    val isPersistent: Boolean,
    val isCriticalProtected: Boolean,
    val criticalReason: String?,
    val canDetermineSafely: Boolean
)

enum class PermissionProtectionStatus {
    MANAGEABLE,
    PROTECTED_CRITICAL_SYSTEM,
    ANDROID_FIXED_OR_NON_REVOCABLE
}

data class PermissionProtectionAssessment(
    val packageName: String,
    val permissionName: String,
    val status: PermissionProtectionStatus,
    val isProtected: Boolean,
    val isRevocableByAndroid: Boolean,
    val protectionLevelLabel: String,
    val reason: String
)

/**
 * Evaluates system apps, critical Android/OEM components, and runtime/system permissions using
 * real PackageManager flags, signing certificates, shared UIDs, active OS roles, and PermissionInfo.
 *
 * Intentionally avoids marking every FLAG_SYSTEM package as critical so non-critical system apps
 * remain Tier 1 (warned + browser research before freeze/suspend) rather than permanently locked.
 */
class SystemProtectionPolicyEngine(
    private val context: Context
) {
    private val coreAndroidPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.providers.telephony",
        "com.android.server.telecom",
        "com.android.incallui",
        "com.android.dialer",
        "com.android.settings",
        "com.android.providers.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.keychain",
        "com.android.shell",
        "com.android.bluetooth",
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.android.wifi",
        "com.google.android.wifi.resources",
        "com.android.se",
        "com.android.nfc",
        "com.android.inputdevices",
        "com.android.externalstorage",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.google.android.providers.media.module",
        "com.android.providers.contacts",
        "com.android.providers.downloads",
        "com.android.location.fused",
        "com.android.companiondevicemanager",
        "com.android.cellbroadcastreceiver",
        "com.google.android.cellbroadcastreceiver",
        "com.android.imsserviceentitlement",
        "com.android.dynsystem",
        "com.android.localtransport",
        "com.android.safetycenter.resources",
        ShizukuConnectionManager.SHIZUKU_PACKAGE
    )

    private val oemCoreCriticalPackages = setOf(
        // Samsung / Pixel / Xiaomi / OPLUS / Huawei essential framework, telephony, power & safety components
        "com.samsung.android.incallui",
        "com.samsung.android.dialer",
        "com.samsung.android.lool",
        "com.samsung.android.sm.devicesecurity",
        "com.samsung.android.kgclient",
        "com.google.android.dialer",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.miui.powerkeeper",
        "com.miui.securitycenter",
        "com.xiaomi.finddevice",
        "com.oplus.battery",
        "com.coloros.oppoguardelf",
        "com.huawei.powergenie"
    )

    private val criticalSharedUserIds = setOf(
        "android.uid.system",
        "android.uid.phone",
        "android.uid.bluetooth",
        "android.uid.nfc",
        "android.uid.se",
        "android.uid.networkstack",
        "android.uid.shell",
        "android.uid.systemui"
    )

    private val criticalSystemPermissionsForCoreBind = setOf(
        "android.permission.BIND_TELECOM_CONNECTION_SERVICE",
        "android.permission.BIND_INCALL_SERVICE",
        "android.permission.INTERACT_ACROSS_USERS_FULL",
        "android.permission.DEVICE_POWER",
        "android.permission.MANAGE_USERS"
    )

    fun computeDynamicCriticalReasons(): Map<String, String> {
        val protected = mutableMapOf<String, String>()
        protected[context.packageName] = "Shizuku Security self-protection"
        coreAndroidPackages.forEach { pkg ->
            protected[pkg] = if (pkg == ShizukuConnectionManager.SHIZUKU_PACKAGE) {
                "Required for Shizuku engine"
            } else {
                "Core Android system component"
            }
        }
        oemCoreCriticalPackages.forEach { pkg ->
            protected[pkg] = "Essential OEM or OS core service"
        }

        // Active default Launcher
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homeResolve = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrNull()
        homeResolve?.activityInfo?.packageName?.let { launcherPkg ->
            if (launcherPkg != "android") {
                protected[launcherPkg] = "Active system launcher"
            }
        }

        // Enabled Input Methods
        runCatching {
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm?.enabledInputMethodList?.forEach { ime ->
                protected[ime.packageName] = "Active input method (keyboard)"
            }
        }

        // Enabled Accessibility Services
        runCatching {
            val am = context.getSystemService(AccessibilityManager::class.java)
            am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)?.forEach { svc ->
                svc.resolveInfo?.serviceInfo?.packageName?.let { pkg ->
                    protected[pkg] = "Active accessibility service"
                }
            }
        }

        // Active Device Administrators
        runCatching {
            val dpm = context.getSystemService(DevicePolicyManager::class.java)
            dpm?.activeAdmins?.forEach { admin ->
                protected[admin.packageName] = "Active device administrator"
            }
        }

        return protected
    }

    fun evaluateAppProtection(
        packageName: String,
        preloadedPackageInfo: PackageInfo? = null,
        precomputedDynamicReasons: Map<String, String>? = null
    ): AppProtectionAssessment {
        val dynamicReasons = precomputedDynamicReasons ?: computeDynamicCriticalReasons()
        val pm = context.packageManager

        val pkgInfo = preloadedPackageInfo ?: runCatching {
            val flags = PackageManager.GET_PERMISSIONS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }
        }.getOrNull()

        val appInfo = pkgInfo?.applicationInfo ?: runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull()

        val isSystem = appInfo != null && (
            (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            )
        val isPersistent = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
        val isPlatformSigned = runCatching {
            pm.checkSignatures("android", packageName) == PackageManager.SIGNATURE_MATCH
        }.getOrDefault(false)

        dynamicReasons[packageName]?.let { reason ->
            // Note: OEM critical entries only apply as critical if actually system-installed (or core AOSP/Shizuku/self)
            val isStaticAlwaysCritical = packageName in coreAndroidPackages ||
                packageName == context.packageName ||
                packageName !in oemCoreCriticalPackages ||
                isSystem
            if (isStaticAlwaysCritical) {
                return AppProtectionAssessment(
                    packageName = packageName,
                    tier = AppProtectionTier.CRITICAL_COMPONENT,
                    isSystemApp = isSystem || packageName in coreAndroidPackages,
                    isPlatformSigned = isPlatformSigned,
                    isPersistent = isPersistent,
                    isCriticalProtected = true,
                    criticalReason = reason,
                    canDetermineSafely = true
                )
            }
        }

        if (appInfo == null) {
            return AppProtectionAssessment(
                packageName = packageName,
                tier = AppProtectionTier.THIRD_PARTY,
                isSystemApp = false,
                isPlatformSigned = false,
                isPersistent = false,
                isCriticalProtected = false,
                criticalReason = null,
                canDetermineSafely = false
            )
        }

        if (isSystem && isPersistent) {
            return AppProtectionAssessment(
                packageName = packageName,
                tier = AppProtectionTier.CRITICAL_COMPONENT,
                isSystemApp = true,
                isPlatformSigned = isPlatformSigned,
                isPersistent = true,
                isCriticalProtected = true,
                criticalReason = "Persistent core Android process",
                canDetermineSafely = true
            )
        }

        @Suppress("DEPRECATION")
        val sharedUid = pkgInfo?.sharedUserId
        if (isSystem && sharedUid != null && sharedUid in criticalSharedUserIds) {
            return AppProtectionAssessment(
                packageName = packageName,
                tier = AppProtectionTier.CRITICAL_COMPONENT,
                isSystemApp = true,
                isPlatformSigned = isPlatformSigned,
                isPersistent = isPersistent,
                isCriticalProtected = true,
                criticalReason = "Shared core system UID ($sharedUid)",
                canDetermineSafely = true
            )
        }

        val requestedPerms = pkgInfo?.requestedPermissions?.toSet().orEmpty()
        val hasCoreSystemRolePerms = isSystem && isPlatformSigned &&
            requestedPerms.any { it in criticalSystemPermissionsForCoreBind }
        if (hasCoreSystemRolePerms) {
            return AppProtectionAssessment(
                packageName = packageName,
                tier = AppProtectionTier.CRITICAL_COMPONENT,
                isSystemApp = true,
                isPlatformSigned = true,
                isPersistent = isPersistent,
                isCriticalProtected = true,
                criticalReason = "Platform-signed component with core OS privileges",
                canDetermineSafely = true
            )
        }

        // Ordinary FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP packages are Tier 1 (SYSTEM_APP), NOT Tier 2 critical.
        val tier = if (isSystem) AppProtectionTier.SYSTEM_APP else AppProtectionTier.THIRD_PARTY
        return AppProtectionAssessment(
            packageName = packageName,
            tier = tier,
            isSystemApp = isSystem,
            isPlatformSigned = isPlatformSigned,
            isPersistent = isPersistent,
            isCriticalProtected = false,
            criticalReason = null,
            canDetermineSafely = true
        )
    }

    fun evaluatePermissionProtection(
        packageName: String,
        permission: String,
        precomputedAppAssessment: AppProtectionAssessment? = null
    ): PermissionProtectionAssessment {
        val pm = context.packageManager
        val appAssessment = precomputedAppAssessment ?: evaluateAppProtection(packageName)

        val permInfo = runCatching { pm.getPermissionInfo(permission, 0) }.getOrNull()
        val baseProtection = if (permInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                permInfo.protection
            } else {
                @Suppress("DEPRECATION")
                permInfo.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
            }
        } else {
            if (permission in knownDangerousPermissions) {
                PermissionInfo.PROTECTION_DANGEROUS
            } else {
                PermissionInfo.PROTECTION_SIGNATURE
            }
        }

        val protectionFlags = if (permInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                permInfo.protectionFlags
            } else {
                @Suppress("DEPRECATION")
                permInfo.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE.inv()
            }
        } else {
            0
        }

        val levelLabel = describeProtectionLevel(baseProtection, protectionFlags)

        if (!appAssessment.canDetermineSafely) {
            return PermissionProtectionAssessment(
                packageName = packageName,
                permissionName = permission,
                status = PermissionProtectionStatus.PROTECTED_CRITICAL_SYSTEM,
                isProtected = true,
                isRevocableByAndroid = false,
                protectionLevelLabel = levelLabel,
                reason = "Cannot safely verify package criticality; revocation blocked as precaution."
            )
        }

        // First: non-dangerous permissions (normal, signature, privileged, special app-op) cannot be revoked via pm revoke.
        if (baseProtection != PermissionInfo.PROTECTION_DANGEROUS) {
            return PermissionProtectionAssessment(
                packageName = packageName,
                permissionName = permission,
                status = PermissionProtectionStatus.ANDROID_FIXED_OR_NON_REVOCABLE,
                isProtected = true,
                isRevocableByAndroid = false,
                protectionLevelLabel = levelLabel,
                reason = "Android classifies this permission as $levelLabel, which is not a runtime dangerous permission revocable via pm revoke."
            )
        }

        // Second: critical system component + essential permission check
        if (appAssessment.tier == AppProtectionTier.CRITICAL_COMPONENT &&
            isEssentialPermissionForComponent(packageName, permission, appAssessment)
        ) {
            return PermissionProtectionAssessment(
                packageName = packageName,
                permissionName = permission,
                status = PermissionProtectionStatus.PROTECTED_CRITICAL_SYSTEM,
                isProtected = true,
                isRevocableByAndroid = true,
                protectionLevelLabel = levelLabel,
                reason = "Essential runtime permission for critical component (${appAssessment.criticalReason ?: packageName})."
            )
        }

        // Non-critical dangerous permissions on Tier 1 SYSTEM_APP and THIRD_PARTY remain manageable
        return PermissionProtectionAssessment(
            packageName = packageName,
            permissionName = permission,
            status = PermissionProtectionStatus.MANAGEABLE,
            isProtected = false,
            isRevocableByAndroid = true,
            protectionLevelLabel = levelLabel,
            reason = "Runtime dangerous permission; can be revoked via Shizuku if supported by Android."
        )
    }

    private fun isEssentialPermissionForComponent(
        packageName: String,
        permission: String,
        assessment: AppProtectionAssessment
    ): Boolean {
        if (packageName == context.packageName || packageName == ShizukuConnectionManager.SHIZUKU_PACKAGE) {
            return true
        }
        if (packageName == "android" || packageName == "com.android.systemui" ||
            packageName.contains("permissioncontroller") || packageName.contains("packageinstaller") ||
            packageName == "com.android.settings" || packageName == "com.android.shell"
        ) {
            return true
        }
        if (packageName.contains("telephony") || packageName.contains("telecom") ||
            packageName.contains("phone") || packageName.contains("dialer") ||
            packageName.contains("incallui") || packageName.contains("cellbroadcast")
        ) {
            return permission in telephonyEssentialPermissions
        }
        if (packageName.contains("bluetooth") || packageName.contains("wifi") ||
            packageName.contains("networkstack") || packageName.contains("location") ||
            packageName.contains("nfc")
        ) {
            return permission in connectivityLocationPermissions
        }
        if (packageName.contains("providers.contacts") || packageName.contains("providers.media") ||
            packageName.contains("externalstorage") || packageName.contains("providers.downloads")
        ) {
            return permission in storageContactsMediaPermissions
        }
        // Any other critical platform-signed persistent core component or active OS role:
        // Protect core system runtime permissions essential to OS operation.
        return assessment.isPlatformSigned || assessment.isPersistent || permission in coreRoleEssentialPermissions
    }

    private fun describeProtectionLevel(base: Int, flags: Int): String {
        val baseStr = when (base) {
            PermissionInfo.PROTECTION_NORMAL -> "normal"
            PermissionInfo.PROTECTION_DANGEROUS -> "dangerous"
            PermissionInfo.PROTECTION_SIGNATURE -> "signature"
            @Suppress("DEPRECATION")
            PermissionInfo.PROTECTION_SIGNATURE_OR_SYSTEM -> "signature|privileged"
            else -> "system"
        }
        val extra = buildList {
            if ((flags and PermissionInfo.PROTECTION_FLAG_PRIVILEGED) != 0) add("privileged")
            if ((flags and PermissionInfo.PROTECTION_FLAG_APPOP) != 0) add("appop")
        }
        return if (extra.isEmpty()) baseStr else "$baseStr|${extra.joinToString("|")}"
    }

    private val knownDangerousPermissions = setOf(
        android.Manifest.permission.CAMERA,
        android.Manifest.permission.RECORD_AUDIO,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        android.Manifest.permission.READ_CONTACTS,
        android.Manifest.permission.WRITE_CONTACTS,
        android.Manifest.permission.READ_SMS,
        android.Manifest.permission.SEND_SMS,
        android.Manifest.permission.RECEIVE_SMS,
        android.Manifest.permission.READ_CALL_LOG,
        android.Manifest.permission.WRITE_CALL_LOG,
        android.Manifest.permission.READ_PHONE_STATE,
        android.Manifest.permission.CALL_PHONE,
        android.Manifest.permission.READ_EXTERNAL_STORAGE,
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_SCAN",
        "android.permission.NEARBY_WIFI_DEVICES"
    )

    private val telephonyEssentialPermissions = setOf(
        android.Manifest.permission.READ_PHONE_STATE,
        android.Manifest.permission.CALL_PHONE,
        android.Manifest.permission.READ_CALL_LOG,
        android.Manifest.permission.WRITE_CALL_LOG,
        android.Manifest.permission.READ_CONTACTS,
        android.Manifest.permission.READ_SMS,
        android.Manifest.permission.SEND_SMS,
        android.Manifest.permission.RECEIVE_SMS,
        android.Manifest.permission.RECORD_AUDIO,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.BLUETOOTH_CONNECT"
    )

    private val connectivityLocationPermissions = setOf(
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_SCAN",
        "android.permission.NEARBY_WIFI_DEVICES"
    )

    private val storageContactsMediaPermissions = setOf(
        android.Manifest.permission.READ_CONTACTS,
        android.Manifest.permission.WRITE_CONTACTS,
        android.Manifest.permission.READ_EXTERNAL_STORAGE,
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO"
    )

    private val coreRoleEssentialPermissions = telephonyEssentialPermissions +
        connectivityLocationPermissions +
        storageContactsMediaPermissions +
        setOf(android.Manifest.permission.CAMERA)
}
