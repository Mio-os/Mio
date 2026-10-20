package com.mine.minechat.feature.datamanage

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.datamanage.component.ExportConfirmDialog
import com.mine.minechat.feature.datamanage.component.ImportPassphraseDialog
import com.mine.minechat.feature.datamanage.component.ImportPreviewDialog
import com.mine.minechat.feature.datamanage.component.ProgressDialog
import com.mine.minechat.feature.datamanage.component.RestartDialog
import com.mine.minechat.feature.datamanage.component.formatBytes
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

@Composable
fun DataManageScreen(
    viewModel: DataManageViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarState = remember { AppSnackbarState() }
    var pendingPassphrase by remember { mutableStateOf<String?>(null) }
    // 只保存「是否要求加密」：进程/配置重建后口令对象可能丢失，此时宁可失败也不能退化成明文导出。
    var pendingEncrypt by rememberSaveable { mutableStateOf(false) }
    var pickedImportUri by remember { mutableStateOf<Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            viewModel.export(uri, context.contentResolver, pendingPassphrase, pendingEncrypt)
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pickedImportUri = uri
            viewModel.onImportPicked(uri, context.contentResolver)
        }
    }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.consumeError()
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarState.show(it)
            viewModel.consumeMessage()
        }
    }
    LaunchedEffect(state.exportedBytes) {
        state.exportedBytes?.let {
            snackbarState.show(
                context.getString(R.string.datamanage_success_export, formatBytes(it)),
                AppSnackbarType.Success,
            )
            viewModel.consumeMessage()
        }
    }

    DataManageScreenContent(
        state = state,
        snackbarState = snackbarState,
        onBack = onBack,
        onExportClick = viewModel::onExportClick,
        onImportClick = {
            viewModel.onImportClick()
            importLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
        },
    )

    when (state.mode) {
        DataManageMode.ExportConfirm -> ExportConfirmDialog(
            estimateBytes = state.estimateBytes,
            onDismiss = viewModel::dismissDialog,
            onConfirm = { passphrase ->
                pendingPassphrase = passphrase
                pendingEncrypt = passphrase != null
                val name = "minechat-backup-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.mcb"
                exportLauncher.launch(name)
            },
        )

        DataManageMode.ImportPassphrase -> ImportPassphraseDialog(
            onDismiss = viewModel::dismissDialog,
            errorMessage = state.error,
            onConfirm = { passphrase ->
                pickedImportUri?.let { viewModel.submitImportPassphrase(it, context.contentResolver, passphrase) }
            },
        )

        DataManageMode.ImportPreview -> state.inspection?.let { inspection ->
            ImportPreviewDialog(
                inspection = inspection,
                onDismiss = viewModel::dismissDialog,
                onConfirm = {
                    pickedImportUri?.let { viewModel.confirmImport(it, context.contentResolver) }
                },
            )
        }

        DataManageMode.Progress -> ProgressDialog(
            operation = state.operation,
            progress = state.progress,
            canCancel = state.operation == DataManageOperation.Export,
            onCancel = viewModel::cancelOperation,
        )

        DataManageMode.Restart -> RestartDialog(
            message = state.restartMessage,
            onConfirm = { exitProcess(0) },
        )
        DataManageMode.Idle -> Unit
    }
}

@Composable
private fun DataManageScreenContent(
    state: DataManageUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.datamanage_title),
        onBack = onBack,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    ) {
        CardGroup(title = { Text(stringResource(R.string.datamanage_title)) }) {
            settingsEntryItem(
                onClick = onExportClick,
                icon = AppIcons.Workenv_Export,
                headlineRes = R.string.datamanage_export,
                supportingRes = R.string.datamanage_export_desc,
            )
            settingsEntryItem(
                onClick = onImportClick,
                icon = AppIcons.Settings_DataUsage,
                headlineRes = R.string.datamanage_import,
                supportingRes = R.string.datamanage_import_desc,
            )
        }
        CardGroup(title = { Text(stringResource(R.string.datamanage_scope_title)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.datamanage_scope_title)) },
                supportingContent = { Text(stringResource(R.string.datamanage_scope_desc)) },
            )
            item(
                headlineContent = { Text(stringResource(R.string.datamanage_version_title)) },
                supportingContent = { Text(stringResource(R.string.datamanage_version_desc)) },
            )
            item(
                headlineContent = { Text(stringResource(R.string.datamanage_system_title)) },
                supportingContent = { Text(stringResource(R.string.datamanage_system_desc)) },
            )
            state.lastReport?.let { report ->
                item(
                    headlineContent = { Text(stringResource(R.string.datamanage_last_report, report.message)) },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DataManageScreenPreview() {
    MineChatTheme {
        DataManageScreenContent(
            state = DataManageUiState(loading = false),
            snackbarState = remember { AppSnackbarState() },
            onBack = {},
            onExportClick = {},
            onImportClick = {},
        )
    }
}