package com.mine.minechat.feature.worldbook.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.WorldBookScreenContent
import com.mine.minechat.feature.worldbook.WorldBookViewModel

/**
 * 世界书列表的**逻辑宿主**（M4 聚合页抽取，2026-10-29）：原 `WorldBookScreen` 的
 * 「VM + 创建/导出/删除弹层 + SAF 两段式导出」整块搬入，独立页与「提示注入」页签共用；
 * 接口变为可空 back + embedded，行为与文案一字不变。
 */
@Composable
fun WorldBookListHost(
    viewModel: WorldBookViewModel,
    onBookClick: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    /** 外部「新建」触发令牌（顶栏 + 号在聚合页侧）：每次自增即打开新建弹窗。 */
    createToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 回调里不能用 context.getString（配置变更后拿旧值，lint LocalContextGetResourceValueCall）；组合期取好文案。
    val exportSuccessText = stringResource(R.string.worldbook_export_success)
    val exportFailedText = stringResource(R.string.worldbook_export_failed)
    val importSuccessText = stringResource(R.string.worldbook_import_success)
    val importFailedText = stringResource(R.string.worldbook_import_failed)
    val snackbarState = rememberAppSnackbarState()

    var showCreateDialog by remember { mutableStateOf(false) }

    // 顶栏「+」在聚合页侧：令牌自增即开窗（独立页用自己的 onCreateClick，令牌恒 0 不触发）
    androidx.compose.runtime.LaunchedEffect(createToken) {
        if (createToken > 0) showCreateDialog = true
    }

    // 书导出两段式（同预设模板）：VM 序列化暂存 → CreateDocument 拉起 SAF → 回调写入；成功/失败双回音
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { viewModel.writePendingExport(context.contentResolver, uri) }
                .getOrDefault(false)
            if (ok) {
                snackbarState.show(exportSuccessText)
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
