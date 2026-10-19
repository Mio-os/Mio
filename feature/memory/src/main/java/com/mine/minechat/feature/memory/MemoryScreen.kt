package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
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
 * 记忆总览页（方案 §3.9 + M2方案 M2-4，SettingsPage 骨架）：四分区——当前助手记忆（选中助手决定，
 * 点行进编辑页）/ 全局记忆 / 当前会话现场卡（预览 + 手动整理）/ 做梦状态（最近一次运行 + 失败重试）。
 */
@Composable
fun MemoryScreen(
    viewModel: MemoryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onFileClick: (path: String, scope: String) -> Unit,
) {
    val assistantFiles by viewModel.assistantFiles.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val sceneCard by viewModel.sceneCard.collectAsStateWithLifecycle()
    val dreamStatus by viewModel.dreamStatus.collectAsStateWithLifecycle()

    MemoryScreenContent(
        assistantFiles = assistantFiles,
        files = files,
        sceneCard = sceneCard,
        dreamStatus = dreamStatus,
        onBack = onBack,
        onFileClick = onFileClick,
        onOrganizeAssistant = viewModel::organizeAssistant,
        onOrganizeSession = viewModel::organize,
        onOrganizeGlobal = viewModel::organize,
    )
}

@Composable
private fun MemoryScreenContent(
    assistantFiles: List<MemoryFile>,
    files: List<MemoryFile>,
    sceneCard: MemorySceneCard?,
    dreamStatus: MemoryDreamStatus,
    onBack: () -> Unit,
    onFileClick: (path: String, scope: String) -> Unit,
    onOrganizeAssistant: () -> Unit,
    onOrganizeSession: (Boolean) -> Unit,
    onOrganizeGlobal: (Boolean) -> Unit,
) {
    SettingsPage(title = stringResource(R.string.memory_title), onBack = onBack) {
        CardGroup(title = { Text(stringResource(R.string.memory_section_assistant)) }) {
            if (assistantFiles.isEmpty()) {
                item(
                    headlineContent = { Text(stringResource(R.string.memory_assistant_empty)) },
                    supportingContent = { Text(stringResource(R.string.memory_assistant_empty_desc)) },
                )
            } else {
                assistantFiles.forEach { file -> memoryFileItem(file) { onFileClick(file.path, "assistant") } }
                item(
                    onClick = onOrganizeAssistant,
                    headlineContent = { Text(stringResource(R.string.memory_assistant_organize)) },
                    supportingContent = { Text(stringResource(R.string.memory_assistant_organize_desc)) },
                )
            }
        }
        CardGroup(title = { Text(stringResource(R.string.memory_section_files)) }) {
            if (files.isEmpty()) {
                item(
                    headlineContent = { Text(stringResource(R.string.memory_files_empty)) },
                    supportingContent = { Text(stringResource(R.string.memory_files_empty_desc)) },
                )
            } else {
                files.forEach { file -> memoryFileItem(file) { onFileClick(file.path, "global") } }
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

/** 文件行（两分区共用形态：点行进编辑页，行尾日期）。 */
private fun CardGroupScope.memoryFileItem(
    file: MemoryFile,
    onClick: () -> Unit,
) {
    item(
        onClick = onClick,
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

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun MemoryScreenPreview() {
    MineChatTheme {
        MemoryScreenContent(
            assistantFiles = listOf(
                MemoryFile(
                    path = "/characters/背景.md",
                    content = "---\nname: 背景\n---\n\n- 已互坦身世",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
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
            onFileClick = { _, _ -> },
            onOrganizeAssistant = {},
            onOrganizeSession = {},
            onOrganizeGlobal = {},
        )
    }
}
