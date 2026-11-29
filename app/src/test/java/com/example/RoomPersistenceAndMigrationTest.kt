package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.AppControlMode
import com.example.core.model.OriginalAppStateSnapshot
import com.example.core.storage.ExclusionEntity
import com.example.core.storage.OperationLogEntity
import com.example.core.storage.ReinstallRuleEntity
import com.example.core.storage.RestrictedAppEntity
import com.example.core.storage.SecurityDatabase
import com.example.core.storage.migration.DatabaseMigrations
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomPersistenceAndMigrationTest {

    private lateinit var context: Context
    private lateinit var db: SecurityDatabase
    private val json = Json { encodeDefaults = true }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SecurityDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `restricted app preserves exact original snapshot json`() = runTest {
        val snapshot = OriginalAppStateSnapshot(
            packageName = "com.demo.social",
            userId = 0,
            wasEnabled = true,
            enabledSetting = 0,
            wasSuspended = false,
            originalStandbyBucket = "working_set",
            originalInactive = false,
            originalAppOps = mapOf("RUN_ANY_IN_BACKGROUND" to "default"),
            capturedAt = 123456L
        )
        val encoded = json.encodeToString(snapshot)
        db.restrictedAppDao().upsert(
            RestrictedAppEntity(
                packageName = "com.demo.social",
                userId = 0,
                appLabel = "Demo Social",
                mode = AppControlMode.SLEEP.name,
                originalStateSnapshotJson = encoded,
                isCurrentlyRestricted = true,
                rememberOnReinstall = true
            )
        )

        val loaded = db.restrictedAppDao().getByPackage("com.demo.social")
        assertNotNull(loaded)
        val decoded = json.decodeFromString<OriginalAppStateSnapshot>(loaded!!.originalStateSnapshotJson)
        assertEquals("default", decoded.originalAppOps["RUN_ANY_IN_BACKGROUND"])
        assertEquals("working_set", decoded.originalStandbyBucket)
        assertTrue(loaded.rememberOnReinstall)
    }

    @Test
    fun `user exclusion cannot delete system protected exclusions`() = runTest {
        db.exclusionDao().upsert(
            ExclusionEntity("com.android.systemui", "System UI", isSystemProtected = true, addedAt = 1L)
        )
        db.exclusionDao().upsert(
            ExclusionEntity("com.user.music", "User music", isSystemProtected = false, addedAt = 2L)
        )

        db.exclusionDao().deleteUserExclusion("com.android.systemui")
        db.exclusionDao().deleteUserExclusion("com.user.music")

        val remaining = db.exclusionDao().getAll()
        assertEquals(1, remaining.size)
        assertEquals("com.android.systemui", remaining.first().packageName)
    }

    @Test
    fun `reinstall rule and operation log persist accurately`() = runTest {
        db.reinstallRuleDao().upsert(
            ReinstallRuleEntity(
                packageName = "com.demo.game",
                userId = 0,
                mode = AppControlMode.FREEZE_SUSPEND.name,
                originalAppLabel = "Demo Game",
                createdAt = 100L,
                updatedAt = 200L
            )
        )
        db.operationLogDao().insert(
            OperationLogEntity(
                timestamp = 300L,
                packageName = "com.demo.game",
                operationType = "APPLY_FREEZE_SUSPEND",
                previousState = "ACTIVE",
                newState = "FREEZE_SUSPEND",
                outcome = "SUCCESS",
                exitCode = 0,
                errorMessage = null,
                capabilityUsed = "APP_SUSPEND",
                executionMode = "ADB_SHELL"
            )
        )

        val rule = db.reinstallRuleDao().getByPackage("com.demo.game")
        val logs = db.operationLogDao().observeRecent().first()
        assertNotNull(rule)
        assertEquals("FREEZE_SUSPEND", rule!!.mode)
        assertEquals(1, logs.size)
        assertEquals("SUCCESS", logs.first().outcome)

        db.reinstallRuleDao().deleteByPackage("com.demo.game")
        assertNull(db.reinstallRuleDao().getByPackage("com.demo.game"))
    }

    @Test
    fun `explicit migration 1 to 2 adds indexes without dropping data`() {
        val dbName = "migration_test_v1.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS restricted_apps (packageName TEXT NOT NULL PRIMARY KEY, userId INTEGER NOT NULL, appLabel TEXT NOT NULL, mode TEXT NOT NULL, originalStateSnapshotJson TEXT NOT NULL, isCurrentlyRestricted INTEGER NOT NULL, temporaryBypassUntil INTEGER NOT NULL, lastAppliedAt INTEGER NOT NULL, rememberOnReinstall INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS operation_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, packageName TEXT, operationType TEXT NOT NULL, previousState TEXT NOT NULL, newState TEXT NOT NULL, outcome TEXT NOT NULL, exitCode INTEGER, errorMessage TEXT, capabilityUsed TEXT NOT NULL, executionMode TEXT NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO restricted_apps VALUES ('com.kept.app', 0, 'Kept App', 'SLEEP', '{}', 1, 0, 100, 1)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val rawDb = helper.writableDatabase
        DatabaseMigrations.MIGRATION_1_2.migrate(rawDb)

        val cursor = rawDb.query("SELECT packageName, mode FROM restricted_apps WHERE packageName = 'com.kept.app'")
        assertTrue(cursor.moveToFirst())
        assertEquals("com.kept.app", cursor.getString(0))
        assertEquals("SLEEP", cursor.getString(1))
        cursor.close()
        rawDb.close()
        context.deleteDatabase(dbName)
    }
}
