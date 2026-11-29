package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.CapabilityId
import com.example.core.model.CapabilityInfo
import com.example.core.model.ShizukuConnectionState
import com.example.core.model.StandbyBucket
import com.example.core.storage.AppPreferences
import com.example.ui.components.CapabilityBadge
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionCard
import com.example.ui.viewmodel.EnergyUiState

@Composable
fun EnergyScreen(
    energyState: EnergyUiState,
    preferences: AppPreferences,
    shizukuState: ShizukuConnectionState,
    capabilities: Map<CapabilityId, CapabilityInfo>,
    onRefresh: () -> Unit,
    onForceIdle: (String?) -> Unit,
    onUnforceIdle: () -> Unit,
    onToggleDozeWhitelist: (String, Boolean) -> Unit,
    onSetDozeOnScreenOff: (Boolean) -> Unit,
    onSetDozeScreenOffDelay: (Int) -> Unit,
    onSetDozeUnforceOnUnlock: (Boolean) -> Unit,
    onSetStandbyBucket: (String, Int, StandbyBucket, Boolean) -> Unit
) {
    val dozeCap = capabilities[CapabilityId.DOZE_CONTROL]
    val standbyCap = capabilities[CapabilityId.APP_STANDBY_BUCKET]
    val doze = energyState.dozeStatus

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("energy_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.nav_energy), style = MaterialTheme.typography.headlineMedium)
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_refresh))
                }
            }
        }

        energyState.statusMessage?.let { msg ->
            item {
                Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }

        // Doze System Card
        item {
            SectionCard(
                title = stringResource(R.string.energy_doze_title),
                icon = Icons.Filled.Bedtime,
                subtitle = doze.capabilityNote
            ) {
                if (dozeCap != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CapabilityBadge(dozeCap.status)
                        Text(dozeCap.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricChip("Deep Doze", doze.deepState.name, Modifier.weight(1f))
                    MetricChip("Light Doze", doze.lightState.name, Modifier.weight(1f))
                    MetricChip("Forced", if (doze.isForcedIdle) "YES" else "NO", Modifier.weight(1f))
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onForceIdle(null) },
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("doze_force_idle_button")
                    ) {
                        Text(stringResource(R.string.energy_force_idle))
                    }
                    OutlinedButton(
                        onClick = onUnforceIdle,
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("doze_unforce_button")
                    ) {
                        Text(stringResource(R.string.energy_unforce))
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.energy_screen_off_auto), style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Schedules delayed forced idle when screen turns off; cancels cleanly on wake.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = preferences.dozeOnScreenOffEnabled,
                        onCheckedChange = onSetDozeOnScreenOff,
                        modifier = Modifier.testTag("doze_screen_off_switch")
                    )
                }

                if (preferences.dozeOnScreenOffEnabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Screen-off delay: ${preferences.dozeScreenOffDelaySeconds}s", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = preferences.dozeScreenOffDelaySeconds.toFloat(),
                        onValueChange = { onSetDozeScreenOffDelay(it.toInt()) },
                        valueRange = 5f..300f
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.energy_unlock_unforce), style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = preferences.dozeUnforceOnUnlock,
                            onCheckedChange = onSetDozeUnforceOnUnlock
                        )
                    }
                }
            }
        }

        // Doze Whitelist
        item {
            SectionCard(
                title = "${stringResource(R.string.energy_whitelist_title)} (${doze.whitelistedPackages.size})",
                icon = Icons.AutoMirrored.Filled.PlaylistAddCheck,
                subtitle = "Essential packages exempt from Doze background throttling."
            ) {
                if (doze.protectedWhitelistPackages.isNotEmpty()) {
                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                            .testTag("doze_protected_notice")
                    ) {
                        Text(
                            text = stringResource(R.string.doze_protected_warning),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (doze.whitelistedPackages.isEmpty()) {
                    Text(
                        "Connect Shizuku to view and manage dumpsys deviceidle whitelist.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    doze.whitelistedPackages.forEach { pkg ->
                        val protectedReason = doze.protectedWhitelistPackages[pkg]
                        val isProtectedPkg = protectedReason != null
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
                                    Text(pkg, style = MaterialTheme.typography.bodySmall)
                                    if (isProtectedPkg) {
                                        Text(
                                            text = "${stringResource(R.string.doze_protected_badge)} • $protectedReason",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = { onToggleDozeWhitelist(pkg, false) },
                                    enabled = shizukuState.isReady && !isProtectedPkg,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("doze_remove_$pkg")
                                ) {
                                    Text(stringResource(R.string.action_remove))
                                }
                            }
                        }
                    }
                }
            }
        }

        // App Standby Section
        item {
            SectionCard(
                title = stringResource(R.string.energy_standby_title),
                icon = Icons.Filled.BatteryChargingFull,
                subtitle = "Real am get/set-standby-bucket inspection with deterministic usage-based recommendations. Distinct from Android's native battery optimizer disable toggle."
            ) {
                if (standbyCap != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CapabilityBadge(standbyCap.status)
                        Text(standbyCap.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (energyState.standbyEntries.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "No App Standby entries loaded",
                    description = "Tap refresh to query installed app usage and standby buckets."
                )
            }
        } else {
            items(energyState.standbyEntries.take(35), key = { it.packageName }) { entry ->
                SectionCard(
                    title = entry.appLabel,
                    subtitle = "${entry.packageName} • Bucket: ${entry.currentBucket.name}${entry.isInactive?.let { " • Inactive: $it" } ?: ""}"
                ) {
                    entry.recommendationReason?.let { reason ->
                        Text(
                            text = "Deterministic recommendation: ${entry.recommendedBucket?.name} ($reason)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    if (entry.isProtected) {
                        Text(
                            text = "Protected critical app — standby restriction disabled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (shizukuState.isReady) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                StandbyBucket.ACTIVE,
                                StandbyBucket.WORKING_SET,
                                StandbyBucket.FREQUENT,
                                StandbyBucket.RARE,
                                StandbyBucket.RESTRICTED
                            ).forEach { bucket ->
                                FilterChip(
                                    selected = entry.currentBucket == bucket,
                                    onClick = { onSetStandbyBucket(entry.packageName, 0, bucket, entry.isProtected) },
                                    label = { Text(bucket.name.take(4)) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
