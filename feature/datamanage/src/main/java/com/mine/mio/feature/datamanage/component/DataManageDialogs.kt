package com.mine.mio.feature.datamanage.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.feature.datamanage.DataManageOperation
import com.mine.mio.feature.datamanage.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ExportConfirmDialog(
    estimateBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.datamanage_export_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                Text(stringResource(R.string.datamanage_export_confirm_message, formatBytes(estimateBytes)))
                Text(
                    text = stringResource(R.string.datamanage_api_key_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.datamanage_export_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.datamanage_cancel)) }
        },
    )
}

@Composable
fun ImportPreviewDialog(
    inspection: DataBackupInspection,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val manifest = inspection.manifest
    val size = manifest.sections.sumOf { it.bytes }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.datamanage_import_preview_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(
                    stringResource(
                        R.string.datamanage_import_preview_message,
                        formatDate(manifest.exportedAt),
                        manifest.device.ifBlank { "-" },
                        formatBytes(size),
                    ),
                )
                Text(
                    text = stringResource(R.string.datamanage_import_red),
                    color = MaterialTheme.textColors.danger,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.datamanage_confirm), color = MaterialTheme.textColors.danger) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.datamanage_cancel)) }
        },
    )
}

@Composable
fun ProgressDialog(
    operation: DataManageOperation,
    progress: DataBackupProgress?,
    canCancel: Boolean,
    onCancel: () -> Unit,
) {
    val label = when (progress) {
        null, DataBackupProgress.Preparing -> stringResource(R.string.datamanage_progress_preparing)
        DataBackupProgress.Freezing -> stringResource(R.string.datamanage_progress_freezing)
        is DataBackupProgress.Snapshot -> stringResource(R.string.datamanage_progress_snapshot, progress.section)
        is DataBackupProgress.Packing -> stringResource(R.string.datamanage_progress_packing)
    }
    AlertDialog(
        onDismissRequest = {},
        title = {
            Text(
                stringResource(
                    if (operation == DataManageOperation.Import) R.string.datamanage_progress_import
                    else R.string.datamanage_progress_export,
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                Text(label)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.datamanage_maintenance_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            if (canCancel) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.datamanage_cancel)) }
            }
        },
    )
}

@Composable
fun RestartDialog(
    message: String?,
    canRestartLocalApp: Boolean = true,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.datamanage_restart_title)) },
        text = { Text(message ?: stringResource(R.string.datamanage_restart_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(if (canRestartLocalApp) stringResource(R.string.datamanage_restart_action) else stringResource(R.string.datamanage_confirm))
            }
        },
    )
}

fun formatBytes(bytes: Long): String = com.mine.mio.core.designsystem.format.formatByteSize(bytes)

private val backupDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

fun formatDate(timestamp: Long): String {
    if (timestamp <= 0) return "-"
    return backupDateFormatter.format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))
}