package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.CapabilityStatus
import com.example.core.model.ExecutionMode
import com.example.core.model.OperationOutcome
import com.example.core.model.ShizukuConnectionState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.GreenSuccess
import com.example.ui.theme.RedAlert
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ShizukuStatusBanner(
    state: ShizukuConnectionState,
    onAuthorize: () -> Unit,
    onReconnect: () -> Unit,
    onOpenShizuku: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        state.isReady -> MaterialTheme.colorScheme.primaryContainer
        state.isBinderAlive -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        state.isReady -> MaterialTheme.colorScheme.onPrimaryContainer
        state.isBinderAlive -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("shizuku_status_card")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = when {
                        state.isReady -> Icons.Filled.CheckCircle
                        state.isBinderAlive -> Icons.Filled.Warning
                        else -> Icons.Filled.Security
                    },
                    contentDescription = stringResource(R.string.shizuku_status_title),
                    modifier = Modifier.size(28.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.shizuku_status_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    val statusLabel = when {
                        !state.isShizukuInstalled -> stringResource(R.string.shizuku_not_installed)
                        !state.isBinderAlive -> stringResource(R.string.shizuku_service_stopped)
                        !state.isPermissionGranted -> stringResource(R.string.shizuku_permission_needed)
                        !state.isUserServiceBound -> stringResource(R.string.shizuku_binding)
                        state.executionMode == ExecutionMode.ROOT -> stringResource(R.string.shizuku_connected_root)
                        state.executionMode == ExecutionMode.ADB_SHELL -> stringResource(R.string.shizuku_connected_adb)
                        else -> "Connected (UID ${state.uid})"
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (state.isReady) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "v${state.shizukuVersion} • UID ${state.uid} • SELinux: ${state.seLinuxContext}",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = state.lastError ?: stringResource(R.string.shizuku_no_shizuku_mode),
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.isBinderAlive && !state.isPermissionGranted) {
                    Button(
                        onClick = onAuthorize,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("shizuku_authorize_button")
                    ) {
                        Text(stringResource(R.string.shizuku_authorize))
                    }
                }
                if (state.isShizukuInstalled) {
                    OutlinedButton(
                        onClick = onReconnect,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("shizuku_reconnect_button")
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.shizuku_reconnect))
                    }
                    if (!state.isBinderAlive) {
                        OutlinedButton(
                            onClick = onOpenShizuku,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("shizuku_open_app_button")
                        ) {
                            Text(stringResource(R.string.shizuku_open_app))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CapabilityBadge(status: CapabilityStatus, modifier: Modifier = Modifier) {
    val (label, color) = when (status) {
        CapabilityStatus.AVAILABLE -> stringResource(R.string.cap_available) to GreenSuccess
        CapabilityStatus.OEM_LIMITED -> stringResource(R.string.cap_oem_limited) to AmberWarning
        CapabilityStatus.ANDROID_BLOCKED -> stringResource(R.string.cap_android_blocked) to RedAlert
        CapabilityStatus.SHIZUKU_REQUIRED -> stringResource(R.string.cap_shizuku_required) to MaterialTheme.colorScheme.outline
    }
    Surface(
        color = color.copy(alpha = 0.14f),
        contentColor = color,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun OutcomeBadge(outcome: OperationOutcome, modifier: Modifier = Modifier) {
    val (label, color) = when (outcome) {
        OperationOutcome.SUCCESS -> stringResource(R.string.outcome_success) to GreenSuccess
        OperationOutcome.PARTIAL -> stringResource(R.string.outcome_partial) to AmberWarning
        OperationOutcome.BLOCKED -> stringResource(R.string.outcome_blocked) to AmberWarning
        OperationOutcome.UNSUPPORTED -> stringResource(R.string.outcome_unsupported) to MaterialTheme.colorScheme.outline
        OperationOutcome.CANCELLED -> stringResource(R.string.outcome_cancelled) to MaterialTheme.colorScheme.outline
        OperationOutcome.SYSTEM_ERROR -> stringResource(R.string.outcome_system_error) to RedAlert
    }
    Surface(
        color = color.copy(alpha = 0.15f),
        contentColor = color,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun SectionCard(
    title: String,
    icon: ImageVector? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    ElevatedCard(
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(text = title, style = MaterialTheme.typography.titleLarge)
            }
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
fun MetricChip(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
fun EmptyStateCard(title: String, description: String, icon: ImageVector = Icons.Filled.Info) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

fun formatTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "—"
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    return sdf.format(Date(epochMs))
}
