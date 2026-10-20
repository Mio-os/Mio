package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import com.mine.minechat.feature.memory.component.memoryFileItems
import org.koin.androidx.compose.koinViewModel

/**
 * 助手记忆页（M3 后演进·三级同构「记忆」，入口 = 助手详情页·功能配置第三项）：
 * 底部两页签「角色画像（默认 = /user-view/，这个角色眼中的你）/ 综合记忆（其余 = /characters//state//facts/）」；
 * 顶栏左 = 沉淀历史弹窗（本助手路的历史 + 状态，可清空）；右 = 重试形按钮「沉淀角色记忆」+「+」新建页签前缀文件。
 * body 只放记忆本体；路由 assistantId 钉死归属，标题与全局页统一就叫「记忆」。
 */
@Composable
fun AssistantMemoryScreen(
    assistantId: String,
    viewModel: AssistantMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (path: String) -> Unit,
) {
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    val files by viewModel.files.collectAsStateWithLifecycle()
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
        files = files,
        tab = tab,
        onShowHistory = { showHistoryDialog = true },
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

@Composable
private fun AssistantMemoryContent(
    files: List<MemoryFile>,
    tab: Int,
    onShowHistory: () -> Unit,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (path: String) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    snackbarHost: @Composable () -> Unit = {},
) {
    SettingsTabsPage(
        title = stringResource(R.string.memory_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.assistant_memory_tab_view),
            stringResource(R.string.assistant_memory_tab_comprehensive),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        horizontalPadding = true,
        snackbarHost = snackbarHost,
        topBarLeadingActions = {
            IconButton(onClick = onShowHistory) {
                Icon(AppIcons.History, contentDescription = stringResource(R.string.memory_history_title))
            }
        },
        topBarActions = {
            IconButton(onClick = onOrganize) {
                Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.assistant_memory_organize))
            }
            IconButton(onClick = onAddFile) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            val viewTab = tab == 0
            val shown = files.filter { (it.path.startsWith("/user-view/")) == viewTab }
            CardGroup {
                if (shown.isEmpty()) {
                    item(
                        headlineContent = {
                            Text(
                                stringResource(
                                    if (viewTab) R.string.assistant_memory_files_empty_view
                                    else R.string.assistant_memory_files_empty_comprehensive,
                                ),
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (viewTab) R.string.assistant_memory_files_empty_view_desc
                                    else R.string.assistant_memory_files_empty_comprehensive_desc,
                                ),
                            )
                        },
                    )
                } else {
                    memoryFileItems(files = shown, onFileClick = onFileClick)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantMemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            files = listOf(
                MemoryFile(
                    path = "/user-view/用户.md",
                    content = "---\ntitle: 用户\n---\n- 称呼TA为「教授」",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 0,
            onShowHistory = {},
            onTabSelect = {},
            onBack = {},
            onFileClick = {},
            onAddFile = {},
            onOrganize = {},
        )
    }
}
