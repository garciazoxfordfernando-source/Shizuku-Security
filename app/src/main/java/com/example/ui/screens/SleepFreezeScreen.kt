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
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.core.model.ReinstallRule
import com.example.core.model.RestrictedAppEntry
import com.example.core.model.ShizukuConnectionState
import com.example.core.storage.AppPreferences
import com.example.engine.appcontrol.AppProtectionTier
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.SectionCard
import com.example.ui.components.SystemAppFreezeWarningDialog

@Composable
fun SleepFreezeScreen(
    restrictedApps: List<RestrictedAppEntry>,
    installedApps: List<InstalledAppInfo>,
    reinstallRules: List<ReinstallRule>,
    preferences: AppPreferences,
    shizukuState: ShizukuConnectionState,
    hasUsageAccess: Boolean,
    controlMessage: String?,
    onChangeMode: (RestrictedAppEntry, AppControlMode) -> Unit,
    onRestoreAndRemove: (String) -> Unit,
    onTemporaryWake: (String) -> Unit,
    onRestoreAllFrozen: () -> Unit,
    onToggleRememberForApp: (String, Boolean) -> Unit,
    onDeleteReinstallRule: (String) -> Unit,
    onSetAutoRestrictEnabled: (Boolean) -> Unit,
    onSetAutoRestrictDelay: (Int) -> Unit,
    onSetAutoFreezeEnabled: (Boolean) -> Unit,
    onSetTemporaryBypassDuration: (Int) -> Unit,
    onSetRememberRulesGlobal: (Boolean) -> Unit,
    onToggleFloatingMenu: (Boolean) -> Unit,
    onSetFloatingMenuDelay: (Int) -> Unit
) {
    val context = LocalContext.current
    val hasOverlayPermission = Settings.canDrawOverlays(context)
    val installedMap = remember(installedApps) { installedApps.associateBy { it.packageName } }
    var pendingSystemModeChange by remember { mutableStateOf<Pair<RestrictedAppEntry, AppControlMode>?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("sleep_freeze_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.nav_sleep_freeze), style = MaterialTheme.typography.headlineMedium)
                if (restrictedApps.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onRestoreAllFrozen,
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("restore_all_frozen_button")
                    ) {
                        Text(stringResource(R.string.floating_restore_all))
                    }
                }
            }
        }

        controlMessage?.let { msg ->
            item {
                Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }

        // Automation on Exit
        item {
            SectionCard(
                title = stringResource(R.string.auto_restrict_title),
                icon = Icons.Filled.AutoMode,
                subtitle = "Detects foreground app changes via UsageStatsManager with debounce and loop protection. Respects Android background limits."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.sleep_freeze_enable_exit), style = MaterialTheme.typography.titleSmall)
                    Switch(
                        checked = preferences.autoRestrictOnExitEnabled,
                        onCheckedChange = onSetAutoRestrictEnabled,
                        modifier = Modifier.testTag("auto_restrict_switch")
                    )
                }

                if (!hasUsageAccess) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.action_grant_usage))
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text("Delay after leaving app: ${preferences.autoRestrictDelaySeconds}s", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = preferences.autoRestrictDelaySeconds.toFloat(),
                    onValueChange = { onSetAutoRestrictDelay(it.toInt()) },
                    valueRange = 5f..300f
                )
            }
        }

        // Periodic Auto-Freeze (6h)
        item {
            SectionCard(
                title = stringResource(R.string.auto_freeze_title),
                icon = Icons.Filled.AutoMode,
                subtitle = stringResource(R.string.auto_freeze_subtitle)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.auto_freeze_enable_switch), style = MaterialTheme.typography.titleSmall)
                    Switch(
                        checked = preferences.autoFreezeEnabled,
                        onCheckedChange = onSetAutoFreezeEnabled,
                        modifier = Modifier.testTag("auto_freeze_switch")
                    )
                }
            }
        }

        // Manual Wake Grace Period
        item {
            SectionCard(
                title = stringResource(R.string.temporary_bypass_title),
                icon = Icons.Filled.Restore,
                subtitle = stringResource(R.string.temporary_bypass_subtitle)
            ) {
                Text(
                    text = "Current grace period: ${preferences.temporaryBypassDurationSeconds} seconds",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = preferences.temporaryBypassDurationSeconds.toFloat(),
                    onValueChange = { onSetTemporaryBypassDuration(it.toInt()) },
                    valueRange = 10f..600f,
                    modifier = Modifier.testTag("temporary_bypass_slider")
                )
            }
        }

        // Floating Menu Card
        item {
            SectionCard(
                title = stringResource(R.string.floating_menu_title),
                icon = Icons.Filled.Layers,
                subtitle = "Optional quick-access overlay to temporarily wake & launch restricted apps, then re-apply restriction after exit."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.sleep_freeze_enable_floating), style = MaterialTheme.typography.titleSmall)
                    Switch(
                        checked = preferences.floatingMenuEnabled && hasOverlayPermission,
                        onCheckedChange = { wantEnable ->
                            if (wantEnable && !hasOverlayPermission) {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(intent) }
                            } else {
                                onToggleFloatingMenu(wantEnable)
                            }
                        },
                        modifier = Modifier.testTag("floating_menu_switch")
                    )
                }
                if (!hasOverlayPermission) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.action_grant_overlay))
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Re-restrict delay after exit: ${preferences.floatingMenuRestoreDelaySeconds}s", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = preferences.floatingMenuRestoreDelaySeconds.toFloat(),
                    onValueChange = { onSetFloatingMenuDelay(it.toInt()) },
                    valueRange = 3f..120f
                )
            }
        }

        // Remember rules on reinstall
        item {
            SectionCard(
                title = stringResource(R.string.remember_reinstall_title),
                icon = Icons.Filled.Update,
                subtitle = "Preserves exact package-name rules across real uninstalls (distinct from updates) and reapplies safely on reinstall."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.sleep_freeze_enable_reinstall), style = MaterialTheme.typography.titleSmall)
                    Switch(
                        checked = preferences.rememberRulesOnReinstall,
                        onCheckedChange = onSetRememberRulesGlobal,
                        modifier = Modifier.testTag("remember_reinstall_switch")
                    )
                }

                if (reinstallRules.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Saved Reinstall Rules (${reinstallRules.size}):", style = MaterialTheme.typography.labelLarge)
                    reinstallRules.forEach { rule ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${rule.originalAppLabel} (${rule.packageName}) • ${rule.mode.name}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = { onDeleteReinstallRule(rule.packageName) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Delete")
                            }
                        }
                    }
                }
            }
        }

        // Restricted Apps List
        item {
            Text(
                "Restricted Applications (${restrictedApps.size})",
                style = MaterialTheme.typography.titleLarge
            )
        }

        if (restrictedApps.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "No apps restricted yet",
                    description = "Open the Apps tab to apply Sleep (background/standby/AppOps) or Freeze (Suspend vs Disable-User) to non-essential apps."
                )
            }
        } else {
            items(restrictedApps, key = { it.packageName }) { entry ->
                val now = System.currentTimeMillis()
                val isBypassActive = entry.temporaryBypassUntil > now
                val remainingSec = if (isBypassActive) (entry.temporaryBypassUntil - now) / 1000L else 0L
                val statusText = if (isBypassActive) {
                    "Awake (${remainingSec}s grace remaining)"
                } else if (entry.isCurrentlyRestricted) {
                    entry.currentFreezeState.name
                } else {
                    "Unrestricted"
                }
                SectionCard(
                    title = entry.appLabel,
                    icon = Icons.Filled.Lock,
                    subtitle = "${entry.packageName} • State: $statusText • Rule: ${entry.mode.name}"
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val appMeta = installedMap[entry.packageName]
                        val isSysApp = appMeta?.isSystemApp == true
                        AppControlMode.entries.forEach { mode ->
                            FilterChip(
                                selected = entry.mode == mode,
                                onClick = {
                                    if (isSysApp && (mode == AppControlMode.FREEZE_SUSPEND || mode == AppControlMode.FREEZE_DISABLE)) {
                                        pendingSystemModeChange = entry to mode
                                    } else {
                                        onChangeMode(entry, mode)
                                    }
                                },
                                enabled = shizukuState.isReady && appMeta?.protectionTier != AppProtectionTier.CRITICAL_COMPONENT,
                                label = {
                                    Text(
                                        when (mode) {
                                            AppControlMode.SLEEP -> "Sleep"
                                            AppControlMode.FREEZE_SUSPEND -> "Suspend"
                                            AppControlMode.FREEZE_DISABLE -> "Disable"
                                        }
                                    )
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Remember on reinstall", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = entry.rememberOnReinstall,
                            onCheckedChange = { onToggleRememberForApp(entry.packageName, it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onTemporaryWake(entry.packageName) },
                            enabled = shizukuState.isReady && entry.isCurrentlyRestricted,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.sleep_freeze_temp_wake))
                        }
                        Button(
                            onClick = { onRestoreAndRemove(entry.packageName) },
                            enabled = shizukuState.isReady,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.action_restore))
                        }
                    }
                }
            }
        }
    }

    pendingSystemModeChange?.let { (entry, mode) ->
        val appMeta = installedMap[entry.packageName]
        val canProceed = appMeta?.protectionTier != AppProtectionTier.CRITICAL_COMPONENT &&
            (appMeta?.canDetermineProtectionSafely != false)
        SystemAppFreezeWarningDialog(
            appLabel = entry.appLabel,
            packageName = entry.packageName,
            canContinue = canProceed,
            onDismiss = { pendingSystemModeChange = null },
            onConfirmContinue = {
                onChangeMode(entry, mode)
                pendingSystemModeChange = null
            }
        )
    }
}
