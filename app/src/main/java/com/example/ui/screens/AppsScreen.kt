package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.core.model.AppControlMode
import com.example.core.model.InstalledAppInfo
import com.example.core.model.OptimizationMode
import com.example.core.model.RestrictedAppEntry
import com.example.core.model.ShizukuConnectionState
import com.example.engine.appcontrol.AppProtectionTier
import com.example.engine.appcontrol.PermissionProtectionAssessment
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.ProtectedPermissionDialog
import com.example.ui.components.SectionCard
import com.example.ui.components.SystemAppFreezeWarningDialog

private enum class AppFilter {
    ALL,
    USER,
    SYSTEM,
    EXTERNAL,
    RESTRICTED,
    PROTECTED
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppsScreen(
    installedApps: List<InstalledAppInfo>,
    restrictedApps: List<RestrictedAppEntry>,
    shizukuState: ShizukuConnectionState,
    rememberRulesGlobal: Boolean,
    evaluatePermission: (String, String) -> PermissionProtectionAssessment,
    onRestrictApp: (InstalledAppInfo, AppControlMode, Boolean) -> Unit,
    onRestoreApp: (String) -> Unit,
    onCompileApp: (String, OptimizationMode) -> Unit,
    onAddExclusion: (String, String) -> Unit,
    onAddDozeWhitelist: (String) -> Unit,
    onRevokePermission: (String, String, Int) -> Unit
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.USER) }
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var confirmUninstallApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var pendingSystemWarning by remember { mutableStateOf<Pair<InstalledAppInfo, AppControlMode>?>(null) }
    var selectedProtectedPerm by remember { mutableStateOf<Pair<InstalledAppInfo, PermissionProtectionAssessment>?>(null) }

    val restrictedMap = remember(restrictedApps) {
        restrictedApps.associateBy { it.packageName }
    }

    val filtered = remember(installedApps, restrictedMap, query, filter) {
        installedApps.filter { app ->
            val matchesQuery = query.isBlank() ||
                app.appLabel.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.USER -> !app.isSystemApp
                AppFilter.SYSTEM -> app.isSystemApp
                AppFilter.EXTERNAL -> app.isExternalInstaller
                AppFilter.RESTRICTED -> app.packageName in restrictedMap
                AppFilter.PROTECTED -> app.isCriticalProtected
            }
            matchesQuery && matchesFilter
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("apps_screen")
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(stringResource(R.string.nav_apps), style = MaterialTheme.typography.headlineMedium)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.action_search_apps)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("apps_search_field")
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AppFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.name) },
                        modifier = Modifier.testTag("apps_filter_${f.name}")
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (filtered.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "No matching packages",
                        description = "Adjust your search query or filter chip."
                    )
                }
            } else {
                items(filtered, key = { it.packageName }) { app ->
                    val restricted = restrictedMap[app.packageName]
                    SectionCard(
                        title = app.appLabel,
                        icon = if (app.isCriticalProtected) Icons.Filled.Shield else if (restricted != null) Icons.Filled.Lock else Icons.Filled.Apps,
                        subtitle = "${app.packageName} • v${app.versionName} (u${app.userId})",
                        modifier = Modifier
                            .clickable { selectedApp = app }
                            .testTag("app_card_${app.packageName}")
                    ) {
                        val stateTags = buildList {
                            when (app.protectionTier) {
                                AppProtectionTier.CRITICAL_COMPONENT -> add(stringResource(R.string.tier_critical_component))
                                AppProtectionTier.SYSTEM_APP -> add(stringResource(R.string.tier_system_app))
                                AppProtectionTier.THIRD_PARTY -> add("User")
                            }
                            if (app.isExternalInstaller) add("External")
                            if (!app.isEnabled) add("Disabled")
                            if (app.isSuspended) add("Suspended")
                            if (restricted != null) add("Rule: ${restricted.mode.name}")
                        }
                        Text(
                            text = stateTags.joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (app.isCriticalProtected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }

    selectedApp?.let { app ->
        val restricted = restrictedMap[app.packageName]
        val isTier2Critical = app.protectionTier == AppProtectionTier.CRITICAL_COMPONENT ||
            app.isCriticalProtected ||
            !app.canDetermineProtectionSafely
        val isTier1System = app.protectionTier == AppProtectionTier.SYSTEM_APP && !isTier2Critical

        ModalBottomSheet(onDismissRequest = { selectedApp = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(app.appLabel, style = MaterialTheme.typography.headlineSmall)
                Text("${app.packageName} (User ${app.userId})", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Installer: ${app.installerPackage ?: "System/Unknown"} • Sensitive perms: ${app.grantedSensitivePermissions.size}",
                    style = MaterialTheme.typography.bodyMedium
                )

                if (isTier2Critical) {
                    Text(
                        text = "${stringResource(R.string.tier_critical_component)} (${app.protectionReason ?: "Essential component"}). Sleep, Suspend, and Disable are permanently blocked.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("app_tier2_blocked_notice")
                    )
                } else {
                    if (isTier1System) {
                        Text(
                            text = stringResource(R.string.tier_system_app),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onRestrictApp(app, AppControlMode.SLEEP, rememberRulesGlobal)
                                selectedApp = null
                            },
                            enabled = shizukuState.isReady,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("app_sleep_button")
                        ) {
                            Text(stringResource(R.string.mode_sleep))
                        }
                        Button(
                            onClick = {
                                if (app.isSystemApp) {
                                    pendingSystemWarning = app to AppControlMode.FREEZE_SUSPEND
                                    selectedApp = null
                                } else {
                                    onRestrictApp(app, AppControlMode.FREEZE_SUSPEND, rememberRulesGlobal)
                                    selectedApp = null
                                }
                            },
                            enabled = shizukuState.isReady,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("app_suspend_button")
                        ) {
                            Text("Suspend")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (app.isSystemApp) {
                                    pendingSystemWarning = app to AppControlMode.FREEZE_DISABLE
                                    selectedApp = null
                                } else {
                                    onRestrictApp(app, AppControlMode.FREEZE_DISABLE, rememberRulesGlobal)
                                    selectedApp = null
                                }
                            },
                            enabled = shizukuState.isReady,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("app_disable_button")
                        ) {
                            Text("Disable")
                        }
                        if (restricted != null) {
                            OutlinedButton(
                                onClick = {
                                    onRestoreApp(app.packageName)
                                    selectedApp = null
                                },
                                enabled = shizukuState.isReady,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Text(stringResource(R.string.action_restore))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onCompileApp(app.packageName, OptimizationMode.SPEED_PROFILE)
                            selectedApp = null
                        },
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) {
                        Text("ART speed-profile")
                    }
                    OutlinedButton(
                        onClick = {
                            onAddDozeWhitelist(app.packageName)
                            selectedApp = null
                        },
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) {
                        Text("Doze Whitelist")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onAddExclusion(app.packageName, "User manual exclusion")
                            selectedApp = null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.action_exclude))
                    }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", app.packageName, null)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(intent) }
                            selectedApp = null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.action_app_info))
                    }
                }

                if (!app.isSystemApp && !isTier2Critical) {
                    OutlinedButton(
                        onClick = {
                            confirmUninstallApp = app
                            selectedApp = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("app_uninstall_button")
                    ) {
                        Text(stringResource(R.string.action_uninstall))
                    }
                }

                if (app.grantedSensitivePermissions.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "Granted Sensitive Permissions (${app.grantedSensitivePermissions.size})",
                        style = MaterialTheme.typography.titleSmall
                    )
                    app.grantedSensitivePermissions.forEach { perm ->
                        val permAssessment = remember(app.packageName, perm) {
                            evaluatePermission(app.packageName, perm)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(perm.substringAfterLast('.'), style = MaterialTheme.typography.bodySmall)
                                if (permAssessment.isProtected || !permAssessment.isRevocableByAndroid) {
                                    Text(
                                        text = if (!permAssessment.isRevocableByAndroid) {
                                            stringResource(R.string.perm_android_fixed_badge, permAssessment.protectionLevelLabel)
                                        } else {
                                            stringResource(R.string.perm_protected_badge)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (permAssessment.isProtected || !permAssessment.isRevocableByAndroid) {
                                    TextButton(
                                        onClick = { selectedProtectedPerm = app to permAssessment },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Text(stringResource(R.string.perm_view_details))
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        onRevokePermission(app.packageName, perm, app.userId)
                                    },
                                    enabled = shizukuState.isReady && !permAssessment.isProtected && permAssessment.isRevocableByAndroid,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("sheet_revoke_${app.packageName}_$perm")
                                ) {
                                    Text("Revoke")
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    pendingSystemWarning?.let { (target, mode) ->
        val canProceed = target.protectionTier != AppProtectionTier.CRITICAL_COMPONENT &&
            target.canDetermineProtectionSafely
        SystemAppFreezeWarningDialog(
            appLabel = target.appLabel,
            packageName = target.packageName,
            canContinue = canProceed,
            onDismiss = { pendingSystemWarning = null },
            onConfirmContinue = {
                onRestrictApp(target, mode, rememberRulesGlobal)
                pendingSystemWarning = null
            }
        )
    }

    selectedProtectedPerm?.let { (app, assessment) ->
        ProtectedPermissionDialog(
            appLabel = app.appLabel,
            packageName = app.packageName,
            permissionName = assessment.permissionName,
            technicalReason = assessment.reason,
            onDismiss = { selectedProtectedPerm = null }
        )
    }

    confirmUninstallApp?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmUninstallApp = null },
            title = { Text(stringResource(R.string.action_uninstall_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.action_uninstall_confirm_msg,
                        target.appLabel,
                        target.packageName
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        @Suppress("DEPRECATION")
                        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${target.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                        confirmUninstallApp = null
                    }
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstallApp = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
