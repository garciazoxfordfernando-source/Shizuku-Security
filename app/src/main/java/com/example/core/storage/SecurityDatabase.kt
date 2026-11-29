package com.example.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.core.storage.dao.BaselinePackageDao
import com.example.core.storage.dao.ExclusionDao
import com.example.core.storage.dao.OperationLogDao
import com.example.core.storage.dao.ReinstallRuleDao
import com.example.core.storage.dao.RestrictedAppDao
import com.example.core.storage.migration.DatabaseMigrations

@Database(
    entities = [
        RestrictedAppEntity::class,
        ReinstallRuleEntity::class,
        ExclusionEntity::class,
        BaselinePackageEntity::class,
        OperationLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class SecurityDatabase : RoomDatabase() {
    abstract fun restrictedAppDao(): RestrictedAppDao
    abstract fun reinstallRuleDao(): ReinstallRuleDao
    abstract fun exclusionDao(): ExclusionDao
    abstract fun baselinePackageDao(): BaselinePackageDao
    abstract fun operationLogDao(): OperationLogDao

    companion object {
        @Volatile
        private var INSTANCE: SecurityDatabase? = null

        fun getInstance(context: Context): SecurityDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SecurityDatabase::class.java,
                    "shizuku_security.db"
                )
                    .addMigrations(DatabaseMigrations.MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
