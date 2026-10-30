package com.mine.minechat.feature.regex.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.feature.regex.R
import com.mine.minechat.feature.regex.RegexGroupScreenContent
import com.mine.minechat.feature.regex.RegexGroupViewModel

/**
 * 正则组列表的**逻辑宿主**（M4 聚合页抽取，2026-10-29）：原 `RegexGroupScreen` 的
 * 「VM + 创建/重命名/导出/删除弹层 + SAF 两段式导出」整块搬入，独立页与「提示注入」页签共用；
 * 接口变为可空 back + embedded，行为与文案一字不变。
 */
@Composable
fun RegexGroupListHost(
    viewModel: RegexGroupViewModel,
    onGroupClick: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    /** 外部「新建」触发令牌（顶栏 + 号在聚合页侧）：每次自增即打开新建弹窗。 */
    createToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }

    // 顶栏「+」在聚合页侧：令牌自增即开窗（独立页用自己的 onCreateClick，令牌恒 0 不触发）
    androidx.compose.runtime.LaunchedEffect(createToken) {
        if (createToken > 0) showCreateDialog = true
    }
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current

    // 组导出两段式（同预设模板）：VM 序列化暂存 → CreateDocument 拉起 SAF → 回调写入；成功/失败双回音
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { viewModel.writePendingExport(context.contentResolver, uri) }
                .getOrDefault(false)
            if (ok) {
                snackbarState.show(context.getString(R.string.regex_group_export_success))
            } else {
                snackbarState.show(context.getString(R.string.regex_group_export_failed), AppSnackbarType.Error)
            }
        }
    }

    RegexGroupScreenContent(
        uiState = uiState,
        onBack = onBack ?: {},
        onCreateClick = { showCreateDialog = true },
        onGroupClick = onGroupClick,
        onExport = { id ->
            viewModel.onExport(id) { fileName -> exportLauncher.launch(fileName) }
        },
        onRename = viewModel::onRename,
        onDelete = viewModel::onDelete,
        embedded = embedded,
    )

    RegexGroupCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = { name -> viewModel.onCreate(name) { onGroupClick(it) } },
        onImport = { roots, name, failedFiles ->
            viewModel.onImport(roots, name, failedFiles) { imported, failed ->
                snackbarState.show(
                    context.getString(
                        if (failed > 0) {
                            R.string.regex_group_import_result_failed
                        } else {
                            R.string.regex_group_import_result
                        },
                        imported,
                        failed,
                    ),
                    if (failed > 0) AppSnackbarType.Error else AppSnackbarType.Success,
                )
            }
        },
    )
}
