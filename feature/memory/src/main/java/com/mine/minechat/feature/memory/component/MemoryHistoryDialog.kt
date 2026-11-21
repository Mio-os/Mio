package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.MemorySessionList
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.feature.memory.R

private val historyHeight = 360.dp
private val historyGap = 8.dp

@Composable
internal fun MemoryHistoryDialog(
    status: MemoryConsolidationStatus,
    sessions: List<ChatSession>,
    content: LazyListScope.() -> Unit = {},
    onOpenSession: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.memory_history_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = historyHeight)) {
                item {
                    Text(
                        text = consolidationStatusText(status),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.tertiary,
                    )
                    Spacer(Modifier.height(historyGap))
                }
                content()
                if (sessions.isNotEmpty()) item {
                    MemorySessionList(sessions = sessions, onOpen = onOpenSession,
                        emptyText = stringResource(R.string.memory_history_empty))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.memory_history_close)) }
        },
    )
}

@Composable
internal fun consolidationStatusText(status: MemoryConsolidationStatus): String {
    val progress = status.progress
    return when {
        status.running -> if (progress != null) {
            stringResource(R.string.memory_consolidation_running_progress, progress)
        } else {
            stringResource(R.string.memory_consolidation_running)
        }
        status.lastRun?.error != null -> stringResource(
            R.string.memory_consolidation_failed,
            status.lastRun!!.error ?: "",
        )
        // 跳过 ≠ 无变更：真实原因上屏（无待整理内容等），不再伪装成完成
        status.lastRun?.skippedReason != null -> stringResource(
            R.string.memory_consolidation_skipped,
            status.lastRun?.skippedReason ?: "",
        )
        status.lastRun != null -> stringResource(
            R.string.memory_consolidation_done,
            (status.lastRun?.changedFiles?.size ?: 0) + (status.lastRun?.deletedFiles?.size ?: 0),
        )
        else -> stringResource(R.string.memory_consolidation_never)
    }
}

@Preview(showBackground = true)
@Composable
private fun MemoryHistoryDialogPreview() {
    MineChatTheme {
        MemoryHistoryDialog(
            status = MemoryConsolidationStatus(),
            sessions = listOf(
                ChatSession(id = "m1", title = "记忆沉淀", updatedAt = 1_700_000_000_000),
                ChatSession(id = "m2", title = "记忆沉淀", updatedAt = 1_699_900_000_000),
            ),
            onOpenSession = {},
            onDismiss = {},
        )
    }
}
