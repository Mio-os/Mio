package com.mine.minechat.feature.workenv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.editor.ui.AdvancedEditorPage
import com.mine.minechat.core.editor.ui.ReadOnlyTextPage
import org.koin.androidx.compose.koinViewModel

// 工作区文件编辑页（整页路由宿主）：文件页点文本文件直接进本页，不再走底部预览弹层。
//
// 两条分支（按文件大小分派，判定在 VM 里做）：
//   · 可编辑档 → AdvancedEditorPage（分块可编辑，保存走 writeText 原子写 + 按原编码写回）
//   · 只读档（超本机可编辑上限，M1.5）→ ReadOnlyTextPage（窗口化分页读盘，整份不进内存，可看至 200MB）
//
// 三道守卫全在 VM（截断/二进制只读、超容量降只读、磁盘已变拒写）。
@Composable
fun WorkEnvFileEditScreen(
    envId: String,
    relPath: String,
    onBack: () -> Unit = {},
    viewModel: WorkEnvFileEditViewModel = koinViewModel(),
) {
    LaunchedEffect(envId, relPath) { viewModel.load(envId, relPath) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnlyState.collectAsStateWithLifecycle()

    // 只读档优先：VM 判定文件超可编辑上限时走这条（此时 state.document 恒为 null）
    val viewer = readOnly
    if (viewer != null) {
        ReadOnlyTextPage(
            state = viewer,
            onBack = onBack,
            onLoadPage = { page, from, to -> viewModel.loadReadOnlyPage(page, from, to) },
        )
    } else {
        AdvancedEditorPage(
            state = state,
            onBack = onBack,
            onSave = { viewModel.save(envId) },
            onCommitBlock = viewModel::onCommitBlock,
            onSnackbarConsumed = viewModel::onSnackbarConsumed,
        )
    }
}
