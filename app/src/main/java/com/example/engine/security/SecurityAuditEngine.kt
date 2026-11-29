package com.example.engine.security

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Build
import android.provider.Settings
import com.example.core.common.ManagedOperationReport
import com.example.core.common.OperationManager
import com.example.core.model.ActivityAuditSnapshot
import com.example.core.model.ActivityProcessMetric
import com.example.core.model.AuditFinding
import com.example.core.model.AuditSeverity
import com.example.core.model.InstalledAppInfo
import com.example.core.model.IntegrityChangeEntry
import com.example.core.model.NetworkAuditSnapshot
import com.example.core.model.OperationOutcome
import com.example.core.model.PrivacyAppAccess
import com.example.core.model.PrivacyCategoryGroup
import com.example.core.model.SystemSecurityStatus
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import com.example.core.storage.BaselinePackageEntity
import com.example.core.storage.dao.BaselinePackageDao
import com.example.engine.appcontrol.SystemProtectionPolicyEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SecurityAuditEngine(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor,
    private val baselinePackageDao: BaselinePackageDao,
    private val policyEngine: SystemProtectionPolicyEngine,
    private val operationManager: OperationManager
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun auditApplications(apps: List<InstalledAppInfo>): List<AuditFinding> {
        val findings = mutableListOf<AuditFinding>()
        for (app in apps) {
            if (app.isExternalInstaller) {
                findings.add(
                    AuditFinding(
                        id = "ext_${app.packageName}",
                        title = "${app.appLabel}: External installer",
                        description = "Installed from ${app.installerPackage ?: "unknown/manual source"}. Verify package authenticity rather than assuming risk.",
                        severity = AuditSeverity.INFO,
                        category = "Installers",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    )
                )
            }
            if (app.isAccessibilityEnabled) {
                findings.add(
                    AuditFinding(
                        id = "acc_${app.packageName}",
                        title = "${app.appLabel}: Accessibility service active",
                        description = "Can observe screen content and automate UI actions. Review if expected.",
                        severity = AuditSeverity.ADVISORY,
                        category = "Accessibility",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_ACCESSIBILITY_SETTINGS
                    )
                )
            }
            if (app.isDeviceAdmin) {
                findings.add(
                    AuditFinding(
                        id = "adm_${app.packageName}",
                        title = "${app.appLabel}: Active Device Administrator",
                        description = "Holds elevated device management policies.",
                        severity = AuditSeverity.ADVISORY,
                        category = "Device Admin",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_SECURITY_SETTINGS
                    )
                )
            }
            if (app.isNotificationListener) {
                findings.add(
                    AuditFinding(
                        id = "notif_${app.packageName}",
                        title = "${app.appLabel}: Notification Listener access",
                        description = "Can read incoming notifications and interact with notification actions.",
                        severity = AuditSeverity.INFO,
                        category = "Notifications",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                    )
                )
            }
            if (!app.isSystemApp && app.hasAllFilesAccess) {
                findings.add(
                    AuditFinding(
                        id = "files_${app.packageName}",
                        title = "${app.appLabel}: All Files Access (MANAGE_EXTERNAL_STORAGE)",
                        description = "Has broad read/write access to shared storage.",
                        severity = AuditSeverity.ADVISORY,
                        category = "Storage Access",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                    )
                )
            }
            if (!app.isSystemApp && app.canInstallUnknownApps) {
                findings.add(
                    AuditFinding(
                        id = "unk_${app.packageName}",
                        title = "${app.appLabel}: Install Unknown Apps allowed",
                        description = "Authorized to prompt installation of external APKs.",
                        severity = AuditSeverity.ADVISORY,
                        category = "Installers",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
                    )
                )
            }
            if (!app.isSystemApp && app.hasOverlayPermission) {
                findings.add(
                    AuditFinding(
                        id = "ovl_${app.packageName}",
                        title = "${app.appLabel}: Display over other apps",
                        description = "Granted SYSTEM_ALERT_WINDOW overlay capability.",
                        severity = AuditSeverity.INFO,
                        category = "Overlays",
                        packageName = app.packageName,
                        settingsIntentAction = Settings.ACTION_MANAGE_OVERLAY_PERMISSION
                    )
                )
            }
        }
        return findings
    }

    suspend fun auditSystem(): SystemSecurityStatus = withContext(Dispatchers.IO) {
        val adbEnabled = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        }.getOrDefault(false)

        val wirelessAdb = runCatching {
            Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", -1)
        }.getOrDefault(-1).let { if (it == -1) null else it == 1 }

        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        @Suppress("DEPRECATION")
        val encryptionLabel = when (dpm?.storageEncryptionStatus) {
            DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE -> "Encrypted (Active)"
            DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER -> "File-Based Encryption (Active)"
            DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY -> "Encrypted (Default key)"
            DevicePolicyManager.ENCRYPTION_STATUS_INACTIVE -> "Not encrypted"
            else -> "Unknown"
        }

        val km = context.getSystemService(KeyguardManager::class.java)
        val deviceSecure = runCatching { km?.isDeviceSecure ?: false }.getOrDefault(false)
        val securityPatch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Build.VERSION.SECURITY_PATCH
        } else {
            "Unavailable (< API 23)"
        }

        val accServices = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.filter { it.isNotBlank() } ?: emptyList()
        }.getOrDefault(emptyList())

        val admins = runCatching {
            dpm?.activeAdmins?.map { it.flattenToShortString() } ?: emptyList()
        }.getOrDefault(emptyList())

        val findings = mutableListOf<AuditFinding>()
        if (adbEnabled) {
            val isAdbShizuku = connectionManager.state.value.executionMode == com.example.core.model.ExecutionMode.ADB_SHELL
            findings.add(
                AuditFinding(
                    id = "sys_usb_adb",
                    title = "USB Debugging (ADB) is enabled",
                    description = if (isAdbShizuku) {
                        "USB Debugging is active. Note: disabling ADB will disconnect ADB-backed Shizuku until re-enabled."
                    } else {
                        "USB Debugging exposes ADB shell access when connected to a trusted computer."
                    },
                    severity = AuditSeverity.ADVISORY,
                    category = "System",
                    canRemediateWithShizuku = connectionManager.state.value.isReady && !isAdbShizuku,
                    remediationActionId = "disable_usb_adb",
                    settingsIntentAction = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                )
            )
        }
        if (wirelessAdb == true) {
            findings.add(
                AuditFinding(
                    id = "sys_wifi_adb",
                    title = "Wireless Debugging is enabled",
                    description = "Allows ADB connections over Wi-Fi networks.",
                    severity = AuditSeverity.ADVISORY,
                    category = "System",
                    canRemediateWithShizuku = false,
                    settingsIntentAction = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                )
            )
        }
        if (!deviceSecure) {
            findings.add(
                AuditFinding(
                    id = "sys_lockscreen",
                    title = "No secure lock screen configured",
                    description = "Configure PIN, pattern, password, or biometrics to protect device access.",
                    severity = AuditSeverity.ATTENTION,
                    category = "System",
                    settingsIntentAction = Settings.ACTION_SECURITY_SETTINGS
                )
            )
        }

        SystemSecurityStatus(
            usbDebuggingEnabled = adbEnabled,
            wirelessDebuggingEnabled = wirelessAdb,
            encryptionStatusLabel = encryptionLabel,
            securityPatchLevel = securityPatch,
            isDeviceSecureLock = deviceSecure,
            enabledAccessibilityServices = accServices,
            activeDeviceAdmins = admins,
            findings = findings
        )
    }

    suspend fun applyCompatibleSystemHardening(actionId: String): Boolean {
        return operationManager.runSystemOperation(
            packageName = null,
            operationType = "SYSTEM_HARDENING_$actionId",
            capabilityUsed = "SYSTEM_SETTINGS_WRITE",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            when (actionId) {
                "disable_usb_adb" -> {
                    val res = shellExecutor.execute(
                        CommandAllowlist.ShellOperation.SettingsPut("global", "adb_enabled", "0")
                    )
                    val verify = Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1) == 0
                    val ok = res.outcome == OperationOutcome.SUCCESS && verify
                    ManagedOperationReport(
                        outcome = if (ok) OperationOutcome.SUCCESS else res.outcome,
                        previousState = "adb_enabled=1",
                        newState = if (verify) "adb_enabled=0" else "adb_enabled=1",
                        exitCode = res.exitCode,
                        errorMessage = res.errorMessage
                    ) to ok
                }
                else -> ManagedOperationReport(
                    outcome = OperationOutcome.UNSUPPORTED,
                    previousState = "unknown",
                    newState = "unchanged",
                    errorMessage = "Unsupported hardening action"
                ) to false
            }
        } ?: false
    }

    fun buildPrivacyCategories(apps: List<InstalledAppInfo>): List<PrivacyCategoryGroup> {
        val specs = listOf(
            Triple("camera", "Camera", listOf(android.Manifest.permission.CAMERA)),
            Triple("mic", "Microphone", listOf(android.Manifest.permission.RECORD_AUDIO)),
            Triple(
                "location",
                "Location",
                listOf(
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
                )
            ),
            Triple("contacts", "Contacts", listOf(android.Manifest.permission.READ_CONTACTS)),
            Triple(
                "sms",
                "SMS",
                listOf(
                    android.Manifest.permission.READ_SMS,
                    android.Manifest.permission.SEND_SMS,
                    android.Manifest.permission.RECEIVE_SMS
                )
            ),
            Triple("call_log", "Call Log", listOf(android.Manifest.permission.READ_CALL_LOG)),
            Triple(
                "phone",
                "Phone",
                listOf(
                    android.Manifest.permission.READ_PHONE_STATE,
                    android.Manifest.permission.CALL_PHONE
                )
            ),
            Triple(
                "notifications",
                "Notifications",
                listOf("android.permission.POST_NOTIFICATIONS")
            ),
            Triple(
                "nearby",
                "Nearby & Bluetooth",
                listOf(
                    "android.permission.BLUETOOTH_CONNECT",
                    "android.permission.BLUETOOTH_SCAN",
                    "android.permission.NEARBY_WIFI_DEVICES"
                )
            ),
            Triple(
                "storage",
                "Storage",
                listOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    "android.permission.MANAGE_EXTERNAL_STORAGE"
                )
            ),
            Triple(
                "media",
                "Media",
                listOf(
                    "android.permission.READ_MEDIA_IMAGES",
                    "android.permission.READ_MEDIA_VIDEO",
                    "android.permission.READ_MEDIA_AUDIO"
                )
            )
        )

        val dynamicReasons = policyEngine.computeDynamicCriticalReasons()
        return specs.map { (id, title, permNames) ->
            val items = mutableListOf<PrivacyAppAccess>()
            for (app in apps) {
                val appAssessment by lazy {
                    policyEngine.evaluateAppProtection(
                        packageName = app.packageName,
                        precomputedDynamicReasons = dynamicReasons
                    )
                }
                for (perm in permNames) {
                    if (perm in app.grantedSensitivePermissions || (perm == "android.permission.MANAGE_EXTERNAL_STORAGE" && app.hasAllFilesAccess)) {
                        val permAssessment = policyEngine.evaluatePermissionProtection(
                            packageName = app.packageName,
                            permission = perm,
                            precomputedAppAssessment = appAssessment
                        )
                        items.add(
                            PrivacyAppAccess(
                                packageName = app.packageName,
                                appLabel = app.appLabel,
                                permissionName = perm,
                                isGranted = true,
                                isSystemApp = app.isSystemApp,
                                protectionTier = app.protectionTier,
                                isProtectedCritical = permAssessment.isProtected,
                                isRevocableByAndroid = permAssessment.isRevocableByAndroid,
                                protectionLevelLabel = permAssessment.protectionLevelLabel,
                                protectionReason = permAssessment.reason
                            )
                        )
                    }
                }
            }
            PrivacyCategoryGroup(
                categoryId = id,
                title = title,
                apps = items.sortedWith(
                    compareBy<PrivacyAppAccess> { it.isProtectedCritical }
                        .thenBy { it.isSystemApp }
                        .thenBy { it.appLabel.lowercase() }
                )
            )
        }
    }

    suspend fun revokePermissionWithShizuku(
        packageName: String,
        permission: String,
        userId: Int
    ): Boolean {
        val assessment = policyEngine.evaluatePermissionProtection(packageName, permission)
        if (assessment.isProtected || !assessment.isRevocableByAndroid) {
            operationManager.recordPassiveResult(
                packageName = packageName,
                operationType = "REVOKE_PERMISSION",
                previousState = "$permission=GRANTED",
                newState = "blocked_by_protection",
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                errorMessage = "Protected system/critical permission (${assessment.protectionLevelLabel}): ${assessment.reason}",
                capabilityUsed = "CRITICAL_PERMISSION_PROTECTION",
                executionMode = connectionManager.state.value.executionMode
            )
            return false
        }

        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = "REVOKE_PERMISSION",
            capabilityUsed = "PERMISSION_REVOKE",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val res = shellExecutor.execute(
                CommandAllowlist.ShellOperation.RevokePermission(packageName, permission, userId)
            )
            val stillGranted = context.packageManager.checkPermission(
                permission,
                packageName
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val outcome = when {
                res.outcome == OperationOutcome.SUCCESS && !stillGranted -> OperationOutcome.SUCCESS
                res.outcome == OperationOutcome.SUCCESS && stillGranted -> OperationOutcome.BLOCKED
                else -> res.outcome
            }
            ManagedOperationReport(
                outcome = outcome,
                previousState = "$permission=GRANTED",
                newState = if (!stillGranted) "$permission=REVOKED" else "$permission=GRANTED",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage ?: if (stillGranted && res.exitCode == 0) {
                    "Android protected or immutable permission cannot be revoked via shell"
                } else {
                    null
                }
            ) to (outcome == OperationOutcome.SUCCESS)
        } ?: false
    }

    suspend fun revokeMultiplePermissions(requests: List<Triple<String, String, Int>>): Int {
        var revoked = 0
        for ((pkg, perm, userId) in requests) {
            if (revokePermissionWithShizuku(pkg, perm, userId)) {
                revoked++
            }
        }
        return revoked
    }

    suspend fun auditActivity(): ActivityAuditSnapshot = withContext(Dispatchers.IO) {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024 * 1024)
        val availMb = memInfo.availMem / (1024 * 1024)

        if (!connectionManager.state.value.isReady) {
            return@withContext ActivityAuditSnapshot(
                available = false,
                statusNote = "Connect and authorize Shizuku to query dumpsys activity, meminfo, cpuinfo, and services. Showing local ActivityManager memory stats only.",
                totalRamMb = totalMb,
                availableRamMb = availMb,
                topMemoryConsumers = emptyList(),
                topCpuConsumers = emptyList(),
                persistentServices = emptyList()
            )
        }

        val memRes = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("meminfo", listOf("-s")))
        val cpuRes = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("cpuinfo"))
        val svcRes = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("activity", listOf("services")))

        val topMem = parseMeminfo(memRes.stdout)
        val topCpu = parseCpuinfo(cpuRes.stdout)
        val services = parseActiveServices(svcRes.stdout)

        ActivityAuditSnapshot(
            available = memRes.outcome == OperationOutcome.SUCCESS || cpuRes.outcome == OperationOutcome.SUCCESS,
            statusNote = if (memRes.outcome == OperationOutcome.SUCCESS) {
                "Live telemetry from dumpsys meminfo, cpuinfo, and activity services"
            } else {
                memRes.errorMessage ?: "Unable to read dumpsys telemetry"
            },
            totalRamMb = totalMb,
            availableRamMb = availMb,
            topMemoryConsumers = topMem,
            topCpuConsumers = topCpu,
            persistentServices = services
        )
    }

    suspend fun auditNetwork(): NetworkAuditSnapshot = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm?.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val links = active?.let { cm.getLinkProperties(it) }

        val transports = buildList {
            if (caps != null) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
            }
        }
        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val interfaces = links?.interfaceName?.let { listOf(it) } ?: emptyList()
        val dnsServers = links?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
        val privateDnsActive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            links?.isPrivateDnsActive == true
        } else {
            false
        }
        val privateDnsHost = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            links?.privateDnsServerName
        } else {
            null
        }
        val privateDnsSetting = runCatching {
            Settings.Global.getString(context.contentResolver, "private_dns_mode")
        }.getOrNull() ?: if (privateDnsActive) "strict/opportunistic" else "off"

        val rxBytes = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val txBytes = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)

        NetworkAuditSnapshot(
            hasActiveConnection = active != null && caps != null,
            transportSummary = if (transports.isEmpty()) "Disconnected" else transports.joinToString(" + "),
            interfaces = interfaces,
            dnsServers = dnsServers,
            privateDnsMode = privateDnsSetting,
            privateDnsHost = privateDnsHost,
            isVpnActive = isVpn,
            totalRxBytesSinceBoot = rxBytes,
            totalTxBytesSinceBoot = txBytes,
            note = "Reports Android-exposed network state, DNS, VPN, and boot traffic counters. Does not inspect encrypted HTTPS payloads."
        )
    }

    suspend fun captureIntegrityBaseline(apps: List<InstalledAppInfo>): Int = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val entities = apps.map { app ->
            BaselinePackageEntity(
                packageName = app.packageName,
                versionCode = app.versionCode,
                versionName = app.versionName,
                signingDigestSha256 = app.signingSha256,
                enabledState = if (app.isEnabled) 1 else 0,
                installerPackage = app.installerPackage,
                requestedPermissionsJson = json.encodeToString(app.grantedSensitivePermissions.sorted()),
                lastUpdatedAt = app.lastUpdateTime,
                capturedAt = now
            )
        }
        baselinePackageDao.clearAll()
        baselinePackageDao.insertAll(entities)
        entities.size
    }

    suspend fun compareWithIntegrityBaseline(apps: List<InstalledAppInfo>): List<IntegrityChangeEntry> =
        withContext(Dispatchers.IO) {
            val baseline = baselinePackageDao.getAll().associateBy { it.packageName }
            if (baseline.isEmpty()) return@withContext emptyList()

            val changes = mutableListOf<IntegrityChangeEntry>()
            val currentMap = apps.associateBy { it.packageName }

            for (app in apps) {
                val base = baseline[app.packageName]
                if (base == null) {
                    changes.add(
                        IntegrityChangeEntry(
                            packageName = app.packageName,
                            appLabel = app.appLabel,
                            changeSummary = "New package installed since baseline",
                            previousVersionCode = null,
                            currentVersionCode = app.versionCode,
                            previousSignature = null,
                            currentSignature = app.signingSha256,
                            previousInstaller = null,
                            currentInstaller = app.installerPackage,
                            permissionDelta = app.grantedSensitivePermissions
                        )
                    )
                    continue
                }

                val basePerms = runCatching {
                    json.decodeFromString<List<String>>(base.requestedPermissionsJson)
                }.getOrDefault(emptyList()).toSet()
                val newPerms = app.grantedSensitivePermissions.filter { it !in basePerms }

                val reasons = mutableListOf<String>()
                if (base.signingDigestSha256 != app.signingSha256) {
                    reasons.add("Signing certificate digest changed")
                }
                if (base.versionCode != app.versionCode) {
                    reasons.add("Version changed (${base.versionCode} -> ${app.versionCode})")
                }
                if (base.installerPackage != app.installerPackage) {
                    reasons.add("Installer changed (${base.installerPackage} -> ${app.installerPackage})")
                }
                if ((base.enabledState == 1) != app.isEnabled) {
                    reasons.add("Enabled state changed")
                }
                if (newPerms.isNotEmpty()) {
                    reasons.add("New sensitive permissions granted: ${newPerms.size}")
                }

                if (reasons.isNotEmpty()) {
                    changes.add(
                        IntegrityChangeEntry(
                            packageName = app.packageName,
                            appLabel = app.appLabel,
                            changeSummary = reasons.joinToString(" • "),
                            previousVersionCode = base.versionCode,
                            currentVersionCode = app.versionCode,
                            previousSignature = base.signingDigestSha256,
                            currentSignature = app.signingSha256,
                            previousInstaller = base.installerPackage,
                            currentInstaller = app.installerPackage,
                            permissionDelta = newPerms
                        )
                    )
                }
            }

            // Detect removed baseline packages
            for ((pkg, base) in baseline) {
                if (pkg !in currentMap) {
                    changes.add(
                        IntegrityChangeEntry(
                            packageName = pkg,
                            appLabel = pkg,
                            changeSummary = "Removed since baseline",
                            previousVersionCode = base.versionCode,
                            currentVersionCode = -1L,
                            previousSignature = base.signingDigestSha256,
                            currentSignature = "removed",
                            previousInstaller = base.installerPackage,
                            currentInstaller = null,
                            permissionDelta = emptyList()
                        )
                    )
                }
            }
            changes
        }

    private fun parseMeminfo(raw: String): List<ActivityProcessMetric> {
        val regex = Regex("""^\s*([\d,]+)K:\s+(\S+)\s+\(pid\s+(\d+)""")
        return raw.lineSequence()
            .mapNotNull { line ->
                val match = regex.find(line) ?: return@mapNotNull null
                val kb = match.groupValues[1].replace(",", "").toLongOrNull() ?: 0L
                val proc = match.groupValues[2]
                val pid = match.groupValues[3].toIntOrNull() ?: 0
                ActivityProcessMetric(
                    processName = proc,
                    pid = pid,
                    memoryKb = kb,
                    cpuPercent = null,
                    detail = "${kb / 1024} MB PSS"
                )
            }
            .sortedByDescending { it.memoryKb }
            .take(15)
            .toList()
    }

    private fun parseCpuinfo(raw: String): List<ActivityProcessMetric> {
        val regex = Regex("""^\s*([\d.]+)%\s+(\d+)/([^:\s]+):""")
        return raw.lineSequence()
            .mapNotNull { line ->
                val match = regex.find(line) ?: return@mapNotNull null
                val pct = match.groupValues[1]
                val pid = match.groupValues[2].toIntOrNull() ?: 0
                val proc = match.groupValues[3]
                ActivityProcessMetric(
                    processName = proc,
                    pid = pid,
                    memoryKb = 0L,
                    cpuPercent = "$pct%",
                    detail = line.trim()
                )
            }
            .take(15)
            .toList()
    }

    private fun parseActiveServices(raw: String): List<String> {
        val regex = Regex("""ServiceRecord\{[0-9a-fA-F]+\s+u\d+\s+([^}]+)\}""")
        return raw.lineSequence()
            .mapNotNull { regex.find(it)?.groupValues?.get(1)?.trim() }
            .distinct()
            .take(25)
            .toList()
    }
}
