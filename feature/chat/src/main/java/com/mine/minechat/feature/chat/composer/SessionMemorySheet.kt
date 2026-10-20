package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

/**
 * 会话记忆 sheet（3 级 × 2 栏模型的会话级，入口 = 聊天配置面板「记忆」块）：
 * 标题「记忆」+ 右侧三钮 [History=沉淀历史][⟳=立即沉淀本会话][+ = 新建页签前缀文件]；
 * body + 底部两栏页签「用户画像（默认）/ 综合记忆」——跟全局/助手级同构；
 * 空态一行「暂无记忆」不画气泡。
 */
@Composable
internal fun SessionMemorySheet(
    show: Boolean,
    viewModel: SessionMemoryViewModel = koinViewModel(),
    onDismiss: () -> Unit,
) {
    if (!show) return
    val files by viewModel.files.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = remember { AppSnackbarState() }
    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    if (showCreate) {
        SessionCreateFileDialog(
            label = stringResource(
                if (tab == 0) R.string.session_memory_create_label_profile
                else R.string.session_memory_create_label_notes,
            ),
            onConfirm = { viewModel.createFile(it); showCreate = false },
            onDismiss = { showCreate = false },
        )
    }
    if (showHistory) {
        SessionHistoryDialog(viewModel = viewModel, onDismiss = { showHistory = false })
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        SessionMemoryContent(
            files = files,
            tab = tab,
            onTabSelect = viewModel::onTabSelect,
            onShowHistory = { showHistory = true },
            onAddFile = { showCreate = true },
            onOrganize = viewModel::organize,
            snackbarHost = { AppSnackbarHost(snackbarState) },
        )
    }
}

@Composable
private fun SessionMemoryContent(
    files: List<MemoryFile>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onShowHistory: () -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    snackbarHost: @Composable () -> Unit = {},
) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.session_memory_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onShowHistory) {
                Icon(AppIcons.History, contentDescription = stringResource(R.string.session_memory_history_title))
            }
            IconButton(onClick = onOrganize) {
                Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.session_memory_organize))
            }
            IconButton(onClick = onAddFile) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.session_memory_create_title))
            }
        }
        snackbarHost()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp),
        ) {
            // 3 级 × 2 栏：tab0 用户画像（PROFILE）；tab1 综合记忆（COMPREHENSIVE）——按 category 列过滤
            val profileTab = tab == 0
            val shown = files.filter { (it.category == MemoryCategory.PROFILE) == profileTab }
            if (shown.isEmpty()) {
                Text(
                    text = stringResource(R.string.session_memory_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 14.dp, bottom = 8.dp),
                )
            } else {
                CardGroup {
                    shown.forEach { file ->
                        item(
                            headlineContent = { Text(file.name) },
                            supportingContent = if (file.description.isBlank()) null else {
                                { Text(file.description) }
                            },
                        )
                    }
                }
            }
        }
        SessionMemoryTabs(tab = tab, onSelect = onTabSelect)
    }
}

/** 底部两栏页签（用户画像 / 综合记忆），三级同构导航。 */
@Composable
private fun SessionMemoryTabs(tab: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val tabs = listOf(
            R.string.session_memory_tab_profile,
            R.string.session_memory_tab_comprehensive,
        )
        tabs.forEachIndexed { index, label ->
            val selected = tab == index
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (selected) {
                            Modifier.background(MaterialTheme.colorScheme.primary)
                        } else {
                            Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        },
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SessionMemoryContentPreview() {
    MineChatTheme {
        SessionMemoryContent(
            files = listOf(
                MemoryFile(
                    category = MemoryCategory.COMPREHENSIVE,
                    name = "本局约定",
                    content = "---\nname: 本局约定\n---\n- 明晚码头见面",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            tab = 1,
            onTabSelect = {},
            onShowHistory = {},
            onAddFile = {},
            onOrganize = {},
        )
    }
}
