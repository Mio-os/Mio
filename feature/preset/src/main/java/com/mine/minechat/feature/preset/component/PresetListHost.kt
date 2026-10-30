package com.mine.minechat.feature.preset.component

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
import com.mine.minechat.feature.preset.PresetViewModel
import com.mine.minechat.feature.preset.R

/**
 * 预设列表的**逻辑宿主**（M4 聚合页抽取，2026-10-29）：
 * 把原 `PresetScreen` 的「VM + 创建/导入导出/删除三弹层 + SAF 两段式导出」整块搬到这里，
 * 让**独立页**与**提示注入聚合页的页签**共用同一份逻辑——接口变了（入参从 onBack 改为可空），
 * 行为与文案一字不变。
 *
 * @param onBack 独立页给返回；聚合页传 null（页签没有自己的返回头）。
 * @param withTopBarActions true = 由本宿主渲染「+ 新建」按钮（聚合页需要，因为聚合页的顶栏不归预设）。
 */
@Composable
fun PresetListHost(
    viewModel: PresetViewModel,
    onPresetClick: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    /** 外部「新建」触发令牌（顶栏 + 号在聚合页侧）：每次自增即打开新建弹窗。 */
    createToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()

    var showCreateDialog by remember { mutableStateOf(false) }

    // 顶栏「+」在聚合页侧：令牌自增即开窗（独立页用自己的 onCreateClick，令牌恒 0 不触发）
    androidx.compose.runtime.LaunchedEffect(createToken) {
        if (createToken > 0) showCreateDialog = true
    }

    // 导出两段式：VM 序列化并把 JSON 暂存在 VM 字段（跨 Activity 重建存活——SAF 选择器
    // 是独立 Activity，宿主页被销毁重建后 remember 版暂存会归零 → 0 字节空文件，原缺陷根因）
    // → 拉起 CreateDocument → 回调把 Uri 交回 VM 写入；成功/失败双回音。
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = runCatching { viewModel.writePendingExport(context.contentResolver, uri) }
                .getOrDefault(false)
            if (ok) {
                snackbarState.show(context.getString(R.string.preset_export_success))
            } else {
                snackbarState.show(context.getString(R.string.preset_export_failed), AppSnackbarType.Error)
            }
        }
    }

    PresetListContent(
        uiState = uiState,
        onBack = onBack ?: {},
        onPresetClick = onPresetClick,
        onCreateClick = { showCreateDialog = true },
        onCopy = viewModel::onCopy,
        onExport = { id ->
            viewModel.onExport(id) { fileName -> exportLauncher.launch(fileName) }
        },
        onDelete = viewModel::onDelete,
        embedded = embedded,
    )

    PresetCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = viewModel::onCreate,
        onImport = { root, fileName ->
            viewModel.onImport(root, fileName) { ok ->
                snackbarState.show(
                    context.getString(
                        if (ok) R.string.preset_import_success else R.string.preset_import_failed,
                    ),
                    if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
                )
            }
        },
        onImportFailed = {
            snackbarState.show(context.getString(R.string.preset_import_failed), AppSnackbarType.Error)
        },
    )
}
