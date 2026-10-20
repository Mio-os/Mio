package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

/**
 * 会话记忆 sheet（三级同构「记忆」第三级，入口 = 聊天配置面板「记忆」块）：
 * 标题「记忆」+ 左侧历史弹窗钮 + 右侧「+」新建（/notes/）与重试形「立即沉淀本会话」；
 * body = 当前会话现场卡（最新版）+ 本会话文件列表。看的就是当前这个会话的记忆。
 */
@Composable
internal fun SessionMemorySheet(
    show: Boolean,
    viewModel: SessionMemoryViewModel = koinViewModel(),
    onDismiss: () -> Unit,
) {
    if (!show) return
    val sessionId by viewModel.sessionId.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val sceneCard by viewModel.sceneCard.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    // 每次打开 / 换会话刷现场卡（最新版快照）
    LaunchedEffect(sessionId) { viewModel.refreshCard() }

    val snackbarState = remember { AppSnackbarState() }
    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    if (showCreate) {
        SessionCreateFileDialog(onConfirm = { viewModel.createFile(it); showCreate = false }, onDismiss = { showCreate = false })
    }
    if (showHistory) {
        SessionHistoryDialog(viewModel = viewModel, onDismiss = { showHistory = false })
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        SessionMemoryContent(
            files = files,
            sceneCard = sceneCard,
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
    sceneCard: MemorySceneCard?,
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
            IconButton(onClick = onShowHistory) {
                Icon(AppIcons.History, contentDescription = stringResource(R.string.session_memory_history_title))
            }
            Text(stringResource(R.string.session_memory_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onAddFile) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.session_memory_create_title))
            }
            IconButton(onClick = onOrganize) {
                Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.session_memory_organize))
            }
        }
        snackbarHost()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CardGroup(title = { Text(stringResource(R.string.session_memory_scene_section)) }) {
                if (sceneCard == null) {
                    item(
                        headlineContent = { Text(stringResource(R.string.session_memory_scene_empty)) },
                        supportingContent = { Text(stringResource(R.string.session_memory_scene_empty_desc)) },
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
            CardGroup(title = { Text(stringResource(R.string.session_memory_files_section)) }) {
                if (files.isEmpty()) {
                    item(
                        headlineContent = { Text(stringResource(R.string.session_memory_files_empty)) },
                        supportingContent = { Text(stringResource(R.string.session_memory_files_empty_desc)) },
                    )
                } else {
                    files.forEach { file ->
                        item(
                            headlineContent = { Text(file.title) },
                            supportingContent = { Text(file.path) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.padding(bottom = 12.dp))
    }
}

@Preview(showBackground = true)
@Composable
private fun SessionMemoryContentPreview() {
    com.mine.minechat.core.designsystem.theme.MineChatTheme {
        SessionMemoryContent(
        files = listOf(
            MemoryFile(
                path = "/notes/本局约定.md",
                content = "---\ntitle: 本局约定\n---\n- 明晚码头见面",
                updatedAt = System.currentTimeMillis(),
            ),
        ),
        sceneCard = MemorySceneCard(
            sessionId = "s1",
            anchorMessageId = "m9",
            content = "---\npresent: 阿澈, 用户\nlocation: 城南咖啡馆\n---\n- 两人约定明晚码头见面",
            createdAt = 1,
        ),
        onShowHistory = {},
        onAddFile = {},
        onOrganize = {},
        )
    }
}
