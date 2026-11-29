package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.PrivacyAppAccess
import com.example.core.model.ShizukuConnectionState
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.ProtectedPermissionDialog
import com.example.ui.components.SectionCard
import com.example.ui.components.formatBytes
import com.example.ui.viewmodel.AuditUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditScreen(
    auditState: AuditUiState,
    shizukuState: ShizukuConnectionState,
    onRefresh: () -> Unit,
    onApplyHardening: (String) -> Unit,
    onRevokePermission: (String, String, Int) -> Unit,
    onCaptureBaseline: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var inspectedProtectedAccess by remember { mutableStateOf<PrivacyAppAccess?>(null) }
    val context = LocalContext.current
    val tabs = listOf(
        stringResource(R.string.audit_tab_security),
        stringResource(R.string.audit_tab_privacy),
        stringResource(R.string.audit_tab_activity),
        stringResource(R.string.audit_tab_network),
        stringResource(R.string.audit_tab_integrity)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("audit_screen")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.nav_audit), style = MaterialTheme.typography.headlineMedium)
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("audit_refresh_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_refresh))
            }
        }

        PrimaryScrollableTabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title) },
                    modifier = Modifier.testTag("audit_tab_$idx")
                )
            }
        }

        auditState.statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    val sys = auditState.systemStatus
                    item {
                        SectionCard(
                            title = "System Configuration",
                            icon = Icons.Filled.AdminPanelSettings
                        ) {
                            if (sys != null) {
                                Text("Encryption: ${sys.encryptionStatusLabel}", style = MaterialTheme.typography.bodyMedium)
                                Text("Security Patch: ${sys.securityPatchLevel}", style = MaterialTheme.typography.bodyMedium)
                                Text("Secure Lockscreen: ${if (sys.isDeviceSecureLock) "Configured" else "Not configured"}", style = MaterialTheme.typography.bodyMedium)
                                Text("USB Debugging: ${if (sys.usbDebuggingEnabled) "Enabled" else "Disabled"}", style = MaterialTheme.typography.bodyMedium)
                                Text("Wireless Debugging: ${sys.wirelessDebuggingEnabled?.let { if (it) "Enabled" else "Disabled" } ?: "N/A"}", style = MaterialTheme.typography.bodyMedium)
                                Text("Accessibility Services: ${sys.enabledAccessibilityServices.size} • Device Admins: ${sys.activeDeviceAdmins.size}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    val allFindings = (sys?.findings ?: emptyList()) + auditState.appFindings
                    if (allFindings.isEmpty()) {
                        item {
                            EmptyStateCard(
                                title = "No notable configuration findings",
                                description = "Installed packages and observable system settings match standard baselines."
                            )
                        }
                    } else {
                        items(allFindings, key = { it.id }) { finding ->
                            SectionCard(
                                title = finding.title,
                                icon = Icons.Filled.Shield,
                                subtitle = "${finding.category} • ${finding.severity.name}"
                            ) {
                                Text(finding.description, style = MaterialTheme.typography.bodyMedium)
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (finding.canRemediateWithShizuku && finding.remediationActionId != null) {
                                        Button(
                                            onClick = { onApplyHardening(finding.remediationActionId) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Text("Harden")
                                        }
                                    }
                                    finding.settingsIntentAction?.let { action ->
                                        OutlinedButton(
                                            onClick = {
                                                val intent = Intent(action).apply {
                                                    if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS && finding.packageName != null) {
                                                        data = Uri.fromParts("package", finding.packageName, null)
                                                    }
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                                runCatching { context.startActivity(intent) }
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Text(stringResource(R.string.action_open_settings))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    items(auditState.privacyGroups, key = { it.categoryId }) { group ->
                        SectionCard(
                            title = "${group.title} (${group.apps.size})",
                            icon = Icons.Filled.PrivacyTip,
                            subtitle = if (shizukuState.isReady) {
                                "Revoke runtime permissions with Shizuku or open system app settings."
                            } else {
                                "Shizuku disconnected: open Android App Settings to modify permissions."
                            }
                        ) {
                            if (group.apps.isEmpty()) {
                                Text("No apps currently hold this permission.", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                group.apps.take(25).forEach { access ->
                                    val isBlocked = access.isProtectedCritical || !access.isRevocableByAndroid
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(access.appLabel, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "${access.permissionName.substringAfterLast('.')} • ${access.protectionLevelLabel}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (isBlocked) {
                                                    Text(
                                                        text = if (!access.isRevocableByAndroid) {
                                                            stringResource(R.string.perm_android_fixed_badge, access.protectionLevelLabel)
                                                        } else {
                                                            stringResource(R.string.perm_protected_badge)
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                OutlinedButton(
                                                    onClick = { onRevokePermission(access.packageName, access.permissionName, 0) },
                                                    enabled = shizukuState.isReady && !isBlocked,
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("revoke_btn_${access.packageName}_${access.permissionName}")
                                                ) {
                                                    Text("Revoke")
                                                }
                                                if (isBlocked) {
                                                    OutlinedButton(
                                                        onClick = { inspectedProtectedAccess = access },
                                                        modifier = Modifier
                                                            .minimumInteractiveComponentSize()
                                                            .testTag("perm_details_${access.packageName}_${access.permissionName}")
                                                    ) {
                                                        Text(stringResource(R.string.perm_view_details))
                                                    }
                                                } else {
                                                    OutlinedButton(
                                                        onClick = {
                                                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                                data = Uri.fromParts("package", access.packageName, null)
                                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                            }
                                                            runCatching { context.startActivity(intent) }
                                                        },
                                                        modifier = Modifier.minimumInteractiveComponentSize()
                                                    ) {
                                                        Text("Settings")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    val act = auditState.activitySnapshot
                    item {
                        SectionCard(
                            title = "Live RAM & Process Telemetry",
                            icon = Icons.Filled.Memory,
                            subtitle = act?.statusNote
                        ) {
                            if (act != null) {
                                Text(
                                    "Total RAM: ${act.totalRamMb} MB • Available: ${act.availableRamMb} MB",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                        }
                    }
                    if (act != null && act.topMemoryConsumers.isNotEmpty()) {
                        item {
                            SectionCard(title = "Top Memory Consumers (dumpsys meminfo)") {
                                act.topMemoryConsumers.forEach { proc ->
                                    Text(
                                        "• ${proc.processName} (PID ${proc.pid}): ${proc.detail}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                    if (act != null && act.topCpuConsumers.isNotEmpty()) {
                        item {
                            SectionCard(title = "Top CPU Consumers (dumpsys cpuinfo)") {
                                act.topCpuConsumers.forEach { proc ->
                                    Text(
                                        "• ${proc.processName}: ${proc.cpuPercent}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                    if (act != null && act.persistentServices.isNotEmpty()) {
                        item {
                            SectionCard(title = "Running Activity Services") {
                                act.persistentServices.forEach { svc ->
                                    Text("• $svc", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }

                3 -> {
                    val net = auditState.networkSnapshot
                    item {
                        SectionCard(
                            title = "Network & DNS State",
                            icon = Icons.Filled.NetworkCheck,
                            subtitle = net?.note
                        ) {
                            if (net != null) {
                                Text("Connection: ${if (net.hasActiveConnection) "Active (${net.transportSummary})" else "Offline"}", style = MaterialTheme.typography.bodyMedium)
                                Text("Interfaces: ${net.interfaces.joinToString().ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                                Text("DNS Servers: ${net.dnsServers.joinToString().ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                                Text("Private DNS: ${net.privateDnsMode} ${net.privateDnsHost?.let { "($it)" } ?: ""}", style = MaterialTheme.typography.bodySmall)
                                Text("Active VPN: ${if (net.isVpnActive) "Yes" else "No"}", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Boot Traffic: RX ${formatBytes(net.totalRxBytesSinceBoot)} / TX ${formatBytes(net.totalTxBytesSinceBoot)}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }

                4 -> {
                    item {
                        SectionCard(
                            title = "Observable Integrity Baseline",
                            icon = Icons.Filled.Fingerprint,
                            subtitle = "Tracks package versionCode, SHA-256 signing certificate digest, enabled state, installer, and granted sensitive permissions. Does not claim kernel-level verification."
                        ) {
                            Text(
                                "Baseline entries stored: ${auditState.baselineCount}",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = onCaptureBaseline,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("capture_baseline_button")
                            ) {
                                Text("Capture / Refresh Baseline")
                            }
                        }
                    }
                    if (auditState.integrityChanges.isEmpty()) {
                        item {
                            EmptyStateCard(
                                title = if (auditState.baselineCount == 0) "No baseline captured yet" else "No changes detected",
                                description = if (auditState.baselineCount == 0) {
                                    "Capture an initial baseline to detect future package, signature, installer, or permission changes."
                                } else {
                                    "All inspected packages match the stored baseline."
                                }
                            )
                        }
                    } else {
                        items(auditState.integrityChanges, key = { it.packageName }) { change ->
                            SectionCard(
                                title = change.appLabel,
                                subtitle = change.packageName
                            ) {
                                Text(change.changeSummary, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Sig: ${change.previousSignature ?: "none"} -> ${change.currentSignature}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (change.permissionDelta.isNotEmpty()) {
                                    Text(
                                        "New permissions: ${change.permissionDelta.joinToString { it.substringAfterLast('.') }}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    inspectedProtectedAccess?.let { access ->
        ProtectedPermissionDialog(
            appLabel = access.appLabel,
            packageName = access.packageName,
            permissionName = access.permissionName,
            technicalReason = access.protectionReason,
            onDismiss = { inspectedProtectedAccess = null }
        )
    }
}
