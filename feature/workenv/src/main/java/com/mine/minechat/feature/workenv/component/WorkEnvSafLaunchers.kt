package com.mine.minechat.feature.workenv.component

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.workenv.R

private const val TAG = "WorkEnvSaf"

// SAF 导入/导出入口 lambda，launcher 注册与结果文案在此收口。
internal class WorkEnvSafActions(
    val launchImport: () -> Unit,
    val launchExport: () -> Unit,
)

// 注册导入/导出两枚 SAF launcher，结果统一发 snackbar。
// 写入异常另落一行日志，便于区分失败原因。
@Composable
internal fun rememberWorkEnvSafActions(
    snackbarState: AppSnackbarState,
    onImportFiles: (List<WorkEnvImportFile>, (ok: Int, fail: Int) -> Unit) -> Unit,
    onExportPrepare: ((String?) -> Unit) -> Unit,
    onExportWrite: (ContentResolver, Uri) -> Boolean,
): WorkEnvSafActions {
    val context = LocalContext.current
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        // 空回 = 用户取消静默；全失败 = (0,0) 报失败文案
        if (uris.isNotEmpty()) {
            val files = uris.mapNotNull { context.readWorkEnvImportFile(it) }
            onImportFiles(files) { imported, writeFailures ->
                val failed = uris.size - files.size + writeFailures
                val message = when {
                    imported == 0 -> context.getString(R.string.workenv_import_all_failed, failed)
                    failed > 0 -> context.getString(R.string.workenv_import_result_mixed, imported, failed)
                    else -> context.getString(R.string.workenv_import_result_ok, imported)
                }
                snackbarState.show(message, if (failed > 0) AppSnackbarType.Error else AppSnackbarType.Success)
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { onExportWrite(context.contentResolver, uri) }
                .onFailure { MineLog.w(TAG, "导出写入失败：uri=$uri", it) }
                .getOrDefault(false)
            snackbarState.show(
                context.getString(
                    if (ok) R.string.workenv_export_success else R.string.workenv_export_write_failed,
                ),
                if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
            )
        }
    }
    return WorkEnvSafActions(
        launchImport = { importLauncher.launch(workEnvImportMimeTypes) },
        launchExport = {
            // 两段式第一段：回调建议文件名，null = 压包失败直接报错
            onExportPrepare { fileName ->
                if (fileName == null) {
                    snackbarState.show(
                        context.getString(R.string.workenv_export_failed),
                        AppSnackbarType.Error,
                    )
                } else {
                    exportLauncher.launch(fileName)
                }
            }
        },
    )
}
