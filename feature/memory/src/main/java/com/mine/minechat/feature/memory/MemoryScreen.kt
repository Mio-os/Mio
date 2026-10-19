package com.mine.minechat.feature.memory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryDreamStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.feature.memory.component.MemoryDreamSection
import com.mine.minechat.feature.memory.component.MemorySceneSection
import org.koin.androidx.compose.koinViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 记忆总览页（方案 §3.9，SettingsPage 骨架）：三分区——全局记忆文件（点行进编辑页）/
 * 当前会话现场卡（预览 + 手动整理）/ 做梦状态（最近一次运行 + 失败重试 + 立即整理）。
 */
@Composable
fun MemoryScreen(
    viewModel: MemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (String) -> Unit = {},
) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    val sceneCard by viewModel.sceneCard.collectAsStateWithLifecycle()
    val dreamStatus by viewModel.dreamStatus.collectAsStateWithLifecycle()

    MemoryScreenContent(
        files = files,
        sceneCard = sceneCard,
        dreamStatus = dreamStatus,
        onBack = onBack,
        onFileClick = onFileClick,
        onOrganizeSession = viewModel::organize,
        onOrganizeGlobal = viewModel::organize,
    )
}

@Composable
private fun MemoryScreenContent(
    files: List<MemoryFile>,
    sceneCard: MemorySceneCard?,
    dreamStatus: MemoryDreamStatus,
    onBack: () -> Unit,
    onFileClick: (String) -> Unit,
    onOrganizeSession: (Boolean) -> Unit,
    onOrganizeGlobal: (Boolean) -> Unit,
) {
    SettingsPage(title = stringResource(R.string.memory_title), onBack = onBack) {
        CardGroup(title = { Text(stringResource(R.string.memory_section_files)) }) {
            if (files.isEmpty()) {
                item(
                    headlineContent = { Text(stringResource(R.string.memory_files_empty)) },
                    supportingContent = { Text(stringResource(R.string.memory_files_empty_desc)) },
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
            }
        }
        MemorySceneSection(
            sceneCard = sceneCard,
            onOrganize = { onOrganizeSession(true) },
        )
        MemoryDreamSection(
            status = dreamStatus,
            onOrganize = { onOrganizeGlobal(false) },
        )
    }
}

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        MemoryScreenContent(
            files = listOf(
                MemoryFile(
                    path = "/profile.md",
                    content = "---\nname: profile\n---\n\n- 不吃香菜",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            sceneCard = null,
            dreamStatus = MemoryDreamStatus(),
            onBack = {},
            onFileClick = {},
            onOrganizeSession = {},
            onOrganizeGlobal = {},
        )
    }
}
