package com.example.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.core.storage.BaselinePackageEntity
import com.example.core.storage.ExclusionEntity
import com.example.core.storage.OperationLogEntity
import com.example.core.storage.ReinstallRuleEntity
import com.example.core.storage.RestrictedAppEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RestrictedAppDao {
    @Query("SELECT * FROM restricted_apps ORDER BY appLabel ASC")
    fun observeAll(): Flow<List<RestrictedAppEntity>>

    @Query("SELECT * FROM restricted_apps")
    suspend fun getAll(): List<RestrictedAppEntity>

    @Query("SELECT * FROM restricted_apps WHERE packageName = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): RestrictedAppEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RestrictedAppEntity)

    @Query("DELETE FROM restricted_apps WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("UPDATE restricted_apps SET temporaryBypassUntil = :until WHERE packageName = :packageName")
    suspend fun updateTemporaryBypass(packageName: String, until: Long)
}

@Dao
interface ReinstallRuleDao {
    @Query("SELECT * FROM reinstall_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ReinstallRuleEntity>>

    @Query("SELECT * FROM reinstall_rules WHERE packageName = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): ReinstallRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: ReinstallRuleEntity)

    @Query("DELETE FROM reinstall_rules WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}

@Dao
interface ExclusionDao {
    @Query("SELECT * FROM exclusions ORDER BY packageName ASC")
    fun observeAll(): Flow<List<ExclusionEntity>>

    @Query("SELECT * FROM exclusions")
    suspend fun getAll(): List<ExclusionEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM exclusions WHERE packageName = :packageName)")
    suspend fun isExcluded(packageName: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ExclusionEntity)

    @Query("DELETE FROM exclusions WHERE packageName = :packageName AND isSystemProtected = 0")
    suspend fun deleteUserExclusion(packageName: String)
}

@Dao
interface BaselinePackageDao {
    @Query("SELECT * FROM baseline_packages ORDER BY packageName ASC")
    fun observeAll(): Flow<List<BaselinePackageEntity>>

    @Query("SELECT * FROM baseline_packages")
    suspend fun getAll(): List<BaselinePackageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<BaselinePackageEntity>)

    @Query("DELETE FROM baseline_packages")
    suspend fun clearAll()
}

@Dao
interface OperationLogDao {
    @Query("SELECT * FROM operation_logs ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<OperationLogEntity>>

    @Insert
    suspend fun insert(entry: OperationLogEntity): Long

    @Query("DELETE FROM operation_logs WHERE timestamp < :olderThan")
    suspend fun pruneOlderThan(olderThan: Long)

    @Query("DELETE FROM operation_logs")
    suspend fun clearAll()
}
