package com.example.core.storage.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object DatabaseMigrations {
    /**
     * Explicit non-destructive migration from v1 to v2.
     * Adds an index on operation_logs(timestamp) for fast history queries and ensures
     * baseline_packages retains requestedPermissionsJson without dropping any user rules.
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_operation_logs_timestamp ON operation_logs(timestamp DESC)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_restricted_apps_restricted ON restricted_apps(isCurrentlyRestricted)"
            )
        }
    }
}
