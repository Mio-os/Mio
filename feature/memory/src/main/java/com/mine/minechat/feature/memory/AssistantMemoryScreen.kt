package com.mine.minechat.feature.memory

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import org.koin.androidx.compose.koinViewModel

/**
 * 助手记忆页（M3 后演进·三级同构「记忆」，入口 = 助手详情页·功能配置第三项）：
 * 底部两页签「用户画像（默认，这个角色眼中的你）/ 综合记忆」——按 category 列过滤；
 * 顶栏右侧三钮 [History=沉淀历史弹窗][⟳=沉淀角色记忆][+ = 新建页签栏文件]；
 * body 只放记忆本体——空态一行「暂无记忆」不画气泡；路由 assistantId 钉死归属，标题与全局页统一就叫「记忆」。
 *
 * 薄壳只做「绑域 + 收流 + 弹窗宿主」；内容本体见 [AssistantMemoryContent]（拆出守 Screen 200 行软门）。
 */
@Composable
fun AssistantMemoryScreen(
    assistantId: String,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
) {
    // #55 收口：单 VM + bind 域——助手页路由 assistantId 钉死
    LaunchedEffect(assistantId) { viewModel.bind(MemoryScope.assistant(assistantId)) }
    val shownByCategory by viewModel.shownByCategory.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = remember { AppSnackbarState() }
    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    if (showCreateDialog) {
        CreateFileDialog(
            label = stringResource(
                if (tab == 0) R.string.assistant_memory_create_label_view
                else R.string.assistant_memory_create_label_comprehensive,
            ),
            onConfirm = { name ->
                viewModel.createFile(name)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    var showHistoryDialog by rememberSaveable { mutableStateOf(false) }
    if (showHistoryDialog) {
        MemoryHistoryDialog(
            status = status,
            runs = runs,
            onClear = viewModel::clearHistory,
            onDismiss = { showHistoryDialog = false },
        )
    }

    AssistantMemoryContent(
        title = stringResource(R.string.memory_title),
        shown = shownByCategory,
        tab = tab,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        organizeLabel = stringResource(R.string.assistant_memory_organize),
        onShowHistory = { showHistoryDialog = true },
        onTogglePin = viewModel::setPinned,
        onMove = viewModel::onMove,
        onDragFinished = viewModel::onDragFinished,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantMemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            title = "记忆",
            shown = mapOf(
                MemoryCategory.PROFILE to listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "用户",
                        content = "---`nname: 用户`n---`n- 称呼TA为「教授」",
                        updatedAt = System.currentTimeMillis(),
                    ),
                ),
                MemoryCategory.COMPREHENSIVE to emptyList(),
            ),
            tab = 0,
            onTabSelect = {},
            onBack = {},
            onFileClick = { _, _ -> },
            onAddFile = {},
            onOrganize = {},
            organizeLabel = "沉淀角色记忆",
            onShowHistory = {},
        )
    }
}
