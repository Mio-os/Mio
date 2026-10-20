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
import com.mine.minechat.core.model.MemoryFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 记忆文件行集（全局/助手/会话三处复用，两次法则上提）：EntityCard 行 + 行尾日期；空态由调用方给。
 * 沉淀状态分区已撤（M3 后演进：状态/历史收进 MemoryHistoryDialog，页面 body 只放记忆）。
 */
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

private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun Long.toDateString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Preview(showBackground = true)
@Composable
private fun MemoryFileItemsPreview() {
    MineChatTheme {
        CardGroup {
            memoryFileItems(
                files = listOf(
                    MemoryFile(
                        path = "/profile/饮食.md",
                        content = "---\ntitle: 饮食\n---\n- 不吃香菜",
                        updatedAt = System.currentTimeMillis(),
                    ),
                ),
                onFileClick = {},
            )
        }
    }
}
