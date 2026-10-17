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

/** SAF 导入/导出两个入口 lambda（launcher 注册与结果文案在此收口后交回 Screen）。 */
internal class WorkEnvSafActions(
    val launchImport: () -> Unit,
    val launchExport: () -> Unit,
)

/**
 * 注册导入（OpenMultipleDocuments 多选）/ 导出（CreateDocument zip）两枚 SAF launcher，
 * 结果统一发 snackbar（导入计成功/失败数；导出失败区分「压包失败」与「写入失败」）。
 * 写入抛异常除报错外落一行 [MineLog.w]（snackbar 只说「写入失败」，不留痕就不知是权限还是流断）。
 * 自 Screen 拆出守 200 行门——launcher 必须在 composable 内注册，回调文案用
 * context.getString（非组合位置不能 stringResource）。
 */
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
        // 空回 = 用户取消，静默；非空但全部读取失败 = files 空 → (0,0) 报失败文案
        if (uris.isNotEmpty()) {
            val files = uris.mapNotNull { context.readWorkEnvImportFile(it) }
            onImportFiles(files) { ok, fail ->
                val message = when {
                    fail > 0 -> context.getString(R.string.workenv_import_result_mixed, ok, fail)
                    ok > 0 -> context.getString(R.string.workenv_import_result_ok, ok)
                    else -> context.getString(R.string.workenv_import_all_failed)
                }
                snackbarState.show(message, if (ok == 0) AppSnackbarType.Error else AppSnackbarType.Success)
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
            // 两段式第一段：VM 压包暂存字节并回调建议文件名（null = 失败，直接报错不弹 SAF）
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
