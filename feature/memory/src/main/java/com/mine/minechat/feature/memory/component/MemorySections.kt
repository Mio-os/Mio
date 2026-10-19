package com.mine.minechat.feature.memory.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 沉淀状态分区（M3方案 §1 M3-5）：running / 上次结果（失败可重试说明）/ 未跑过，
 * + 「立即沉淀」动作行（全局路手动档）。状态文案一处收口 [consolidationStatusText]。
 */
@Composable
internal fun MemoryConsolidationSection(
    status: MemoryConsolidationStatus,
    onOrganize: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.memory_section_consolidation)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.memory_consolidation_status)) },
            supportingContent = { Text(consolidationStatusText(status)) },
        )
        item(
            onClick = onOrganize,
            headlineContent = { Text(stringResource(R.string.memory_consolidation_organize)) },
            supportingContent = { Text(stringResource(R.string.memory_consolidation_organize_desc)) },
        )
    }
}

/** 记忆文件行集（全局/助手两页共用，两次法则上提）：EntityCard 行 + 行尾日期；空态由调用方给。 */
internal fun CardGroupScope.memoryFileItems(
    files: List<MemoryFile>,
    onFileClick: (path: String) -> Unit,
) {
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

@Composable
internal fun consolidationStatusText(status: MemoryConsolidationStatus): String = when {
    status.running -> stringResource(R.string.memory_consolidation_running)
    status.lastRun?.error != null -> stringResource(
        R.string.memory_consolidation_failed,
        status.lastRun!!.error ?: "",
    )
    status.lastRun != null -> stringResource(
        R.string.memory_consolidation_done,
        (status.lastRun?.changedPaths?.size ?: 0) + (status.lastRun?.deletedPaths?.size ?: 0),
    )
    else -> stringResource(R.string.memory_consolidation_never)
}

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun MemoryConsolidationSectionPreview() {
    MineChatTheme {
        MemoryConsolidationSection(status = MemoryConsolidationStatus(), onOrganize = {})
    }
}
