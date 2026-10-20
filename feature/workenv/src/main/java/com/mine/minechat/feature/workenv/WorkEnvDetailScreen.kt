package com.mine.minechat.feature.workenv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.feature.workenv.component.WorkEnvDetailContent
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
    WorkEnvDetailContent(
        uiState = uiState,
        snackbarState = snackbarState,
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
        onRootfsBindClick = viewModel::onRootfsBindClick,
        onRootfsBindSelect = viewModel::onRootfsBindSelect,
    )
}