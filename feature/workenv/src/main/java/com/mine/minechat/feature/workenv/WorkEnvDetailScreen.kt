package com.mine.minechat.feature.workenv

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.feature.workenv.component.WorkEnvDetailContent
import com.mine.minechat.feature.workenv.component.WorkEnvExtensionActions
import com.mine.minechat.feature.workenv.component.rememberWorkEnvSafActions
import org.koin.androidx.compose.koinViewModel

/**
 * 工作环境详情页（薄壳）：只做 VM 注入、状态收集、一次性失败提示消费与 SAF 接线转交，
 * UI 全在 [WorkEnvDetailContent]（无状态，收 state + 回调），守 Screen 200 行门。
 * 失败态不静默：读文件 / 列目录 / 删条目三处失败各由 VM 塞 [WorkEnvDetailUiState.errorText]，
 * 本页弹一次 snackbar（error 语义）后即 `onErrorShown()` 清位，绝不重放。
 */
@Composable
fun WorkEnvDetailScreen(
    envId: String,
    onBack: () -> Unit = {},
    viewModel: WorkEnvDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(envId) { viewModel.load(envId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    // 一次性提示：errorText 只作触发键（同一失败连发时 onErrorShown 清位即可重新触发），文案走 feature strings
    LaunchedEffect(uiState.errorText) {
        uiState.errorText?.let { textRes ->
            snackbarState.show(context.getString(textRes), AppSnackbarType.Error)
            viewModel.onErrorShown()
        }
    }
    val saf = rememberWorkEnvSafActions(
        snackbarState = snackbarState,
        onImportFiles = viewModel::onImportFiles,
        onExportPrepare = viewModel::onExportClick,
        onExportWrite = viewModel::writePendingExport,
    )
    // 二进制文件（ELF/图片/压缩包…）：导出到 cacheDir → FileProvider → ACTION_VIEW 交系统打开。
    // **绝不在宿主里当文本渲染**（旧实现把 ELF 读成超长乱码塞进单个 Text ⇒ 主线程排版爆算、卡死闪退）。
    //
    // ⚠ 顺序敏感：**必须先快照 target，再清位，最后才做导出/拉起**。
    // 若先 `onOpenExternallyConsumed()` 再导出，`uiState.pendingOpenFile` 一变，
    // 本 `LaunchedEffect` 的 key 随之变化 ⇒ **正在跑的协程被取消重启**，导出/startActivity
    // 落在取消点之后 ⇒ 表现为「点了要等十几二十秒才弹出」（2026-10-30 用户实测）。
    LaunchedEffect(uiState.pendingOpenFile) {
        val target = uiState.pendingOpenFile ?: return@LaunchedEffect
        viewModel.onOpenExternallyConsumed()
        val dir = java.io.File(context.cacheDir, "workenv_open").apply { mkdirs() }
        val dest = java.io.File(dir, target.displayName)
        // withContext(NonCancellable) 保底：即便上游重组，导出与拉起也必须跑完，
        // 否则会出现「已清位但没弹窗」的静默吞掉。
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            val ok = viewModel.exportForExternalOpen(target.relPath, dest)
            if (!ok) {
                snackbarState.show(context.getString(R.string.workenv_read_failed), AppSnackbarType.Error)
                return@withContext
            }
            val launched = runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
                val mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(dest.extension.lowercase()) ?: "*/*"
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        },
                        null,
                    ),
                )
            }.isSuccess
            if (!launched) {
                // 没有任何 App 能处理该类型：如实告知，不静默（rikkahub 同款 runCatching，但这里给回音）
                snackbarState.show(
                    context.getString(R.string.workenv_open_external_failed),
                    AppSnackbarType.Error,
                )
            }
        }
    }
    WorkEnvDetailContent(
        uiState = uiState,
        onBack = onBack,
        onTabSelect = viewModel::onTabSelect,
        onNameChange = viewModel::onNameChange,
        onEntryClick = viewModel::onEntryClick,
        onBreadcrumbClick = viewModel::onBreadcrumbClick,
        onDialogDismiss = viewModel::onDialogDismiss,
        onDeleteFileRequest = viewModel::onDeleteFileRequest,
        onDeleteFileConfirm = viewModel::onDeleteFileConfirm,
        onImportClick = saf.launchImport,
        onExportClick = saf.launchExport,
        onDeleteEnvRequest = viewModel::onDeleteEnvRequest,
        onDeleteEnvConfirm = { viewModel.onDeleteEnvConfirm(onBack) },
        onInstallClick = viewModel::onInstallClick,
        onReinstallClick = viewModel::onReinstallClick,
        onInstallUrlChange = viewModel::onInstallUrlChange,
        onInstallConfirm = viewModel::onInstallConfirm,
        extensionActions = WorkEnvExtensionActions(
            onGlobalChange = viewModel::onExtensionGlobalChange,
            onNativeShellChange = viewModel::onExtensionNativeShellChange,
            onPermissionState = viewModel::onAllFilesPermissionState,
            onDirectoryPicked = viewModel::onExtensionDirectoryPicked,
            onDirectoryClear = viewModel::onExtensionDirectoryClear,
        ),
    )
}