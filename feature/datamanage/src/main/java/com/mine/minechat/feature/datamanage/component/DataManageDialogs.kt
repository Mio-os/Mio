package com.mine.minechat.feature.datamanage.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.DataBackupInspection
import com.mine.minechat.core.model.DataBackupProgress
import com.mine.minechat.feature.datamanage.DataManageOperation
import com.mine.minechat.feature.datamanage.R
import androidx.compose.ui.res.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ExportConfirmDialog(
    estimateBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var encrypt by rememberSaveable { mutableStateOf(true) }
    var passphrase by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.datamanage_export_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.datamanage_export_confirm_message, formatBytes(estimateBytes)))
                RowSwitch(
                    checked = encrypt,
                    onCheckedChange = { encrypt = it },
                    label = stringResource(R.string.datamanage_encrypt),
                )
                if (encrypt) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(stringResource(R.string.datamanage_passphrase)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = repeat,
                        onValueChange = { repeat = it },
                        label = { Text(stringResource(R.string.datamanage_passphrase_repeat)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.datamanage_passphrase_lost),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.secondary,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.datamanage_plain_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.danger,
                    )
                }
                error?.let {
                    Text(text = it, color = MaterialTheme.textColors.danger, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when {
                        !encrypt -> onConfirm(null)
                        passphrase.isBlank() -> error = "口令不能为空"
                        passphrase != repeat -> error = "两次输入的口令不一致"
                        else -> onConfirm(passphrase)
                    }
                },
            ) { Text(stringResource(R.string.datamanage_export_action)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.datamanage_cancel)) }
        },
    )
}

@Composable
fun ImportPassphraseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    errorMessage: String? = null,
) {
    var passphrase by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    val error = errorMessage ?: localError
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.datamanage_import_passphrase_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(stringResource(R.string.datamanage_passphrase)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(text = it, color = MaterialTheme.textColors.danger, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (passphrase.isBlank()) localError = "口令不能为空" else onConfirm(passphrase)
                },
            ) { Text(stringResource(R.string.datamanage_confirm)) }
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        R.string.datamanage_import_preview_message,
                        formatDate(manifest.exportedAt),
                        manifest.device.ifBlank { "-" },
                        formatBytes(size),
                        stringResource(
                            if (inspection.encrypted) R.string.datamanage_encrypted else R.string.datamanage_plain,
                        ),
                    ),
                )
                Text(
                    text = stringResource(R.string.datamanage_import_red),
                    color = MaterialTheme.textColors.danger,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.datamanage_confirm)) }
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
        is DataBackupProgress.Encrypting -> stringResource(R.string.datamanage_progress_encrypting)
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
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.datamanage_restart_title)) },
        text = { Text(message ?: stringResource(R.string.datamanage_restart_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.datamanage_restart_action)) }
        },
    )
}

@Composable
private fun RowSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) "${bytes} B" else String.format(Locale.US, "%.1f %s", value, units[index])
}

fun formatDate(timestamp: Long): String {
    if (timestamp <= 0) return "-"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
}