package com.mine.mio.feature.regex.component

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
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.regex.R
import com.mine.mio.feature.regex.RegexGroupScreenContent
import com.mine.mio.feature.regex.RegexGroupViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REGEX_EXPORT_TAG = "RegexGroupListHost"

// 正则组列表的逻辑宿主：VM + 各弹层 + SAF 两段式导出；独立页与「提示注入」页签共用
@Composable
fun RegexGroupListHost(
    viewModel: RegexGroupViewModel,
    onGroupClick: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    embedded: Boolean = false,
    // 外部「新建」触发令牌：每次自增即打开新建弹窗
    createToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }

    // 令牌消费水位（saveable，与令牌同寿命）：只认「自增」的边沿，返回本页不重放旧令牌
    var consumedToken by rememberSaveable { mutableIntStateOf(0) }

    // 顶栏「+」在聚合页侧：令牌自增即开窗
    androidx.compose.runtime.LaunchedEffect(createToken) {
        if (createToken > consumedToken) {
            consumedToken = createToken
            showCreateDialog = true
        }
    }
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    androidx.compose.runtime.LaunchedEffect(viewModel) {
        viewModel.events.collect { snackbarState.show(it) }
    }

    // 组导出两段式：VM 序列化暂存 → SAF 选择器 → IO 线程写入，成功/失败双回音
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
                    MineLog.w(REGEX_EXPORT_TAG, "export regex group failed: uri=$uri", e)
                    false
                }
                if (ok) {
                    snackbarState.show(context.getString(R.string.regex_group_export_success), AppSnackbarType.Success)
                } else {
                    snackbarState.show(context.getString(R.string.regex_group_export_failed), AppSnackbarType.Error)
                }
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
                val message = when {
                    imported == 0 -> context.getString(R.string.regex_group_import_empty)
                    failed > 0 -> context.getString(R.string.regex_group_import_result_failed, imported, failed)
                    else -> context.getString(R.string.regex_group_import_result, imported)
                }
                val type = if (imported == 0 || failed > 0) AppSnackbarType.Error else AppSnackbarType.Success
                snackbarState.show(message, type)
            }
        },
    )
}
