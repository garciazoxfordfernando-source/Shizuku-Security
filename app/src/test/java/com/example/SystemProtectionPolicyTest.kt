package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.AppControlMode
import com.example.core.model.DozePhase
import com.example.core.model.DozeStatusInfo
import com.example.core.model.ExecutionMode
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OperationOutcome
import com.example.core.model.PrivacyAppAccess
import com.example.core.model.PrivacyCategoryGroup
import com.example.core.model.ShizukuConnectionState
import com.example.core.storage.AppPreferences
import com.example.engine.appcontrol.AppProtectionTier
import com.example.engine.appcontrol.PermissionProtectionStatus
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.AuditScreen
import com.example.ui.screens.EnergyScreen
import com.example.ui.theme.ShizukuSecurityTheme
import com.example.ui.viewmodel.AuditUiState
import com.example.ui.viewmodel.EnergyUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SystemProtectionPolicyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun registerPackage(
        app: ShizukuSecurityApp,
        pkg: String,
        label: String,
        isSystem: Boolean = false,
        isPersistent: Boolean = false
    ) {
        val spm = shadowOf(app.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            enabled = true
            flags = (if (isSystem) ApplicationInfo.FLAG_SYSTEM else 0) or
                (if (isPersistent) ApplicationInfo.FLAG_PERSISTENT else 0)
        }
        val pkgInfo = PackageInfo().apply {
            packageName = pkg
            applicationInfo = appInfo
            versionName = "1.0"
        }
        @Suppress("DEPRECATION")
        spm.installPackage(pkgInfo)
    }

    @Test
    fun `application package id matches requested com shizuku security app`() {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        assertEquals("com.shizuku.security.app", BuildConfig.APPLICATION_ID)
        assertEquals("com.shizuku.security.app", app.packageName)
    }

    @Test
    fun `two tier assessment separates critical components from non-critical system apps`() {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        registerPackage(app, "com.android.systemui", "System UI", isSystem = true, isPersistent = true)
        registerPackage(app, "com.oem.notes", "OEM Notes", isSystem = true, isPersistent = false)
        registerPackage(app, "com.example.userapp", "User App", isSystem = false, isPersistent = false)

        val engine = app.container.systemProtectionPolicyEngine

        val sysUi = engine.evaluateAppProtection("com.android.systemui")
        assertEquals(AppProtectionTier.CRITICAL_COMPONENT, sysUi.tier)
        assertTrue(sysUi.isCriticalProtected)
        assertTrue(sysUi.canDetermineSafely)

        val oemNotes = engine.evaluateAppProtection("com.oem.notes")
        assertEquals(AppProtectionTier.SYSTEM_APP, oemNotes.tier)
        assertTrue(oemNotes.isSystemApp)
        assertFalse(oemNotes.isCriticalProtected)

        val userApp = engine.evaluateAppProtection("com.example.userapp")
        assertEquals(AppProtectionTier.THIRD_PARTY, userApp.tier)
        assertFalse(userApp.isSystemApp)
        assertFalse(userApp.isCriticalProtected)

        val unknown = engine.evaluateAppProtection("com.unknown.uninstalled.pkg")
        assertFalse(unknown.canDetermineSafely)
    }

    @Test
    fun `doze manager internally blocks removal of critical packages and logs BLOCKED`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        registerPackage(app, "com.android.systemui", "System UI", isSystem = true, isPersistent = true)
        registerPackage(app, "android", "Android System", isSystem = true, isPersistent = true)
        registerPackage(app, "com.example.userapp", "User App", isSystem = false)

        val protectedMap = app.container.dozeManager.buildProtectedWhitelistMap(
            listOf("com.android.systemui", "android", "com.example.userapp")
        )
        assertTrue("com.android.systemui" in protectedMap)
        assertTrue("android" in protectedMap)
        assertFalse("com.example.userapp" in protectedMap)

        val removedSysUi = app.container.dozeManager.setWhitelisted("com.android.systemui", add = false)
        assertFalse(removedSysUi)

        val batchCount = app.container.dozeManager.removeMultipleFromWhitelist(
            listOf("com.android.systemui", "android")
        )
        assertEquals(0, batchCount)

        val logs = app.container.securityRepository.operationLogsFlow.first()
        assertTrue(
            logs.any {
                it.packageName == "com.android.systemui" &&
                    it.operationType == "DOZE_WHITELIST_REMOVE" &&
                    it.outcome == OperationOutcome.BLOCKED
            }
        )
    }

    @Test
    fun `critical permission evaluation and audit engine block revocation on critical system components`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        registerPackage(app, "com.android.systemui", "System UI", isSystem = true, isPersistent = true)
        registerPackage(app, "com.oem.notes", "OEM Notes", isSystem = true)
        registerPackage(app, "com.example.userapp", "User App", isSystem = false)

        val engine = app.container.systemProtectionPolicyEngine

        val criticalPerm = engine.evaluatePermissionProtection(
            "com.android.systemui",
            Manifest.permission.READ_PHONE_STATE
        )
        assertEquals(PermissionProtectionStatus.PROTECTED_CRITICAL_SYSTEM, criticalPerm.status)
        assertTrue(criticalPerm.isProtected)

        val nonDangerousPerm = engine.evaluatePermissionProtection(
            "com.example.userapp",
            Manifest.permission.INTERNET
        )
        assertEquals(PermissionProtectionStatus.ANDROID_FIXED_OR_NON_REVOCABLE, nonDangerousPerm.status)
        assertFalse(nonDangerousPerm.isRevocableByAndroid)

        val nonCriticalSystemPerm = engine.evaluatePermissionProtection(
            "com.oem.notes",
            Manifest.permission.CAMERA
        )
        assertEquals(PermissionProtectionStatus.MANAGEABLE, nonCriticalSystemPerm.status)
        assertFalse(nonCriticalSystemPerm.isProtected)

        val revokeBlocked = app.container.securityAuditEngine.revokePermissionWithShizuku(
            packageName = "com.android.systemui",
            permission = Manifest.permission.READ_PHONE_STATE,
            userId = 0
        )
        assertFalse(revokeBlocked)

        val logs = app.container.securityRepository.operationLogsFlow.first()
        assertTrue(
            logs.any {
                it.packageName == "com.android.systemui" &&
                    it.operationType == "REVOKE_PERMISSION" &&
                    it.outcome == OperationOutcome.BLOCKED
            }
        )
    }

    @Test
    fun `lifecycle controller blocks tier 2 critical components`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        registerPackage(app, "com.android.phone", "Phone Services", isSystem = true, isPersistent = true)

        val blocked = app.container.appLifecycleController.restrictApp(
            packageName = "com.android.phone",
            userId = 0,
            appLabel = "Phone Services",
            mode = AppControlMode.FREEZE_SUSPEND,
            rememberOnReinstall = false
        )
        assertFalse(blocked)

        val logs = app.container.securityRepository.operationLogsFlow.first()
        assertTrue(
            logs.any {
                it.packageName == "com.android.phone" &&
                    it.outcome == OperationOutcome.BLOCKED
            }
        )
    }

    @Test
    fun `energy screen disables remove button for protected doze apps and shows informative notice`() {
        val readyShizuku = ShizukuConnectionState(
            isShizukuInstalled = true,
            isBinderAlive = true,
            isPermissionGranted = true,
            isUserServiceBound = true,
            executionMode = ExecutionMode.ADB_SHELL
        )
        val dozeState = EnergyUiState(
            dozeStatus = DozeStatusInfo(
                deepState = DozePhase.ACTIVE,
                lightState = DozePhase.ACTIVE,
                whitelistedPackages = listOf("com.android.systemui", "com.example.userapp"),
                protectedWhitelistPackages = mapOf("com.android.systemui" to "Core Android system component")
            )
        )

        composeRule.setContent {
            ShizukuSecurityTheme {
                EnergyScreen(
                    energyState = dozeState,
                    preferences = AppPreferences(),
                    shizukuState = readyShizuku,
                    capabilities = emptyMap(),
                    onRefresh = {},
                    onForceIdle = {},
                    onUnforceIdle = {},
                    onToggleDozeWhitelist = { _, _ -> },
                    onSetDozeOnScreenOff = {},
                    onSetDozeScreenOffDelay = {},
                    onSetDozeUnforceOnUnlock = {},
                    onSetStandbyBucket = { _, _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("doze_protected_notice").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("doze_remove_com.android.systemui").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("doze_remove_com.example.userapp").performScrollTo().assertIsEnabled()
    }

    @Test
    fun `apps screen shows tier 1 system warning with browser research intent without auto freezing`() {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        val readyShizuku = ShizukuConnectionState(
            isShizukuInstalled = true,
            isBinderAlive = true,
            isPermissionGranted = true,
            isUserServiceBound = true,
            executionMode = ExecutionMode.ADB_SHELL
        )
        val tier1SystemApp = InstalledAppInfo(
            packageName = "com.oem.notes",
            appLabel = "OEM Notes",
            versionName = "1.0",
            versionCode = 1L,
            userId = 0,
            isSystemApp = true,
            isEnabled = true,
            isSuspended = false,
            installerPackage = null,
            isExternalInstaller = false,
            lastUpdateTime = 0L,
            grantedSensitivePermissions = emptyList(),
            isAccessibilityEnabled = false,
            isDeviceAdmin = false,
            isNotificationListener = false,
            hasOverlayPermission = false,
            hasAllFilesAccess = false,
            canInstallUnknownApps = false,
            isCriticalProtected = false,
            protectionReason = null,
            protectionTier = AppProtectionTier.SYSTEM_APP,
            canDetermineProtectionSafely = true,
            signingSha256 = "abc"
        )
        var restrictCalled = false

        composeRule.setContent {
            ShizukuSecurityTheme {
                AppsScreen(
                    installedApps = listOf(tier1SystemApp),
                    restrictedApps = emptyList(),
                    shizukuState = readyShizuku,
                    rememberRulesGlobal = false,
                    evaluatePermission = { pkg, perm ->
                        app.container.systemProtectionPolicyEngine.evaluatePermissionProtection(pkg, perm)
                    },
                    onRestrictApp = { _, _, _ -> restrictCalled = true },
                    onRestoreApp = {},
                    onCompileApp = { _, _ -> },
                    onAddExclusion = { _, _ -> },
                    onAddDozeWhitelist = {},
                    onRevokePermission = { _, _, _ -> }
                )
            }
        }

        // Switch filter to ALL or SYSTEM to see OEM Notes
        composeRule.onNodeWithTag("apps_filter_SYSTEM").performClick()
        composeRule.onNodeWithTag("app_card_com.oem.notes").performClick()
        composeRule.onNodeWithTag("app_suspend_button").performClick()

        // Warning dialog must appear and NOT auto-execute freeze
        composeRule.onNodeWithTag("sys_app_warning_dialog").assertIsDisplayed()
        assertFalse(restrictCalled)

        // Browser research button launches ACTION_VIEW Google search Intent
        composeRule.onNodeWithTag("sys_app_research_button").performClick()
        val firedIntent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, firedIntent.action)
        assertTrue(firedIntent.dataString?.contains("google.com/search") == true)
        assertTrue(firedIntent.dataString?.contains("com.oem.notes") == true)
        assertFalse(restrictCalled)

        // Cancel dismisses without freezing
        composeRule.onNodeWithTag("sys_app_cancel_button").performClick()
        assertFalse(restrictCalled)
    }

    @Test
    fun `audit privacy tab disables revoke on protected permissions and shows warning dialog`() {
        val readyShizuku = ShizukuConnectionState(
            isShizukuInstalled = true,
            isBinderAlive = true,
            isPermissionGranted = true,
            isUserServiceBound = true,
            executionMode = ExecutionMode.ADB_SHELL
        )
        val privacyState = AuditUiState(
            privacyGroups = listOf(
                PrivacyCategoryGroup(
                    categoryId = "phone",
                    title = "Phone",
                    apps = listOf(
                        PrivacyAppAccess(
                            packageName = "com.android.systemui",
                            appLabel = "System UI",
                            permissionName = Manifest.permission.READ_PHONE_STATE,
                            isGranted = true,
                            isSystemApp = true,
                            protectionTier = AppProtectionTier.CRITICAL_COMPONENT,
                            isProtectedCritical = true,
                            isRevocableByAndroid = true,
                            protectionLevelLabel = "dangerous",
                            protectionReason = "Essential runtime permission for critical component"
                        ),
                        PrivacyAppAccess(
                            packageName = "com.example.userapp",
                            appLabel = "User App",
                            permissionName = Manifest.permission.READ_PHONE_STATE,
                            isGranted = true,
                            isSystemApp = false,
                            protectionTier = AppProtectionTier.THIRD_PARTY,
                            isProtectedCritical = false,
                            isRevocableByAndroid = true,
                            protectionLevelLabel = "dangerous",
                            protectionReason = "Manageable"
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            ShizukuSecurityTheme {
                AuditScreen(
                    auditState = privacyState,
                    shizukuState = readyShizuku,
                    onRefresh = {},
                    onApplyHardening = {},
                    onRevokePermission = { _, _, _ -> },
                    onCaptureBaseline = {}
                )
            }
        }

        composeRule.onNodeWithTag("audit_tab_1").performClick()
        composeRule.onNodeWithTag("revoke_btn_com.android.systemui_${Manifest.permission.READ_PHONE_STATE}")
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("revoke_btn_com.example.userapp_${Manifest.permission.READ_PHONE_STATE}")
            .assertIsEnabled()

        composeRule.onNodeWithTag("perm_details_com.android.systemui_${Manifest.permission.READ_PHONE_STATE}")
            .performClick()
        composeRule.onNodeWithTag("protected_permission_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("System UI (com.android.systemui)").assertIsDisplayed()
    }
}
