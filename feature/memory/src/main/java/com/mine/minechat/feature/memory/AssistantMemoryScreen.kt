package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import org.koin.androidx.compose.koinViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 助手记忆页（M3方案 §1 M3-4，入口 = 助手详情页·功能配置第三项）：三分区——
 * 该角色的记忆文件（点行进编辑页，scope/assistantId 由路由钉死）/ 整理动作行 / 当前会话现场卡预览。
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
    val sceneCard by viewModel.sceneCard.collectAsStateWithLifecycle()

    AssistantMemoryContent(
        title = stringResource(R.string.assistant_memory_title, name),
        files = files,
        sceneCard = sceneCard,
        onBack = onBack,
        onFileClick = onFileClick,
        onOrganize = viewModel::organize,
    )
}

@Composable
private fun AssistantMemoryContent(
    title: String,
    files: List<MemoryFile>,
    sceneCard: MemorySceneCard?,
    onBack: () -> Unit,
    onFileClick: (path: String) -> Unit,
    onOrganize: () -> Unit,
) {
    SettingsPage(title = title, onBack = onBack) {
        CardGroup(title = { Text(stringResource(R.string.assistant_memory_section_files)) }) {
            if (files.isEmpty()) {
                item(
                    headlineContent = { Text(stringResource(R.string.assistant_memory_files_empty)) },
                    supportingContent = { Text(stringResource(R.string.assistant_memory_files_empty_desc)) },
                )
            } else {
                files.forEach { file ->
                    item(
                        onClick = { onFileClick(file.path) },
                        leadingContent = { EntityIcon(name = file.title) },
                        headlineContent = { Text(file.title) },
                        supportingContent = { Text(file.path) },
                        trailingContent = {
                            Text(
                                text = file.updatedAt.toDateString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        },
                    )
                }
                item(
                    onClick = onOrganize,
                    headlineContent = { Text(stringResource(R.string.assistant_memory_organize)) },
                    supportingContent = { Text(stringResource(R.string.assistant_memory_organize_desc)) },
                )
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

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun AssistantMemoryScreenPreview() {
    MineChatTheme {
        AssistantMemoryContent(
            title = "记忆 · 阿澈",
            files = listOf(
                MemoryFile(
                    path = "/characters/背景.md",
                    content = "---\ntitle: 背景\n---\n\n- 已互坦身世",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            sceneCard = MemorySceneCard(
                sessionId = "s1",
                anchorMessageId = "m9",
                content = "---\npresent: 阿澈, 用户\nlocation: 城南咖啡馆\n---\n- 两人约定明晚码头见面",
                createdAt = 1,
            ),
            onBack = {},
            onFileClick = {},
            onOrganize = {},
        )
    }
}
