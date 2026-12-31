package com.mine.mio.feature.container.component

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.container.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ContainerSaf"

// SAF 导入/导出入口 lambda，launcher 注册与结果文案在此收口。
internal class ContainerSafActions(
    val launchImport: () -> Unit,
    val launchExport: () -> Unit,
)

// 注册导入/导出两枚 SAF launcher，结果统一发 snackbar。
// 读写 SAF 流一律切至 Dispatchers.IO，避免多文件/大 ZIP 阻塞主线程。
@Composable
internal fun rememberContainerSafActions(
    snackbarState: AppSnackbarState,
    onImportFiles: (List<ContainerImportFile>, (ok: Int, fail: Int) -> Unit) -> Unit,
    onExportPrepare: ((String?) -> Unit) -> Unit,
    onExportWrite: (ContentResolver, Uri) -> Boolean,
): ContainerSafActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        // 空回 = 用户取消静默；全失败 = (0,0) 报失败文案
        if (uris.isNotEmpty()) {
            scope.launch {
                val files = withContext(Dispatchers.IO) {
                    uris.mapNotNull { context.readContainerImportFile(it) }
                }
                onImportFiles(files) { imported, writeFailures ->
                    val failed = uris.size - files.size + writeFailures
                    val message = when {
                        imported == 0 -> context.getString(R.string.container_import_all_failed, failed)
                        failed > 0 -> context.getString(R.string.container_import_result_mixed, imported, failed)
                        else -> context.getString(R.string.container_import_result_ok, imported)
                    }
                    snackbarState.show(message, if (failed > 0) AppSnackbarType.Error else AppSnackbarType.Success)
                }
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) { onExportWrite(context.contentResolver, uri) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "导出写入失败：uri=$uri", e)
                    false
                }
                snackbarState.show(
                    context.getString(
                        if (ok) R.string.container_export_success else R.string.container_export_write_failed,
                    ),
                    if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
                )
            }
        }
    }
    return ContainerSafActions(
        launchImport = { importLauncher.launch(containerImportMimeTypes) },
        launchExport = {
            // 两段式第一段：回调建议文件名，null = 压包失败直接报错
            onExportPrepare { fileName ->
                if (fileName == null) {
                    snackbarState.show(
                        context.getString(R.string.container_export_failed),
                        AppSnackbarType.Error,
                    )
                } else {
                    exportLauncher.launch(fileName)
                }
            }
        },
    )
}
