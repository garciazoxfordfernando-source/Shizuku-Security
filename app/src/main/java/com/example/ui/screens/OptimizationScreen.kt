package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.ArtCompileState
import com.example.core.model.ArtOptimizationProgress
import com.example.core.model.CapabilityId
import com.example.core.model.CapabilityInfo
import com.example.core.model.OptimizationMode
import com.example.core.model.SafeCleanupCandidate
import com.example.core.model.ShizukuConnectionState
import com.example.ui.components.CapabilityBadge
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionCard
import com.example.ui.components.formatBytes
import com.example.ui.viewmodel.OptimizationUiState

@Composable
fun OptimizationScreen(
    uiState: OptimizationUiState,
    progress: ArtOptimizationProgress,
    shizukuState: ShizukuConnectionState,
    capabilities: Map<CapabilityId, CapabilityInfo>,
    onRefresh: () -> Unit,
    onSelectMode: (OptimizationMode) -> Unit,
    onReoptimize: () -> Unit,
    onOptimizeSingle: (String, OptimizationMode) -> Unit,
    onTrimCaches: () -> Unit,
    onArtCleanup: () -> Unit,
    onDeleteCandidate: (SafeCleanupCandidate) -> Unit
) {
    val context = LocalContext.current
    val artCap = capabilities[CapabilityId.ART_OPTIMIZATION]
    val cleanupCap = capabilities[CapabilityId.ART_CLEANUP]

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("optimization_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.nav_optimize), style = MaterialTheme.typography.headlineMedium)
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_refresh))
                }
            }
        }

        uiState.statusMessage?.let { msg ->
            item {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // ART Reoptimization Section
        item {
            SectionCard(
                title = "ART Runtime Optimization",
                icon = Icons.Filled.Bolt,
                subtitle = "Inspects dexopt filters and recompiles only outdated or unoptimized apps."
            ) {
                if (artCap != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CapabilityBadge(artCap.status)
                        Text(artCap.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Individual modes with clear consequences
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptimizationMode.entries.forEach { mode ->
                        val selected = uiState.selectedMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectMode(mode) },
                            label = {
                                val title = when (mode) {
                                    OptimizationMode.SPEED_PROFILE -> stringResource(R.string.opt_mode_speed_profile)
                                    OptimizationMode.SPEED -> stringResource(R.string.opt_mode_speed)
                                    OptimizationMode.STORAGE_SAVER -> stringResource(R.string.opt_mode_storage_saver)
                                    OptimizationMode.CACHE_CLEANUP -> stringResource(R.string.opt_mode_cache_cleanup)
                                    OptimizationMode.COMBINED_MAINTENANCE -> stringResource(R.string.opt_mode_combined)
                                }
                                Text(title)
                            },
                            modifier = Modifier.testTag("opt_mode_${mode.name}")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = uiState.selectedMode.tradeOffSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onReoptimize,
                    enabled = shizukuState.isReady && !progress.isRunning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("reoptimize_apps_button")
                ) {
                    Icon(Icons.Filled.Bolt, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.opt_reoptimize_btn))
                }

                if (progress.isRunning) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val ratio = if (progress.totalCount > 0) {
                        progress.currentIndex.toFloat() / progress.totalCount.toFloat()
                    } else 0f
                    LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Processing ${progress.currentIndex}/${progress.totalCount}: ${progress.currentLabel ?: progress.currentPackage.orEmpty()}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                uiState.lastReport?.let { report ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Last Report: ${report.succeededCount} OK, ${report.failedCount} failed, ${report.skippedCount} skipped • Free delta: ${formatBytes(report.spaceAfterBytes - report.spaceBeforeBytes)}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    report.details.take(8).forEach { line ->
                        Text("• $line", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Independent Storage Section
        item {
            val storage = uiState.storageSummary
            SectionCard(
                title = stringResource(R.string.opt_storage_section),
                icon = Icons.Filled.Storage,
                subtitle = "Native StorageStatsManager, pm trim-caches, and pm art cleanup. Never deletes personal photos, videos, documents, or app data."
            ) {
                if (storage != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricChip("Total", formatBytes(storage.totalBytes), Modifier.weight(1f))
                        MetricChip("Used", formatBytes(storage.usedBytes), Modifier.weight(1f))
                        MetricChip("Free", formatBytes(storage.freeBytes), Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    if (!storage.usageStatsGranted) {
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
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onTrimCaches,
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("trim_caches_button")
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.opt_trim_caches))
                    }

                    OutlinedButton(
                        onClick = onArtCleanup,
                        enabled = shizukuState.isReady,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("art_cleanup_button")
                    ) {
                        Text(stringResource(R.string.opt_art_cleanup))
                    }
                }
                if (cleanupCap != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CapabilityBadge(cleanupCap.status)
                        Text(cleanupCap.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }

                uiState.lastStorageResult?.let { res ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "${res.message} (Before: ${formatBytes(res.spaceBeforeBytes)} -> After: ${formatBytes(res.spaceAfterBytes)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // Cleanup candidates & App storage breakdown
        val candidates = uiState.storageSummary?.cleanupCandidates ?: emptyList()
        if (candidates.isNotEmpty()) {
            item {
                Text("Inspectable Caches & Safe Temp Items", style = MaterialTheme.typography.titleLarge)
            }
            items(candidates.take(15), key = { it.id }) { candidate ->
                SectionCard(
                    title = candidate.label,
                    subtitle = "${candidate.category.name} • ${formatBytes(candidate.sizeBytes)}"
                ) {
                    if (candidate.canDeleteDirectly) {
                        OutlinedButton(
                            onClick = { onDeleteCandidate(candidate) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove Safe Item")
                        }
                    } else {
                        Text(
                            "System-managed app cache. Use Trim System Caches above (never pm clear).",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        val appStorage = uiState.storageSummary?.appEntries ?: emptyList()
        if (appStorage.isNotEmpty()) {
            item {
                Text("Per-App Storage Breakdown", style = MaterialTheme.typography.titleLarge)
            }
            items(appStorage.take(20), key = { it.packageName }) { entry ->
                SectionCard(
                    title = entry.appLabel,
                    subtitle = entry.packageName
                ) {
                    Text(
                        "App: ${formatBytes(entry.appBytes)} • Data: ${formatBytes(entry.dataBytes)} • Cache: ${formatBytes(entry.cacheBytes)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // Per-app ART filter status
        item {
            val needCount = uiState.artStatuses.count { it.needsReoptimization }
            Text(
                "ART Compilation Status ($needCount needing maintenance)",
                style = MaterialTheme.typography.titleLarge
            )
        }
        if (uiState.artStatuses.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "No ART status inspected yet",
                    description = "Refresh to inspect installed packages and their current dexopt filters."
                )
            }
        } else {
            items(uiState.artStatuses.take(40), key = { it.packageName }) { app ->
                SectionCard(
                    title = app.appLabel,
                    subtitle = "${app.packageName} • Filter: ${app.currentFilter} (${app.compileReason})"
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val stateLabel = when (app.state) {
                            ArtCompileState.OPTIMIZED_PROFILE -> "Profile Optimized"
                            ArtCompileState.OPTIMIZED_FULL -> "Full AOT"
                            ArtCompileState.NEEDS_MAINTENANCE -> "Needs Maintenance"
                            ArtCompileState.UNKNOWN -> "Uninspected"
                        }
                        Text(stateLabel, style = MaterialTheme.typography.labelLarge)
                        if (shizukuState.isReady) {
                            OutlinedButton(
                                onClick = { onOptimizeSingle(app.packageName, uiState.selectedMode) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Compile (${uiState.selectedMode.compilerFilter ?: "trim"})")
                            }
                        }
                    }
                }
            }
        }
    }
}
