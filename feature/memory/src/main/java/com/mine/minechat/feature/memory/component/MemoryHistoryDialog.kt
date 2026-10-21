package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.feature.memory.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 沉淀历史弹窗（M3 后演进·用户拍板，全局/助手两页共用）：这个域、这条沉淀路的历史与状态。
 * 状态行（四态文案一处收口）+ run 历史列表（时间 / 成败 / 变更数 / 耗时）+ 清空历史；
 * body 状态区撤出页面后，这里是状态唯一出口。
 */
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
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.height(8.dp))
                if (runs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.memory_history_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    runs.forEachIndexed { index, run ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        RunRow(run)
                    }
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
private fun RunRow(run: MemoryConsolidationRun) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = run.finishedAt.toDateTimeString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        val changes = run.changedFiles.size + run.deletedFiles.size
        val line = when {
            run.error != null -> stringResource(R.string.memory_history_failed, run.error ?: "")
            changes > 0 -> stringResource(R.string.memory_history_changed, changes, run.durationMs.formatDuration())
            else -> stringResource(R.string.memory_history_no_change, run.durationMs.formatDuration())
        }
        Text(
            text = run.usage?.let { usage ->
                "$line · ${usage.promptTokens.formatTokens()}+${usage.completionTokens.formatTokens()} tok"
            } ?: line,
            style = MaterialTheme.typography.bodySmall,
            color = if (run.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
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
        status.lastRun != null -> stringResource(
            R.string.memory_consolidation_done,
            (status.lastRun?.changedFiles?.size ?: 0) + (status.lastRun?.deletedFiles?.size ?: 0),
        )
        else -> stringResource(R.string.memory_consolidation_never)
    }
}

private val dateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun Long.toDateTimeString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime().format(dateTimeFormatter)

/** 耗时：<1s 显「&lt;1 秒」，≥1 分钟显分秒。 */
private fun Long.formatDuration(): String {
    val seconds = this / 1000.0
    return when {
        seconds < 1.0 -> "<1 秒"
        seconds < 60.0 -> "${(seconds * 10).toLong() / 10.0} 秒"
        else -> "${seconds.toInt() / 60} 分 ${seconds.toInt() % 60} 秒"
    }
}

/** token 紧凑显示（≥1k 显一位小数 k，对齐统计栏 compactNumber 观感）。 */
private fun Int.formatTokens(): String =
    if (this >= 1000) "${(this / 100.0).toLong() / 10.0}k" else toString()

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
