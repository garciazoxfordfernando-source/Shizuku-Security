package com.example.data.repository

import com.example.core.common.MultiUserProfileHelper
import com.example.core.model.ExclusionItem
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OperationLogEntry
import com.example.core.model.ReinstallRule
import com.example.core.model.RestrictedAppEntry
import com.example.core.model.UserProfileBoundary
import com.example.core.shizuku.ShizukuConnectionManager
import com.example.core.storage.ExclusionEntity
import com.example.core.storage.dao.ExclusionDao
import com.example.core.storage.dao.OperationLogDao
import com.example.core.storage.dao.ReinstallRuleDao
import com.example.core.storage.dao.RestrictedAppDao
import com.example.data.source.InstalledPackageDataSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SecurityRepository(
    private val packageDataSource: InstalledPackageDataSource,
    private val restrictedAppDao: RestrictedAppDao,
    private val reinstallRuleDao: ReinstallRuleDao,
    private val exclusionDao: ExclusionDao,
    private val operationLogDao: OperationLogDao,
    private val multiUserHelper: MultiUserProfileHelper,
    private val shizukuConnectionManager: ShizukuConnectionManager
) {
    val restrictedAppsFlow: Flow<List<RestrictedAppEntry>> =
        restrictedAppDao.observeAll().map { list -> list.map { it.toModel() } }

    val reinstallRulesFlow: Flow<List<ReinstallRule>> =
        reinstallRuleDao.observeAll().map { list -> list.map { it.toModel() } }

    val exclusionsFlow: Flow<List<ExclusionItem>> =
        exclusionDao.observeAll().map { list ->
            list.map {
                ExclusionItem(
                    packageName = it.packageName,
                    reason = it.reason,
                    isSystemProtected = it.isSystemProtected,
                    addedAt = it.addedAt
                )
            }
        }

    val operationLogsFlow: Flow<List<OperationLogEntry>> =
        operationLogDao.observeRecent(250).map { list -> list.map { it.toModel() } }

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = packageDataSource.loadInstalledApps()

    fun getUserProfiles(): List<UserProfileBoundary> =
        multiUserHelper.getDetectedProfiles(shizukuConnectionManager.state.value.executionMode)

    suspend fun addUserExclusion(packageName: String, reason: String) {
        exclusionDao.upsert(
            ExclusionEntity(
                packageName = packageName,
                reason = reason.ifBlank { "User exclusion" },
                isSystemProtected = false,
                addedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun removeUserExclusion(packageName: String) {
        exclusionDao.deleteUserExclusion(packageName)
    }

    suspend fun deleteReinstallRule(packageName: String) {
        reinstallRuleDao.deleteByPackage(packageName)
    }

    suspend fun clearOperationLogs() {
        operationLogDao.clearAll()
    }
}
