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
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryConsolidationSection
import com.mine.minechat.feature.memory.component.memoryFileItems
import org.koin.androidx.compose.koinViewModel

/**
 * 设置页·全局记忆（M3方案 §1 M3-5）：底部两页签「用户画像（默认）/ 综合记忆」（知识库详情页同款骨架）；
 * 顶栏右上「+」= 新建当前页签前缀的记忆文件；其左重试形按钮 = 手动沉淀（全局路手动档，任何页签可用）；
 * 页尾 = 沉淀状态区。导出入口已撤（VM zip 逻辑保留待用）。
 */
@Composable
fun MemoryScreen(
    viewModel: MemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (path: String) -> Unit,
) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = remember { AppSnackbarState() }

    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    if (showCreateDialog) {
        CreateFileDialog(
            label = stringResource(
                if (tab == 1) R.string.memory_create_file_label_world
                else R.string.memory_create_file_label_profile,
            ),
            onConfirm = { name ->
                viewModel.createFile(name)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    MemoryScreenContent(
        files = files,
        tab = tab,
        status = status,
        onTabSelect = viewModel::onTabSelect,
        onBack = onBack,
        onFileClick = onFileClick,
        onAddFile = { showCreateDialog = true },
        onOrganize = viewModel::organize,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}

@Composable
private fun MemoryScreenContent(
    files: List<MemoryFile>,
    tab: Int,
    status: MemoryConsolidationStatus,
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
            stringResource(R.string.memory_tab_profile),
            stringResource(R.string.memory_tab_world),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        horizontalPadding = true,
        snackbarHost = snackbarHost,
        topBarActions = {
            IconButton(onClick = onOrganize) {
                Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.memory_consolidation_organize))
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
            val worldTab = tab == 1
            val shown = files.filter { (it.path.startsWith("/world/")) == worldTab }
            CardGroup {
                if (shown.isEmpty()) {
                    item(
                        headlineContent = { Text(stringResource(R.string.memory_files_empty)) },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (worldTab) R.string.memory_world_empty_desc
                                    else R.string.memory_profile_empty_desc,
                                ),
                            )
                        },
                    )
                } else {
                    memoryFileItems(files = shown, onFileClick = onFileClick)
                }
            }
            MemoryConsolidationSection(status = status, onOrganize = onOrganize)
        }
    }
}

/** 新建弹窗件 = component/MemoryCreateFileDialog.kt（守 Screen 200 软门拆出）。 */

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        MemoryScreenContent(
            files = listOf(
                MemoryFile(
                    path = "/profile/饮食.md",
                    content = "---\ntitle: 饮食\n---\n- 不吃香菜",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 0,
            status = MemoryConsolidationStatus(),
            onTabSelect = {},
            onBack = {},
            onFileClick = {},
            onAddFile = {},
            onOrganize = {},
        )
    }
}
