package com.example.core.common

import android.content.Context
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuCapabilityManager
import com.example.core.shizuku.ShizukuConnectionManager
import com.example.core.storage.AppPreferencesStore
import com.example.core.storage.SecurityDatabase
import com.example.data.repository.SecurityRepository
import com.example.data.source.InstalledPackageDataSource
import com.example.engine.appcontrol.AppLifecycleController
import com.example.engine.appcontrol.CriticalAppProtector
import com.example.engine.appcontrol.ForegroundAppWatcher
import com.example.engine.energy.AppStandbyManager
import com.example.engine.energy.DozeManager
import com.example.engine.energy.DozeScreenStateCoordinator
import com.example.engine.optimization.ArtOptimizationEngine
import com.example.engine.optimization.StorageOptimizationEngine
import com.example.engine.security.SecurityAuditEngine

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: SecurityDatabase = SecurityDatabase.getInstance(appContext)
    val preferencesStore: AppPreferencesStore = AppPreferencesStore(appContext)

    val shizukuConnectionManager: ShizukuConnectionManager = ShizukuConnectionManager(appContext)
    val shellCommandExecutor: ShellCommandExecutor = ShellCommandExecutor(shizukuConnectionManager)
    val shizukuCapabilityManager: ShizukuCapabilityManager = ShizukuCapabilityManager(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor
    )

    val operationManager: OperationManager = OperationManager(database.operationLogDao())
    val multiUserHelper: MultiUserProfileHelper = MultiUserProfileHelper(appContext)
    val systemProtectionPolicyEngine: com.example.engine.appcontrol.SystemProtectionPolicyEngine =
        com.example.engine.appcontrol.SystemProtectionPolicyEngine(appContext)
    val criticalAppProtector: CriticalAppProtector = CriticalAppProtector(
        policyEngine = systemProtectionPolicyEngine,
        exclusionDao = database.exclusionDao()
    )

    val installedPackageDataSource: InstalledPackageDataSource = InstalledPackageDataSource(
        context = appContext,
        criticalAppProtector = criticalAppProtector,
        policyEngine = systemProtectionPolicyEngine,
        multiUserHelper = multiUserHelper
    )

    val securityRepository: SecurityRepository = SecurityRepository(
        packageDataSource = installedPackageDataSource,
        restrictedAppDao = database.restrictedAppDao(),
        reinstallRuleDao = database.reinstallRuleDao(),
        exclusionDao = database.exclusionDao(),
        operationLogDao = database.operationLogDao(),
        multiUserHelper = multiUserHelper,
        shizukuConnectionManager = shizukuConnectionManager
    )

    val securityAuditEngine: SecurityAuditEngine = SecurityAuditEngine(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor,
        baselinePackageDao = database.baselinePackageDao(),
        policyEngine = systemProtectionPolicyEngine,
        operationManager = operationManager
    )

    val artOptimizationEngine: ArtOptimizationEngine = ArtOptimizationEngine(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor,
        operationManager = operationManager
    )

    val storageOptimizationEngine: StorageOptimizationEngine = StorageOptimizationEngine(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor,
        operationManager = operationManager
    )

    val dozeManager: DozeManager = DozeManager(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor,
        policyEngine = systemProtectionPolicyEngine,
        operationManager = operationManager
    )

    val appStandbyManager: AppStandbyManager = AppStandbyManager(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor,
        operationManager = operationManager
    )

    val foregroundAppWatcher: ForegroundAppWatcher = ForegroundAppWatcher(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor
    )

    val appLifecycleController: AppLifecycleController = AppLifecycleController(
        context = appContext,
        connectionManager = shizukuConnectionManager,
        shellExecutor = shellCommandExecutor,
        restrictedAppDao = database.restrictedAppDao(),
        reinstallRuleDao = database.reinstallRuleDao(),
        criticalAppProtector = criticalAppProtector,
        multiUserHelper = multiUserHelper,
        operationManager = operationManager,
        foregroundWatcherProvider = { foregroundAppWatcher }
    )

    val dozeScreenStateCoordinator: DozeScreenStateCoordinator = DozeScreenStateCoordinator(appContext)
}
