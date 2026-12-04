package com.example

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.AppControlMode
import com.example.core.model.AppFreezeState
import com.example.core.model.ExecutionMode
import com.example.core.model.OperationOutcome
import com.example.core.model.OriginalAppStateSnapshot
import com.example.core.model.ShizukuConnectionState
import com.example.core.shizuku.ShellExecutionResult
import com.example.core.storage.ExclusionEntity
import com.example.core.storage.RestrictedAppEntity
import com.example.engine.appcontrol.AppUsageClassification
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AutoFreezeRobolectricTest {

    private lateinit var app: ShizukuSecurityApp
    private val json = Json { encodeDefaults = true }

    private val readyShizukuState = ShizukuConnectionState(
        isShizukuInstalled = true,
        isServiceRunning = true,
        isBinderAlive = true,
        isPermissionGranted = true,
        isUserServiceBound = true,
        executionMode = ExecutionMode.ADB_SHELL,
        uid = 2000
    )

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        setUsageStatsPermission(true)
    }

    @After
    fun tearDown() = runTest {
        app.container.database.restrictedAppDao().getAll().forEach {
            app.container.database.restrictedAppDao().deleteByPackage(it.packageName)
        }
        app.container.database.exclusionDao().getAll().forEach {
            app.container.database.exclusionDao().deleteUserExclusion(it.packageName)
        }
        app.container.database.operationLogDao().clearAll()
        app.container.shellCommandExecutor.testExecutionHandler = null
    }

    private fun registerApp(
        packageName: String,
        label: String,
        isSystem: Boolean = false,
        isPersistent: Boolean = false,
        enabled: Boolean = true
    ) {
        val spm = shadowOf(app.packageManager)
        val appInfo = ApplicationInfo().apply {
            this.packageName = packageName
            name = label
            this.enabled = enabled
            flags = (if (isSystem) ApplicationInfo.FLAG_SYSTEM else 0) or
                (if (isPersistent) ApplicationInfo.FLAG_PERSISTENT else 0)
        }
        val pkgInfo = PackageInfo().apply {
            this.packageName = packageName
            applicationInfo = appInfo
            versionName = "1.0"
        }
        @Suppress("DEPRECATION")
        spm.installPackage(pkgInfo)
    }

    private fun setUsageStatsPermission(granted: Boolean) {
        val appOps = app.getSystemService(AppOpsManager::class.java)
        val shadowAppOps = shadowOf(appOps)
        val mode = if (granted) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED
        shadowAppOps.setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            app.packageName,
            mode
        )
    }

    private fun addUsageEvent(
        packageName: String,
        eventType: Int,
        timestamp: Long
    ) {
        val usm = app.getSystemService(UsageStatsManager::class.java)
        val shadowUsm = shadowOf(usm)
        val event = UsageEvents.Event()
        runCatching {
            val pkgField = UsageEvents.Event::class.java.getDeclaredField("mPackage").apply { isAccessible = true }
            pkgField.set(event, packageName)
        }
        runCatching {
            val typeField = UsageEvents.Event::class.java.getDeclaredField("mEventType").apply { isAccessible = true }
            typeField.set(event, eventType)
        }
        runCatching {
            val timeField = UsageEvents.Event::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
            timeField.set(event, timestamp)
        }
        shadowUsm.addEvent(event)
    }

    private fun createEmptySnapshot(packageName: String): String {
        val snapshot = OriginalAppStateSnapshot(
            packageName = packageName,
            userId = 0,
            wasEnabled = true,
            enabledSetting = 0,
            wasSuspended = false,
            originalStandbyBucket = "active",
            originalInactive = false,
            originalAppOps = mapOf("RUN_ANY_IN_BACKGROUND" to "default"),
            capturedAt = System.currentTimeMillis()
        )
        return json.encodeToString(snapshot)
    }

    @Test
    fun `Scenario A - Manual wake sets future bypass and cancels auto re-freeze while open`() = runTest {
        val pkg = "com.user.chat"
        registerApp(pkg, "Chat App", isSystem = false)

        val now = System.currentTimeMillis()
        val entry = RestrictedAppEntity(
            packageName = pkg,
            userId = 0,
            appLabel = "Chat App",
            mode = AppControlMode.FREEZE_SUSPEND.name,
            originalStateSnapshotJson = createEmptySnapshot(pkg),
            isCurrentlyRestricted = true,
            temporaryBypassUntil = 0L,
            lastAppliedAt = now - 60_000L,
            rememberOnReinstall = false
        )
        app.container.database.restrictedAppDao().upsert(entry)

        app.container.shizukuConnectionManager.setTestingState(readyShizukuState)
        app.container.shellCommandExecutor.testExecutionHandler = {
            ShellExecutionResult(it.id, OperationOutcome.SUCCESS, 0, "", "", null, ExecutionMode.ADB_SHELL)
        }

        val woke = app.container.appLifecycleController.temporarilyWakeApp(pkg, bypassDurationMs = 60_000L)
        assertTrue("Manual wake should succeed", woke)

        val updatedEntry = app.container.database.restrictedAppDao().getByPackage(pkg)
        assertNotNull(updatedEntry)
        assertFalse("Should no longer be marked as restricted in DB", updatedEntry!!.isCurrentlyRestricted)
        assertTrue("temporaryBypassUntil must be in future", updatedEntry.temporaryBypassUntil > now)

        val freezeState = app.container.appLifecycleController.resolveFreezeState(pkg)
        assertEquals(AppFreezeState.REACTIVATING, freezeState)

        val reapplied = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        assertFalse("Reapply must be cancelled while temporary bypass is active", reapplied)

        val latestLog = app.container.database.operationLogDao().observeRecent(5).first().firstOrNull()
        assertNotNull(latestLog)
        assertEquals("CANCELLED_BYPASS_ACTIVE", latestLog!!.newState)
        assertEquals(OperationOutcome.BLOCKED.name, latestLog.outcome)
    }

    @Test
    fun `Scenario B - Prolonged in-use app continuously classified as IN_USE and auto-freeze is blocked`() = runTest {
        val pkg = "com.user.video"
        registerApp(pkg, "Video Player", isSystem = false)
        setUsageStatsPermission(true)

        val now = System.currentTimeMillis()
        val entry = RestrictedAppEntity(
            packageName = pkg,
            userId = 0,
            appLabel = "Video Player",
            mode = AppControlMode.FREEZE_SUSPEND.name,
            originalStateSnapshotJson = createEmptySnapshot(pkg),
            isCurrentlyRestricted = false,
            temporaryBypassUntil = now - 5_000L,
            lastAppliedAt = now - 180_000L,
            rememberOnReinstall = false
        )
        app.container.database.restrictedAppDao().upsert(entry)

        addUsageEvent(pkg, UsageEvents.Event.ACTIVITY_RESUMED, now - 150_000L)

        val classification = app.container.foregroundAppWatcher.classifyAppUsage(pkg)
        assertEquals(AppUsageClassification.IN_USE, classification)

        val reapplied = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        assertFalse("Must not re-freeze while app is continuously IN_USE", reapplied)

        val latestLog = app.container.database.operationLogDao().observeRecent(5).first().firstOrNull()
        assertNotNull(latestLog)
        assertEquals("CANCELLED_IN_USE", latestLog!!.newState)
        assertEquals(OperationOutcome.BLOCKED.name, latestLog.outcome)
    }

    @Test
    fun `Scenario C - Fast intra-app activity transitions are classified as IN_USE not exit`() = runTest {
        val pkg = "com.user.browser"
        registerApp(pkg, "Web Browser", isSystem = false)
        setUsageStatsPermission(true)

        val now = System.currentTimeMillis()
        addUsageEvent(pkg, UsageEvents.Event.ACTIVITY_RESUMED, now - 10_000L)
        addUsageEvent(pkg, UsageEvents.Event.ACTIVITY_PAUSED, now - 2_000L)

        val classification = app.container.foregroundAppWatcher.classifyAppUsage(pkg)
        assertEquals("Intra-app transition must be classified as IN_USE", AppUsageClassification.IN_USE, classification)
    }

    @Test
    fun `Scenario D - Active temporary bypass blocks freezing even if usage detection returns UNKNOWN`() = runTest {
        val pkg = "com.user.reader"
        registerApp(pkg, "Reader", isSystem = false)
        setUsageStatsPermission(false)

        val now = System.currentTimeMillis()
        val entry = RestrictedAppEntity(
            packageName = pkg,
            userId = 0,
            appLabel = "Reader",
            mode = AppControlMode.FREEZE_SUSPEND.name,
            originalStateSnapshotJson = createEmptySnapshot(pkg),
            isCurrentlyRestricted = false,
            temporaryBypassUntil = now + 45_000L,
            lastAppliedAt = now - 60_000L,
            rememberOnReinstall = false
        )
        app.container.database.restrictedAppDao().upsert(entry)

        val reapplied = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        assertFalse("Reapply must be blocked by temporary bypass before any usage failure", reapplied)

        val latestLog = app.container.database.operationLogDao().observeRecent(5).first().firstOrNull()
        assertNotNull(latestLog)
        assertEquals("CANCELLED_BYPASS_ACTIVE", latestLog!!.newState)
    }

    @Test
    fun `Scenario E - Expired bypass re-evaluates and only freezes when confirmed IDLE`() = runTest {
        val pkg = "com.user.notes"
        val otherPkg = "com.user.launcher"
        registerApp(pkg, "Notes", isSystem = false)
        registerApp(otherPkg, "Launcher", isSystem = false)
        setUsageStatsPermission(true)

        val now = System.currentTimeMillis()
        val entry = RestrictedAppEntity(
            packageName = pkg,
            userId = 0,
            appLabel = "Notes",
            mode = AppControlMode.FREEZE_SUSPEND.name,
            originalStateSnapshotJson = createEmptySnapshot(pkg),
            isCurrentlyRestricted = false,
            temporaryBypassUntil = now - 10_000L,
            lastAppliedAt = now - 120_000L,
            rememberOnReinstall = false
        )
        app.container.database.restrictedAppDao().upsert(entry)

        addUsageEvent(pkg, UsageEvents.Event.ACTIVITY_RESUMED, now - 5_000L)
        val reappliedWhileActive = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        assertFalse("Must not freeze if expired bypass app is still IN_USE", reappliedWhileActive)

        addUsageEvent(otherPkg, UsageEvents.Event.ACTIVITY_RESUMED, now - 1_000L)

        app.container.shizukuConnectionManager.setTestingState(readyShizukuState)
        app.container.shellCommandExecutor.testExecutionHandler = {
            ShellExecutionResult(it.id, OperationOutcome.SUCCESS, 0, "", "", null, ExecutionMode.ADB_SHELL)
        }

        val reappliedWhenIdle = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        assertTrue("Must reapply restriction once app is confirmed IDLE", reappliedWhenIdle)

        val finalEntry = app.container.database.restrictedAppDao().getByPackage(pkg)
        assertNotNull(finalEntry)
        assertTrue("Should be marked as restricted", finalEntry!!.isCurrentlyRestricted)
    }

    @Test
    fun `Scenario F - Concurrent manual wake and scheduled freeze race condition resolves safely`() = runTest {
        val pkg = "com.user.race"
        registerApp(pkg, "Race App", isSystem = false)

        val now = System.currentTimeMillis()
        val entry = RestrictedAppEntity(
            packageName = pkg,
            userId = 0,
            appLabel = "Race App",
            mode = AppControlMode.FREEZE_SUSPEND.name,
            originalStateSnapshotJson = createEmptySnapshot(pkg),
            isCurrentlyRestricted = true,
            temporaryBypassUntil = 0L,
            lastAppliedAt = now - 60_000L,
            rememberOnReinstall = false
        )
        app.container.database.restrictedAppDao().upsert(entry)

        app.container.shizukuConnectionManager.setTestingState(readyShizukuState)
        app.container.shellCommandExecutor.testExecutionHandler = {
            ShellExecutionResult(it.id, OperationOutcome.SUCCESS, 0, "", "", null, ExecutionMode.ADB_SHELL)
        }

        var wakeSuccess = false
        var reapplySuccess = true

        val jobWake = launch {
            wakeSuccess = app.container.appLifecycleController.temporarilyWakeApp(pkg, bypassDurationMs = 60_000L)
        }
        val jobReapply = launch {
            reapplySuccess = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        }

        jobWake.join()
        jobReapply.join()

        assertTrue("Manual wake should succeed", wakeSuccess)
        assertFalse("Reapply during or after manual wake must not re-freeze", reapplySuccess)

        val dbEntry = app.container.database.restrictedAppDao().getByPackage(pkg)
        assertNotNull(dbEntry)
        assertFalse("App must remain awake/unrestricted after manual wake", dbEntry!!.isCurrentlyRestricted)
    }

    @Test
    fun `Scenario G - Device reboot reconciles real state without mass unfreezing`() = runTest {
        val pkgFrozen = "com.user.frozen"
        val pkgReenabled = "com.user.reenabled"
        val pkgOrphaned = "com.user.orphaned"

        registerApp(pkgFrozen, "Frozen App", isSystem = false, enabled = false)
        registerApp(pkgReenabled, "Reenabled App", isSystem = false, enabled = true)

        val now = System.currentTimeMillis()
        val dao = app.container.database.restrictedAppDao()
        dao.upsert(RestrictedAppEntity(pkgFrozen, 0, "Frozen App", AppControlMode.FREEZE_DISABLE.name, createEmptySnapshot(pkgFrozen), true, 0L, now, false))
        dao.upsert(RestrictedAppEntity(pkgReenabled, 0, "Reenabled App", AppControlMode.FREEZE_DISABLE.name, createEmptySnapshot(pkgReenabled), true, 0L, now, false))
        dao.upsert(RestrictedAppEntity(pkgOrphaned, 0, "Orphaned App", AppControlMode.FREEZE_DISABLE.name, createEmptySnapshot(pkgOrphaned), true, 0L, now, false))

        val summary = app.container.appLifecycleController.reconcileRealState()

        assertEquals("Should detect 1 orphaned app", 1, summary.removedOrphanedCount)
        assertEquals("Should correct 1 re-enabled app", 1, summary.correctedStateCount)

        val frozenInDb = dao.getByPackage(pkgFrozen)
        assertNotNull("Frozen app must remain in DB", frozenInDb)
        assertTrue("Frozen app must remain restricted without mass unfreezing", frozenInDb!!.isCurrentlyRestricted)

        val reenabledInDb = dao.getByPackage(pkgReenabled)
        assertNotNull(reenabledInDb)
        assertFalse("Re-enabled app must be updated to unrestricted", reenabledInDb!!.isCurrentlyRestricted)

        val orphanedInDb = dao.getByPackage(pkgOrphaned)
        assertNull("Orphaned app must be removed from DB", orphanedInDb)
    }

    @Test
    fun `Scenario H - System and critical applications are strictly protected and never auto-frozen`() = runTest {
        val sysUi = "com.android.systemui"
        val bankApp = "com.user.bank"
        registerApp(sysUi, "System UI", isSystem = true, isPersistent = true)
        registerApp(bankApp, "Bank App", isSystem = false)

        app.container.database.exclusionDao().upsert(
            ExclusionEntity(
                packageName = bankApp,
                reason = "User excluded finance",
                isSystemProtected = false,
                addedAt = System.currentTimeMillis()
            )
        )

        val sysUiProtection = app.container.criticalAppProtector.checkProtection(sysUi)
        assertTrue("System UI must be protected", sysUiProtection.isProtected)

        val bankProtection = app.container.criticalAppProtector.checkProtection(bankApp)
        assertTrue("Excluded bank app must be protected", bankProtection.isProtected)

        assertEquals(AppFreezeState.PROTECTED, app.container.appLifecycleController.resolveFreezeState(sysUi))
        assertEquals(AppFreezeState.PROTECTED, app.container.appLifecycleController.resolveFreezeState(bankApp))

        val restrictSysUi = app.container.appLifecycleController.restrictApp(sysUi, 0, "System UI", AppControlMode.FREEZE_DISABLE, false)
        assertFalse("System UI cannot be restricted", restrictSysUi)

        val restrictBank = app.container.appLifecycleController.restrictApp(bankApp, 0, "Bank App", AppControlMode.FREEZE_DISABLE, false)
        assertFalse("Excluded app cannot be restricted", restrictBank)
    }

    @Test
    fun `Scenario I - Missing permissions inhibits auto-freeze and cancels with UNKNOWN classification`() = runTest {
        val pkg = "com.user.sample"
        registerApp(pkg, "Sample App", isSystem = false)

        setUsageStatsPermission(false)
        app.container.shizukuConnectionManager.setTestingState(ShizukuConnectionState())

        val now = System.currentTimeMillis()
        val entry = RestrictedAppEntity(
            packageName = pkg,
            userId = 0,
            appLabel = "Sample App",
            mode = AppControlMode.FREEZE_SUSPEND.name,
            originalStateSnapshotJson = createEmptySnapshot(pkg),
            isCurrentlyRestricted = false,
            temporaryBypassUntil = now - 5_000L,
            lastAppliedAt = now - 60_000L,
            rememberOnReinstall = false
        )
        app.container.database.restrictedAppDao().upsert(entry)

        val classification = app.container.foregroundAppWatcher.classifyAppUsage(pkg)
        assertEquals(AppUsageClassification.UNKNOWN, classification)

        val reapplied = app.container.appLifecycleController.reapplyRestrictionIfNeeded(pkg)
        assertFalse("Reapply must be cancelled when usage state is UNKNOWN", reapplied)

        val latestLog = app.container.database.operationLogDao().observeRecent(5).first().firstOrNull()
        assertNotNull(latestLog)
        assertEquals("CANCELLED_UNKNOWN_STATE", latestLog!!.newState)
        assertEquals(OperationOutcome.BLOCKED.name, latestLog.outcome)
    }
}
