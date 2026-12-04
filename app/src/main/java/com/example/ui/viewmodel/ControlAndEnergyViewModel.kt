package com.example.ui.viewmodel

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.common.AppContainer
import com.example.core.model.AppControlMode
import com.example.core.model.AppStandbyEntry
import com.example.core.model.DozeStatusInfo
import com.example.core.model.ExclusionItem
import com.example.core.model.InstalledAppInfo
import com.example.core.model.ReinstallRule
import com.example.core.model.RestrictedAppEntry
import com.example.core.model.StandbyBucket
import com.example.core.storage.AppPreferences
import com.example.core.storage.ThemeMode
import com.example.overlay.FloatingMenuService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EnergyUiState(
    val isLoading: Boolean = false,
    val dozeStatus: DozeStatusInfo = DozeStatusInfo(),
    val standbyEntries: List<AppStandbyEntry> = emptyList(),
    val statusMessage: String? = null
)

class ControlAndEnergyViewModel(
    private val container: AppContainer
) : ViewModel() {

    val preferences: StateFlow<AppPreferences> =
        container.preferencesStore.preferencesFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppPreferences()
        )

    val restrictedApps: StateFlow<List<RestrictedAppEntry>> =
        container.securityRepository.restrictedAppsFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    val reinstallRules: StateFlow<List<ReinstallRule>> =
        container.securityRepository.reinstallRulesFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    val exclusions: StateFlow<List<ExclusionItem>> =
        container.securityRepository.exclusionsFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    private val _energyState = MutableStateFlow(EnergyUiState())
    val energyState: StateFlow<EnergyUiState> = _energyState.asStateFlow()

    private val _controlMessage = MutableStateFlow<String?>(null)
    val controlMessage: StateFlow<String?> = _controlMessage.asStateFlow()

    fun refreshEnergy(apps: List<InstalledAppInfo>? = null) {
        viewModelScope.launch {
            _energyState.update { it.copy(isLoading = true) }
            val doze = container.dozeManager.queryDozeStatus()
            val resolvedApps = apps ?: container.securityRepository.loadInstalledApps()
            val standby = container.appStandbyManager.loadStandbyEntries(resolvedApps)
            _energyState.update {
                it.copy(
                    isLoading = false,
                    dozeStatus = doze,
                    standbyEntries = standby
                )
            }
        }
    }

    fun forceIdle(mode: String? = null) {
        viewModelScope.launch {
            val ok = container.dozeManager.forceIdle(mode)
            _energyState.update {
                it.copy(
                    statusMessage = if (ok) "Doze forced idle requested and verified." else "Doze force-idle failed or blocked."
                )
            }
            refreshEnergy()
        }
    }

    fun unforceIdle() {
        viewModelScope.launch {
            val ok = container.dozeManager.unforceIdle()
            _energyState.update {
                it.copy(
                    statusMessage = if (ok) "Exited forced Doze idle state." else "Doze unforce failed or blocked."
                )
            }
            refreshEnergy()
        }
    }

    fun toggleDozeWhitelist(packageName: String, add: Boolean) {
        viewModelScope.launch {
            val ok = container.dozeManager.setWhitelisted(packageName, add)
            _energyState.update {
                it.copy(
                    statusMessage = if (ok) {
                        if (add) "Added $packageName to Doze whitelist" else "Removed $packageName from Doze whitelist"
                    } else {
                        "Unable to update Doze whitelist for $packageName"
                    }
                )
            }
            refreshEnergy()
        }
    }

    fun setStandbyBucket(packageName: String, userId: Int, bucket: StandbyBucket, isProtected: Boolean) {
        viewModelScope.launch {
            val ok = container.appStandbyManager.setStandbyBucket(packageName, userId, bucket, isProtected)
            _energyState.update {
                it.copy(
                    statusMessage = if (ok) {
                        "$packageName standby bucket set to ${bucket.name}"
                    } else {
                        "Could not change standby bucket for $packageName"
                    }
                )
            }
            refreshEnergy()
        }
    }

    fun restrictApp(
        app: InstalledAppInfo,
        mode: AppControlMode,
        rememberOnReinstall: Boolean
    ) {
        viewModelScope.launch {
            val ok = container.appLifecycleController.restrictApp(
                packageName = app.packageName,
                userId = app.userId,
                appLabel = app.appLabel,
                mode = mode,
                rememberOnReinstall = rememberOnReinstall
            )
            _controlMessage.value = if (ok) {
                "${app.appLabel} restricted (${mode.name})."
            } else {
                "Operation blocked or failed for ${app.appLabel}. Check History for real exit details."
            }
        }
    }

    fun changeRestrictedMode(entry: RestrictedAppEntry, newMode: AppControlMode) {
        viewModelScope.launch {
            val ok = container.appLifecycleController.restrictApp(
                packageName = entry.packageName,
                userId = entry.userId,
                appLabel = entry.appLabel,
                mode = newMode,
                rememberOnReinstall = entry.rememberOnReinstall
            )
            _controlMessage.value = if (ok) {
                "Updated ${entry.appLabel} to ${newMode.name}."
            } else {
                "Could not update ${entry.appLabel}."
            }
        }
    }

    fun restoreAndRemove(packageName: String) {
        viewModelScope.launch {
            val ok = container.appLifecycleController.restoreAndRemove(packageName)
            _controlMessage.value = if (ok) {
                "Restored original states for $packageName."
            } else {
                "Failed to restore $packageName; check Shizuku connection and History."
            }
        }
    }

    fun temporarilyWake(packageName: String, durationSeconds: Int? = null) {
        viewModelScope.launch {
            val durationMs = (durationSeconds ?: preferences.value.temporaryBypassDurationSeconds) * 1000L
            val ok = container.appLifecycleController.temporarilyWakeApp(packageName, durationMs)
            _controlMessage.value = if (ok) {
                "Temporarily restored $packageName for ${durationMs / 1000}s without deleting its rule."
            } else {
                "Temporary wake failed for $packageName."
            }
        }
    }

    fun restoreAllFrozen() {
        viewModelScope.launch {
            val count = container.appLifecycleController.restoreAllFrozen()
            _controlMessage.value = "Temporarily restored $count frozen apps."
        }
    }

    fun toggleRememberForApp(packageName: String, remember: Boolean) {
        viewModelScope.launch {
            container.appLifecycleController.updateRememberOnReinstall(packageName, remember)
        }
    }

    fun deleteReinstallRule(packageName: String) {
        viewModelScope.launch {
            container.securityRepository.deleteReinstallRule(packageName)
        }
    }

    fun addUserExclusion(packageName: String, reason: String) {
        viewModelScope.launch {
            container.securityRepository.addUserExclusion(packageName, reason)
            _controlMessage.value = "Added $packageName to exclusions."
        }
    }

    fun removeUserExclusion(packageName: String) {
        viewModelScope.launch {
            container.securityRepository.removeUserExclusion(packageName)
        }
    }

    fun setAutoRestrictEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.setAutoRestrictEnabled(enabled)
            container.foregroundAppWatcher.syncPeriodicMonitor(enabled)
        }
    }

    fun setAutoRestrictDelaySeconds(seconds: Int) {
        viewModelScope.launch {
            container.preferencesStore.setAutoRestrictDelaySeconds(seconds)
        }
    }

    fun setAutoFreezeEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.setAutoFreezeEnabled(enabled)
            com.example.engine.appcontrol.AutoFreezeWorker.syncPeriodicWorker(context, enabled)
        }
    }

    fun setTemporaryBypassDurationSeconds(seconds: Int) {
        viewModelScope.launch {
            container.preferencesStore.setTemporaryBypassDurationSeconds(seconds)
        }
    }

    fun setRememberRulesOnReinstall(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.setRememberRulesOnReinstall(enabled)
        }
    }

    fun setFloatingMenuEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !Settings.canDrawOverlays(context)) {
                _controlMessage.value = "Overlay permission required before enabling floating menu."
                return@launch
            }
            container.preferencesStore.setFloatingMenuEnabled(enabled)
            if (enabled) {
                FloatingMenuService.start(context)
            } else {
                FloatingMenuService.stop(context)
            }
        }
    }

    fun setFloatingMenuDelaySeconds(seconds: Int) {
        viewModelScope.launch {
            container.preferencesStore.setFloatingMenuRestoreDelaySeconds(seconds)
        }
    }

    fun setDozeOnScreenOff(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.setDozeOnScreenOffEnabled(enabled)
        }
    }

    fun setDozeScreenOffDelay(seconds: Int) {
        viewModelScope.launch {
            container.preferencesStore.setDozeScreenOffDelaySeconds(seconds)
        }
    }

    fun setDozeUnforceOnUnlock(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.setDozeUnforceOnUnlock(enabled)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            container.preferencesStore.setThemeMode(mode)
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.setDynamicColorEnabled(enabled)
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            container.securityRepository.clearOperationLogs()
        }
    }

    fun hasUsageStatsAccess(): Boolean = container.storageOptimizationEngine.hasUsageStatsPermission()

    fun clearMessages() {
        _controlMessage.value = null
        _energyState.update { it.copy(statusMessage = null) }
    }
}
