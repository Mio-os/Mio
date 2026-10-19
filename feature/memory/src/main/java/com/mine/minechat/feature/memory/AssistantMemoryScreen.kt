package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.memoryFileItems
import org.koin.androidx.compose.koinViewModel

/**
 * 助手记忆页（M3方案 §1 M3-4 两页签版，入口 = 助手详情页·功能配置第三项，与设置页全局记忆同构）：
 * 底部两页签「角色画像（默认 = /user-view/，这个角色眼中的你）/ 综合记忆（其余 = /characters//state//facts/）」；
 * 顶栏右上「+」= 新建当前页签前缀文件；其左重试形按钮 = 沉淀角色记忆（该助手会话逐个跑会话路）；
 * 页尾共享尾块 = 当前会话现场卡（属于该助手才读，两页签都显示）。
 */
@Composable
fun AssistantMemoryScreen(
    assistantId: String,
    viewModel: AssistantMemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (path: String) -> Unit,
) {
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    val name by viewModel.name.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val sceneCard by viewModel.sceneCard.collectAsStateWithLifecycle()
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

    AssistantMemoryContent(
        title = stringResource(R.string.assistant_memory_title, name),
        files = files,
        tab = tab,
        sceneCard = sceneCard,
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
    title: String,
    files: List<MemoryFile>,
    tab: Int,
    sceneCard: MemorySceneCard?,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (path: String) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    snackbarHost: @Composable () -> Unit = {},
) {
    SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.assistant_memory_tab_view),
            stringResource(R.string.assistant_memory_tab_comprehensive),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        horizontalPadding = true,
        snackbarHost = snackbarHost,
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
            CardGroup(title = { Text(stringResource(R.string.assistant_memory_section_scene)) }) {
                if (sceneCard == null) {
                    item(
                        headlineContent = { Text(stringResource(R.string.assistant_memory_scene_empty)) },
                        supportingContent = { Text(stringResource(R.string.assistant_memory_scene_empty_desc)) },
                    )
                } else {
                    item(
                        headlineContent = {
                            Text(
                                text = sceneCard.content.trim(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        },
                    )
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
            title = "记忆 · 阿澈",
            files = listOf(
                MemoryFile(
                    path = "/user-view/用户.md",
                    content = "---\ntitle: 用户\n---\n- 称呼TA为「教授」",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 0,
            sceneCard = MemorySceneCard(
                sessionId = "s1",
                anchorMessageId = "m9",
                content = "---\npresent: 阿澈, 用户\nlocation: 城南咖啡馆\n---\n- 两人约定明晚码头见面",
                createdAt = 1,
            ),
            onTabSelect = {},
            onBack = {},
            onFileClick = {},
            onAddFile = {},
            onOrganize = {},
        )
    }
}
