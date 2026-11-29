package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.AppControlMode
import com.example.core.model.CapabilityId
import com.example.core.model.CapabilityStatus
import com.example.core.model.ExecutionMode
import com.example.core.model.OperationOutcome
import com.example.engine.appcontrol.PackageEventReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `read string from context matches Shizuku Security`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Shizuku Security", appName)
    }

    @Test
    fun `no shizuku mode classifies capabilities as shizuku required and blocks mutations`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        val caps = app.container.shizukuCapabilityManager.probeAllCapabilities()
        assertEquals(CapabilityStatus.SHIZUKU_REQUIRED, caps[CapabilityId.ART_OPTIMIZATION]?.status)
        assertEquals(CapabilityStatus.SHIZUKU_REQUIRED, caps[CapabilityId.DOZE_CONTROL]?.status)

        // Attempt to restrict a package without Shizuku must fail honestly and log BLOCKED
        val ok = app.container.appLifecycleController.restrictApp(
            packageName = "com.example.target",
            userId = 0,
            appLabel = "Target",
            mode = AppControlMode.SLEEP,
            rememberOnReinstall = false
        )
        assertFalse(ok)
        val logs = app.container.securityRepository.operationLogsFlow.first()
        assertTrue(logs.any { it.packageName == "com.example.target" && it.outcome == OperationOutcome.BLOCKED })
    }

    @Test
    fun `critical app protector blocks self and systemui`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        val selfCheck = app.container.criticalAppProtector.checkProtection(app.packageName)
        val sysUiCheck = app.container.criticalAppProtector.checkProtection("com.android.systemui")
        val shizukuCheck = app.container.criticalAppProtector.checkProtection("moe.shizuku.privileged.api")

        assertTrue(selfCheck.isProtected)
        assertTrue(sysUiCheck.isProtected)
        assertTrue(shizukuCheck.isProtected)
    }

    @Test
    fun `multiuser boundary check enforces root for cross user control`() {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        assertTrue(app.container.multiUserHelper.isCrossUserOperationAllowed(0, ExecutionMode.ADB_SHELL))
        assertFalse(app.container.multiUserHelper.isCrossUserOperationAllowed(10, ExecutionMode.ADB_SHELL))
        assertTrue(app.container.multiUserHelper.isCrossUserOperationAllowed(10, ExecutionMode.ROOT))
    }

    @Test
    fun `audit engine evaluates network and integrity baseline locally without shizuku`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        val net = app.container.securityAuditEngine.auditNetwork()
        assertNotNull(net.note)

        val apps = app.container.securityRepository.loadInstalledApps()
        val count = app.container.securityAuditEngine.captureIntegrityBaseline(apps)
        assertTrue(count > 0)
        val diff = app.container.securityAuditEngine.compareWithIntegrityBaseline(apps)
        assertEquals(0, diff.size)
    }

    @Test
    fun `package event receiver distinguishes update from uninstall`() = runTest {
        val app = ApplicationProvider.getApplicationContext<ShizukuSecurityApp>()
        val receiver = PackageEventReceiver()

        // Insert a restricted app with rememberOnReinstall=false
        app.container.database.restrictedAppDao().upsert(
            com.example.core.storage.RestrictedAppEntity(
                packageName = "com.example.updated",
                userId = 0,
                appLabel = "Updated App",
                mode = AppControlMode.SLEEP.name,
                originalStateSnapshotJson = "{}",
                isCurrentlyRestricted = true,
                rememberOnReinstall = false
            )
        )

        // Update removal (EXTRA_REPLACING=true) MUST NOT delete restricted app entry
        receiver.handlePackageEvent(app, "com.example.updated", Intent.ACTION_PACKAGE_REMOVED, replacing = true)
        assertNotNull(app.container.database.restrictedAppDao().getByPackage("com.example.updated"))

        // Real uninstall (EXTRA_REPLACING=false) MUST delete restricted app entry
        receiver.handlePackageEvent(app, "com.example.updated", Intent.ACTION_PACKAGE_REMOVED, replacing = false)
        assertEquals(null, app.container.database.restrictedAppDao().getByPackage("com.example.updated"))
    }

    @Test
    fun `main navigation across core screens renders cleanly`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shizuku_status_card").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_audit").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("audit_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_optimize").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("optimization_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_sleep_freeze").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sleep_freeze_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_energy").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("energy_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("topbar_apps_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("apps_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("topbar_history_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("history_settings_screen").assertIsDisplayed()
    }
}
