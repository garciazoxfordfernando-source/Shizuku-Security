package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.AppContainer
import com.example.core.model.ActivityAuditSnapshot
import com.example.core.model.AuditFinding
import com.example.core.model.CapabilityId
import com.example.core.model.CapabilityInfo
import com.example.core.model.InstalledAppInfo
import com.example.core.model.IntegrityChangeEntry
import com.example.core.model.NetworkAuditSnapshot
import com.example.core.model.OperationLogEntry
import com.example.core.model.PrivacyCategoryGroup
import com.example.core.model.ShizukuConnectionState
import com.example.core.model.SystemSecurityStatus
import com.example.core.model.UserProfileBoundary
import com.example.engine.appcontrol.PermissionProtectionAssessment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuditUiState(
    val isLoading: Boolean = false,
    val appFindings: List<AuditFinding> = emptyList(),
    val systemStatus: SystemSecurityStatus? = null,
    val privacyGroups: List<PrivacyCategoryGroup> = emptyList(),
    val activitySnapshot: ActivityAuditSnapshot? = null,
    val networkSnapshot: NetworkAuditSnapshot? = null,
    val integrityChanges: List<IntegrityChangeEntry> = emptyList(),
    val baselineCount: Int = 0,
    val statusMessage: String? = null
)

class HomeAndAuditViewModel(
    private val container: AppContainer
) : ViewModel() {

    val shizukuState: StateFlow<ShizukuConnectionState> = container.shizukuConnectionManager.state

    val capabilities: StateFlow<Map<CapabilityId, CapabilityInfo>> =
        container.shizukuCapabilityManager.capabilities

    val recentLogs: StateFlow<List<OperationLogEntry>> =
        container.securityRepository.operationLogsFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _profiles = MutableStateFlow<List<UserProfileBoundary>>(emptyList())
    val profiles: StateFlow<List<UserProfileBoundary>> = _profiles.asStateFlow()

    private val _auditState = MutableStateFlow(AuditUiState())
    val auditState: StateFlow<AuditUiState> = _auditState.asStateFlow()

    init {
        viewModelScope.launch {
            // Auto-refresh capabilities whenever Shizuku readiness changes
            shizukuState.map { it.isReady }.distinctUntilChanged().collect {
                container.shizukuCapabilityManager.probeAllCapabilities()
                _profiles.value = container.securityRepository.getUserProfiles()
            }
        }
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _auditState.update { it.copy(isLoading = true) }
            container.shizukuConnectionManager.refreshStatus()
            container.shizukuCapabilityManager.probeAllCapabilities()
            _profiles.value = container.securityRepository.getUserProfiles()

            val apps = container.securityRepository.loadInstalledApps()
            _installedApps.value = apps

            val appFindings = container.securityAuditEngine.auditApplications(apps)
            val sysStatus = container.securityAuditEngine.auditSystem()
            val privacy = container.securityAuditEngine.buildPrivacyCategories(apps)
            val activity = container.securityAuditEngine.auditActivity()
            val network = container.securityAuditEngine.auditNetwork()
            val baselineCount = container.database.baselinePackageDao().getAll().size
            val integrity = container.securityAuditEngine.compareWithIntegrityBaseline(apps)

            _auditState.update {
                it.copy(
                    isLoading = false,
                    appFindings = appFindings,
                    systemStatus = sysStatus,
                    privacyGroups = privacy,
                    activitySnapshot = activity,
                    networkSnapshot = network,
                    integrityChanges = integrity,
                    baselineCount = baselineCount
                )
            }
        }
    }

    fun requestShizukuPermission() {
        container.shizukuConnectionManager.requestPermission()
    }

    fun reconnectShizuku() {
        container.shizukuConnectionManager.refreshStatus()
        container.shizukuConnectionManager.ensureUserServiceBound()
    }

    fun openShizukuApp(): Boolean = container.shizukuConnectionManager.openShizukuApp()

    fun applyHardening(actionId: String) {
        viewModelScope.launch {
            val ok = container.securityAuditEngine.applyCompatibleSystemHardening(actionId)
            _auditState.update {
                it.copy(
                    statusMessage = if (ok) {
                        "Compatible hardening applied and verified."
                    } else {
                        "Hardening action blocked or unavailable under current privileges."
                    }
                )
            }
            refreshAll()
        }
    }

    fun revokePermission(packageName: String, permission: String, userId: Int) {
        viewModelScope.launch {
            val ok = container.securityAuditEngine.revokePermissionWithShizuku(packageName, permission, userId)
            _auditState.update {
                it.copy(
                    statusMessage = if (ok) {
                        "Revoked $permission for $packageName."
                    } else {
                        "Could not revoke $permission (protected or Shizuku unavailable). Use System Settings if needed."
                    }
                )
            }
            refreshAll()
        }
    }

    fun captureBaseline() {
        viewModelScope.launch {
            val apps = _installedApps.value.ifEmpty { container.securityRepository.loadInstalledApps() }
            val count = container.securityAuditEngine.captureIntegrityBaseline(apps)
            val diff = container.securityAuditEngine.compareWithIntegrityBaseline(apps)
            _auditState.update {
                it.copy(
                    baselineCount = count,
                    integrityChanges = diff,
                    statusMessage = "Captured observable baseline for $count packages."
                )
            }
        }
    }

    fun evaluatePermission(packageName: String, permission: String): PermissionProtectionAssessment =
        container.systemProtectionPolicyEngine.evaluatePermissionProtection(packageName, permission)

    fun clearStatusMessage() {
        _auditState.update { it.copy(statusMessage = null) }
    }
}
