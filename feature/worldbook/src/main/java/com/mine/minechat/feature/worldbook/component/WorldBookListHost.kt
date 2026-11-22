package com.mine.minechat.feature.worldbook.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.WorldBookScreenContent
import com.mine.minechat.feature.worldbook.WorldBookViewModel

// 世界书列表的逻辑宿主：VM + 创建/导出/删除弹层 + SAF 两段式导出，独立页与「提示注入」页签共用。
// onBookClick 带整书（详情页首帧兜底快照）。
@Composable
fun WorldBookListHost(
    viewModel: WorldBookViewModel,
    onBookClick: (WorldBook) -> Unit,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    // 外部「新建」触发令牌：每次自增即打开新建弹窗。
    createToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 组合期取好文案：回调里 context.getString 在配置变更后拿旧值
    val exportSuccessText = stringResource(R.string.worldbook_export_success)
    val exportFailedText = stringResource(R.string.worldbook_export_failed)
    val importSuccessText = stringResource(R.string.worldbook_import_success)
    val importFailedText = stringResource(R.string.worldbook_import_failed)
    val snackbarState = rememberAppSnackbarState()

    var showCreateDialog by remember { mutableStateOf(false) }

    // 令牌消费水位（saveable，与令牌同寿命）：只认「自增」的边沿，返回本页不重放旧令牌
    var consumedToken by rememberSaveable { mutableIntStateOf(0) }

    // 令牌自增即开窗（独立页用自己的 onCreateClick，令牌恒 0 不触发）
    androidx.compose.runtime.LaunchedEffect(createToken) {
        if (createToken > consumedToken) {
            consumedToken = createToken
            showCreateDialog = true
        }
    }

    // 书导出两段式：VM 序列化暂存 → SAF 选择文件 → 回调写入，成功/失败均提示
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { viewModel.writePendingExport(context.contentResolver, uri) }
                .getOrDefault(false)
            if (ok) {
                snackbarState.show(exportSuccessText, AppSnackbarType.Success)
            } else {
                snackbarState.show(exportFailedText, AppSnackbarType.Error)
            }
        }
    }

    WorldBookScreenContent(
        uiState = uiState,
        onBack = onBack ?: {},
        onCreateClick = { showCreateDialog = true },
        onBookClick = onBookClick,
        onExport = { id ->
            viewModel.onExport(id) { fileName -> exportLauncher.launch(fileName) }
        },
        onDelete = viewModel::onDelete,
        embedded = embedded,
    )

    WorldBookCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = { name -> viewModel.onCreate(name) { onBookClick(it) } },
        onImport = { root, fallbackName ->
            viewModel.onImport(root, fallbackName) { ok ->
                snackbarState.show(
                    if (ok) importSuccessText else importFailedText,
                    if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
                )
            }
        },
        onImportFailed = {
            snackbarState.show(importFailedText, AppSnackbarType.Error)
        },
    )
}
