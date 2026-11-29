package com.example.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.core.model.CapabilityId
import com.example.core.model.CapabilityInfo
import com.example.core.model.ExclusionItem
import com.example.core.model.OperationLogEntry
import com.example.core.model.ShizukuConnectionState
import com.example.core.storage.AppPreferences
import com.example.core.storage.ThemeMode
import com.example.ui.components.CapabilityBadge
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.OutcomeBadge
import com.example.ui.components.SectionCard
import com.example.ui.components.formatTimestamp

@Composable
fun HistorySettingsScreen(
    logs: List<OperationLogEntry>,
    exclusions: List<ExclusionItem>,
    preferences: AppPreferences,
    shizukuState: ShizukuConnectionState,
    capabilities: Map<CapabilityId, CapabilityInfo>,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onRemoveExclusion: (String) -> Unit,
    onClearLogs: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("history_settings_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(stringResource(R.string.nav_history_settings), style = MaterialTheme.typography.headlineMedium)
        }

        // Appearance & Material You
        item {
            SectionCard(
                title = stringResource(R.string.settings_theme),
                icon = Icons.Filled.Palette
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = preferences.themeMode == mode,
                            onClick = { onSetThemeMode(mode) },
                            label = { Text(mode.name) },
                            modifier = Modifier.testTag("theme_mode_${mode.name}")
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.settings_dynamic_color), style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = preferences.dynamicColorEnabled,
                            onCheckedChange = onSetDynamicColor
                        )
                    }
                }
            }
        }

        // Exclusions
        item {
            SectionCard(
                title = "${stringResource(R.string.settings_exclusions)} (${exclusions.size})",
                icon = Icons.Filled.Shield,
                subtitle = "Core Android packages, active launcher, keyboard, accessibility services, device admins, and Shizuku are automatically protected."
            ) {
                if (exclusions.isEmpty()) {
                    Text("No manual user exclusions added yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    exclusions.forEach { ex ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ex.packageName, style = MaterialTheme.typography.bodySmall)
                                Text(ex.reason, style = MaterialTheme.typography.labelSmall)
                            }
                            if (!ex.isSystemProtected) {
                                OutlinedButton(
                                    onClick = { onRemoveExclusion(ex.packageName) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("Remove")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Technical Information & Capability Matrix
        item {
            SectionCard(
                title = stringResource(R.string.settings_tech_info),
                icon = Icons.Filled.Build
            ) {
                Text("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall)
                Text("Package: ${BuildConfig.APPLICATION_ID}", style = MaterialTheme.typography.bodySmall)
                Text("Android SDK: ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})", style = MaterialTheme.typography.bodySmall)
                Text("Shizuku Execution: ${shizukuState.executionMode.name} (UID ${shizukuState.uid})", style = MaterialTheme.typography.bodySmall)
                Text("SELinux Context: ${shizukuState.seLinuxContext}", style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(10.dp))
                Text("Probed Capabilities:", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                capabilities.values.forEach { cap ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(cap.title, style = MaterialTheme.typography.bodyMedium)
                            Text(cap.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        CapabilityBadge(cap.status)
                    }
                }
            }
        }

        // Operation History Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("${stringResource(R.string.history_title)} (${logs.size})", style = MaterialTheme.typography.titleLarge)
                }
                if (logs.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearLogs,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                        Text(stringResource(R.string.action_clear))
                    }
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "History is empty",
                    description = "All verified system and app operations will appear here with exit codes and real error details."
                )
            }
        } else {
            items(logs, key = { it.id }) { log ->
                SectionCard(
                    title = log.operationType,
                    subtitle = "${log.packageName ?: "System"} • ${formatTimestamp(log.timestamp)}"
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutcomeBadge(log.outcome)
                        Text(
                            text = "Exit: ${log.exitCode ?: "—"} • ${log.executionMode.name}",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("${log.previousState} -> ${log.newState}", style = MaterialTheme.typography.bodySmall)
                    Text("Capability: ${log.capabilityUsed}", style = MaterialTheme.typography.labelSmall)
                    log.errorMessage?.let { err ->
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(err, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
