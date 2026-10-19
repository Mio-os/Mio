package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryDreamStatus
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.feature.memory.R

/**
 * 会话现场卡分区（方案 §3.9）：卡内容预览（等宽小字）+「整理本会话」手动触发行。
 * 无选中会话 / 尚无卡 = 占位说明行（解释这层是做梦自动维护的）。
 */
@Composable
internal fun MemorySceneSection(
    sceneCard: MemorySceneCard?,
    onOrganize: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.memory_section_scene)) }) {
        if (sceneCard == null) {
            item(
                headlineContent = { Text(stringResource(R.string.memory_scene_empty)) },
                supportingContent = { Text(stringResource(R.string.memory_scene_empty_desc)) },
            )
        } else {
            item(
                headlineContent = { Text(stringResource(R.string.memory_scene_card_title)) },
                supportingContent = {
                    Text(
                        text = sceneCard.content.trim().take(280).ifEmpty { stringResource(R.string.memory_scene_placeholder) },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                },
            )
            item(
                onClick = onOrganize,
                headlineContent = { Text(stringResource(R.string.memory_scene_organize)) },
                supportingContent = { Text(stringResource(R.string.memory_scene_organize_desc)) },
            )
        }
    }
}

/** 做梦状态分区：最近一次运行（错误可读 + 失败重试行）+ 立即整理行。 */
@Composable
internal fun MemoryDreamSection(
    status: MemoryDreamStatus,
    onOrganize: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.memory_section_dream)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.memory_dream_status)) },
            supportingContent = {
                Text(
                    text = dreamStatusText(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.lastRun?.error != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
        )
        item(
            onClick = onOrganize,
            headlineContent = { Text(stringResource(R.string.memory_dream_organize)) },
            supportingContent = { Text(stringResource(R.string.memory_dream_organize_desc)) },
        )
    }
}

@Composable
private fun dreamStatusText(status: MemoryDreamStatus): String = when {
    status.running -> stringResource(R.string.memory_dream_running)
    status.lastRun?.error != null -> stringResource(R.string.memory_dream_failed, status.lastRun!!.error!!)
    status.lastRun != null -> stringResource(
        R.string.memory_dream_done,
        status.lastRun!!.changedPaths.size + status.lastRun!!.deletedPaths.size,
    )
    else -> stringResource(R.string.memory_dream_never)
}

@Preview(showBackground = true)
@Composable
private fun MemorySectionsPreview() {
    MineChatTheme {
        MemorySceneSection(sceneCard = null, onOrganize = {})
        MemoryDreamSection(status = MemoryDreamStatus(), onOrganize = {})
    }
}
