package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.AppContainer
import com.example.core.model.ArtAppStatus
import com.example.core.model.ArtOptimizationProgress
import com.example.core.model.ArtOptimizationReport
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OptimizationMode
import com.example.core.model.SafeCleanupCandidate
import com.example.core.model.StorageSummary
import com.example.engine.optimization.StorageCleanupResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OptimizationUiState(
    val isLoading: Boolean = false,
    val selectedMode: OptimizationMode = OptimizationMode.SPEED_PROFILE,
    val artStatuses: List<ArtAppStatus> = emptyList(),
    val lastReport: ArtOptimizationReport? = null,
    val storageSummary: StorageSummary? = null,
    val lastStorageResult: StorageCleanupResult? = null,
    val statusMessage: String? = null
)

class OptimizationViewModel(
    private val container: AppContainer
) : ViewModel() {

    val progress: StateFlow<ArtOptimizationProgress> = container.artOptimizationEngine.progress

    private val _uiState = MutableStateFlow(OptimizationUiState())
    val uiState: StateFlow<OptimizationUiState> = _uiState.asStateFlow()

    fun refresh(apps: List<InstalledAppInfo>? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val resolvedApps = apps ?: container.securityRepository.loadInstalledApps()
            val art = container.artOptimizationEngine.inspectArtStatuses(resolvedApps)
            val storage = container.storageOptimizationEngine.loadStorageSummary(resolvedApps)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    artStatuses = art,
                    storageSummary = storage
                )
            }
        }
    }

    fun selectMode(mode: OptimizationMode) {
        _uiState.update { it.copy(selectedMode = mode) }
    }

    fun runReoptimization(apps: List<InstalledAppInfo>? = null) {
        viewModelScope.launch {
            val statuses = _uiState.value.artStatuses.ifEmpty {
                val resolved = apps ?: container.securityRepository.loadInstalledApps()
                container.artOptimizationEngine.inspectArtStatuses(resolved)
            }
            val report = container.artOptimizationEngine.reoptimizeApplications(
                statuses = statuses,
                mode = _uiState.value.selectedMode
            )
            _uiState.update {
                it.copy(
                    lastReport = report,
                    statusMessage = "ART task finished: ${report.succeededCount} succeeded, ${report.failedCount} failed, ${report.skippedCount} skipped."
                )
            }
            refresh(apps)
        }
    }

    fun optimizeSingleApp(packageName: String, mode: OptimizationMode) {
        viewModelScope.launch {
            val prev = _uiState.value.artStatuses.firstOrNull { it.packageName == packageName }?.currentFilter ?: "unknown"
            val ok = container.artOptimizationEngine.optimizeSinglePackage(packageName, mode, prev)
            _uiState.update {
                it.copy(
                    statusMessage = if (ok) {
                        "Executed ${mode.titleKey} for $packageName"
                    } else {
                        "Failed or unsupported: ${mode.titleKey} for $packageName"
                    }
                )
            }
            refresh()
        }
    }

    fun trimSystemCaches() {
        viewModelScope.launch {
            val res = container.storageOptimizationEngine.trimSystemCaches()
            _uiState.update {
                it.copy(lastStorageResult = res, statusMessage = res.message)
            }
            refresh()
        }
    }

    fun runArtCleanup() {
        viewModelScope.launch {
            val res = container.storageOptimizationEngine.runArtCleanup()
            _uiState.update {
                it.copy(lastStorageResult = res, statusMessage = res.message)
            }
            refresh()
        }
    }

    fun deleteSafeCandidate(candidate: SafeCleanupCandidate) {
        viewModelScope.launch {
            val res = container.storageOptimizationEngine.deleteSafeCandidate(candidate)
            _uiState.update {
                it.copy(lastStorageResult = res, statusMessage = res.message)
            }
            refresh()
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }
}
