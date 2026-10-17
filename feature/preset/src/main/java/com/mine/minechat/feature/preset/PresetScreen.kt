package com.mine.minechat.feature.preset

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
import com.mine.minechat.feature.preset.component.PresetCreateDialogHost
import com.mine.minechat.feature.preset.component.PresetListContent
import org.koin.androidx.compose.koinViewModel

/**
 * 预设列表页（全局唯一入口：设置页「服务配置」）。
 * 导入 = OpenDocument 选 ST preset JSON → StPresetMapper 归一即落库，成功/失败均走
 * 底部提示条（读取/解析失败由弹窗宿主 onImportFailed 告知，映射/落库结果由 VM
 * 经结果回调回传）；导出 = VM 序列化暂存 → CreateDocument 选目标 → 回调把 Uri
 * 交回 VM 写入，任何失败 → 底部提示条（AppSnackbar，不再静默吞错）。
 * 列表骨架（顶栏 + 卡片列表 + 操作弹层/删除确认）在 component/PresetListContent。
 */
@Composable
fun PresetScreen(
    viewModel: PresetViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onPresetClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()

    var showCreateDialog by remember { mutableStateOf(false) }

    // 导出两段式：VM 序列化并把 JSON 暂存在 VM 字段（跨 Activity 重建存活——SAF 选择器
    // 是独立 Activity，宿主页被销毁重建后 remember 版暂存会归零 → 0 字节空文件，原缺陷根因）
    // → 拉起 CreateDocument → 回调把 Uri 交回 VM 写入；成功/失败双回音（成功 Notice /
    // 失败 Error 竖条，2026-10-02 回音统一，原成功静默已修）。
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
        snackbarState = snackbarState,
        onBack = onBack,
        onPresetClick = onPresetClick,
        onCreateClick = { showCreateDialog = true },
        onCopy = viewModel::onCopy,
        onExport = { id ->
            viewModel.onExport(id) { fileName -> exportLauncher.launch(fileName) }
        },
        onDelete = viewModel::onDelete,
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
