package com.mine.mio.feature.preset.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.preset.PresetViewModel
import com.mine.mio.feature.preset.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PRESET_EXPORT_TAG = "PresetListHost"

// 预设列表逻辑宿主：独立页与「提示注入」聚合页签共用；onBack 传 null = 页签形态
@Composable
fun PresetListHost(
    viewModel: PresetViewModel,
    onPresetClick: (TavernPreset) -> Unit,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    // 外部「新建」触发令牌：每次自增即打开新建弹窗
    createToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()

    androidx.compose.runtime.LaunchedEffect(viewModel) {
        viewModel.events.collect { snackbarState.show(it) }
    }

    var showCreateDialog by remember { mutableStateOf(false) }

    // 令牌消费水位（saveable，与令牌同寿命）：只认「自增」的边沿，返回本页不重放旧令牌
    var consumedToken by rememberSaveable { mutableIntStateOf(0) }

    // 聚合页顶栏「+」：令牌自增即开窗（独立页令牌恒 0 不触发）
    androidx.compose.runtime.LaunchedEffect(createToken) {
        if (createToken > consumedToken) {
            consumedToken = createToken
            showCreateDialog = true
        }
    }

    // 导出两段式：序列化暂存 VM → 拉起 SAF 选择器 → IO 线程按 Uri 写入；成功/失败回音
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) {
                        viewModel.writePendingExport(context.contentResolver, uri)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(PRESET_EXPORT_TAG, "export preset failed: uri=$uri", e)
                    false
                }
                if (ok) {
                    snackbarState.show(context.getString(R.string.preset_export_success), AppSnackbarType.Success)
                } else {
                    snackbarState.show(context.getString(R.string.preset_export_failed), AppSnackbarType.Error)
                }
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
