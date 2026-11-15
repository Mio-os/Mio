package com.mine.minechat.feature.workenv

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.workenv.component.WorkEnvDetailContent
import com.mine.minechat.feature.workenv.component.WorkEnvExtensionActions
import com.mine.minechat.feature.workenv.component.rememberWorkEnvSafActions
import org.koin.androidx.compose.koinViewModel

// 工作环境详情页（薄壳）：VM 注入、状态收集、一次性失败提示消费与 SAF 接线转交。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun WorkEnvDetailScreen(
    envId: String,
    fallback: WorkEnv? = null,
    onBack: () -> Unit = {},
    // 文本文件 → 高级文本编辑页（不再走底部预览弹层）；二进制仍导出交系统打开
    onOpenFile: (envId: String, relPath: String) -> Unit = { _, _ -> },
    viewModel: WorkEnvDetailViewModel = koinViewModel(),
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    LaunchedEffect(envId) { viewModel.load(envId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    // 一次性提示：errorText 只作触发键，展示后清位防重放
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
    // 二进制文件：导出到 cacheDir → FileProvider → ACTION_VIEW 交系统打开，绝不当文本渲染。
    // 顺序敏感：先快照 target 再清位（清位会变 key 重启协程，导致导出卡十几秒）。
    LaunchedEffect(uiState.pendingOpenFile) {
        val target = uiState.pendingOpenFile ?: return@LaunchedEffect
        viewModel.onOpenExternallyConsumed()
        val dir = java.io.File(context.cacheDir, "workenv_open").apply { mkdirs() }
        val dest = java.io.File(dir, target.displayName)
        // NonCancellable 保底：即便上游重组，导出与拉起也必须跑完。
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
                // 没有 App 能处理该类型：如实告知不静默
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
        onEntryClick = { entry ->
            if (entry.isDirectory) {
                viewModel.onEntryClick(entry)
            } else {
                // 文件：交给高级文本编辑页判定（二进制/超限由编辑页自己给出可读原因）
                onOpenFile(uiState.envId, entry.relPath)
            }
        },
        onBreadcrumbClick = viewModel::onBreadcrumbClick,
        onNavigateUp = viewModel::onNavigateUp,
        onCreateEntry = viewModel::onCreateEntry,
        onDialogDismiss = viewModel::onDialogDismiss,
        onDeleteFileRequest = viewModel::onDeleteFileRequest,
        onDeleteFileConfirm = viewModel::onDeleteFileConfirm,
        onImportClick = saf.launchImport,
        onExportClick = saf.launchExport,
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
            onProjectDirectoryPicked = viewModel::onProjectDirectoryPicked,
            onProjectDirectoryReset = viewModel::onProjectDirectoryReset,
        ),
    )
}
