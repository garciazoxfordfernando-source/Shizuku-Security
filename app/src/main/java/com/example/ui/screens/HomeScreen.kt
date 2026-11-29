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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DozeStatusInfo
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OperationLogEntry
import com.example.core.model.RestrictedAppEntry
import com.example.core.model.ShizukuConnectionState
import com.example.core.model.UserProfileBoundary
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.MetricChip
import com.example.ui.components.OutcomeBadge
import com.example.ui.components.SectionCard
import com.example.ui.components.ShizukuStatusBanner
import com.example.ui.components.formatTimestamp
import com.example.ui.viewmodel.AuditUiState

@Composable
fun HomeScreen(
    shizukuState: ShizukuConnectionState,
    auditState: AuditUiState,
    installedApps: List<InstalledAppInfo>,
    profiles: List<UserProfileBoundary>,
    dozeStatus: DozeStatusInfo,
    restrictedApps: List<RestrictedAppEntry>,
    recentLogs: List<OperationLogEntry>,
    onAuthorizeShizuku: () -> Unit,
    onReconnectShizuku: () -> Unit,
    onOpenShizukuApp: () -> Unit,
    onNavigateToAudit: () -> Unit,
    onNavigateToOptimization: () -> Unit,
    onNavigateToSleepFreeze: () -> Unit,
    onNavigateToEnergy: () -> Unit,
    onNavigateToHistory: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ShizukuStatusBanner(
                state = shizukuState,
                onAuthorize = onAuthorizeShizuku,
                onReconnect = onReconnectShizuku,
                onOpenShizuku = onOpenShizukuApp
            )
        }

        item {
            val sys = auditState.systemStatus
            SectionCard(
                title = stringResource(R.string.home_security_summary),
                icon = Icons.Filled.Security,
                subtitle = stringResource(R.string.home_security_subtitle)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricChip(
                        label = stringResource(R.string.home_app_findings),
                        value = "${auditState.appFindings.size}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricChip(
                        label = stringResource(R.string.home_usb_adb),
                        value = if (sys?.usbDebuggingEnabled == true) "ON" else "OFF",
                        modifier = Modifier.weight(1f)
                    )
                    MetricChip(
                        label = stringResource(R.string.home_patch),
                        value = sys?.securityPatchLevel ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onNavigateToAudit,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("home_open_audit_button")
                ) {
                    Text(stringResource(R.string.nav_audit))
                }
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.home_device_summary),
                icon = Icons.Filled.Devices
            ) {
                Text(
                    text = "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Installed packages: ${installedApps.size} • Detected user profiles: ${profiles.size}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                profiles.forEach { profile ->
                    Text(
                        text = "• ${profile.label} — ${if (profile.canControlDirectly) "Controllable" else "Isolated boundary"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SectionCard(
                    title = stringResource(R.string.home_energy_summary),
                    icon = Icons.Filled.BatterySaver,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Deep: ${dozeStatus.deepState.name}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Light: ${dozeStatus.lightState.name}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onNavigateToEnergy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("home_open_energy_button")
                    ) {
                        Text(stringResource(R.string.nav_energy))
                    }
                }

                SectionCard(
                    title = stringResource(R.string.home_restricted_apps),
                    icon = Icons.Filled.Lock,
                    modifier = Modifier.weight(1f)
                ) {
                    val activeCount = restrictedApps.count { it.isCurrentlyRestricted }
                    Text(
                        text = "$activeCount active / ${restrictedApps.size} total",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onNavigateToSleepFreeze,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("home_open_control_button")
                    ) {
                        Text(stringResource(R.string.action_manage))
                    }
                }
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.home_art_card_title),
                icon = Icons.Filled.Bolt,
                subtitle = stringResource(R.string.home_art_card_subtitle)
            ) {
                Button(
                    onClick = onNavigateToOptimization,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("home_reoptimize_cta")
                ) {
                    Icon(Icons.Filled.Bolt, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.home_reoptimize_cta))
                }
            }
        }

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
                    Text(stringResource(R.string.home_recent_ops), style = MaterialTheme.typography.titleLarge)
                }
                OutlinedButton(
                    onClick = onNavigateToHistory,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("home_open_history_button")
                ) {
                    Text(stringResource(R.string.action_view_all))
                }
            }
        }

        if (recentLogs.isEmpty()) {
            item {
                EmptyStateCard(
                    title = stringResource(R.string.home_no_ops_title),
                    description = stringResource(R.string.home_no_ops_desc)
                )
            }
        } else {
            items(recentLogs.take(6), key = { it.id }) { log ->
                SectionCard(
                    title = log.operationType,
                    subtitle = log.packageName ?: "System-wide"
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutcomeBadge(log.outcome)
                        Text(
                            text = formatTimestamp(log.timestamp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${log.previousState} -> ${log.newState}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    log.errorMessage?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
