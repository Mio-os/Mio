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
import com.mine.minechat.core.designsystem.component.MemoryRunList
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.feature.memory.R

// 沉淀历史弹窗（全局/助手页共用）：状态行 + run 历史列表 + 清空历史。
@Composable
internal fun MemoryHistoryDialog(
    status: MemoryConsolidationStatus,
    runs: List<MemoryConsolidationRun>,
    onClear: () -> Unit,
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
                if (runs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.memory_history_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    MemoryRunList(runs)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.memory_history_close)) }
        },
        dismissButton = if (runs.isNotEmpty()) {
            {
                TextButton(onClick = onClear) { Text(stringResource(R.string.memory_history_clear)) }
            }
        } else null,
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
            runs = listOf(
                MemoryConsolidationRun(
                    scope = MemoryScope(MemoryScopeType.GLOBAL, ""),
                    finishedAt = System.currentTimeMillis() - 5 * 60 * 1000,
                    fullReview = true,
                    changedFiles = listOf("背景", "用户"),
                    deletedFiles = emptyList(),
                    durationMs = 34_500,
                ),
                MemoryConsolidationRun(
                    scope = MemoryScope(MemoryScopeType.GLOBAL, ""),
                    finishedAt = System.currentTimeMillis() - 3600_000,
                    fullReview = true,
                    changedFiles = emptyList(),
                    deletedFiles = emptyList(),
                    error = "网络超时",
                    durationMs = 2_000,
                ),
            ),
            onClear = {},
            onDismiss = {},
        )
    }
}
