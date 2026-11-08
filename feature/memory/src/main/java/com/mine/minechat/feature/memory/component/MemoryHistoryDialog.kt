package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

// 沉淀会话弹窗（全局/助手/会话三记忆页共用，2026-11-09 面板分家）：
// 状态行 + 该域的 MEMORY 子会话平铺列表（点行进子会话页看过程/续话）；空列表显空态。
// run 账本行退役——过程即会话，账本只喂状态行；run 行 24h TTL 自清。
@Composable
internal fun MemoryHistoryDialog(
    status: MemoryConsolidationStatus,
    sessions: List<ChatSession>,
    onOpenSession: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.memory_history_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = consolidationStatusText(status),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.tertiary,
                )
                Spacer(Modifier.height(8.dp))
                MemorySessionList(
                    sessions = sessions,
                    onOpen = onOpenSession,
                    emptyText = stringResource(R.string.memory_history_empty),
                )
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
