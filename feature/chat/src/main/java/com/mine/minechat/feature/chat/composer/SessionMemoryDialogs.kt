package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.feature.chat.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 会话记忆两弹窗（chat 自持内聚——feature 间禁依赖，不复用 feature:memory 的弹窗件）：
 * [SessionCreateFileDialog] 新建（/notes/ 前缀）+ [SessionHistoryDialog] 沉淀历史（状态 + run 列表 + 清空）。
 */
@Composable
internal fun SessionCreateFileDialog(
    label: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_memory_create_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text(stringResource(R.string.session_memory_create_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.session_memory_cancel)) }
        },
    )
}

@Composable
internal fun SessionHistoryDialog(
    viewModel: SessionMemoryViewModel,
    onDismiss: () -> Unit,
) {
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    SessionHistoryDialogContent(
        status = status,
        runs = runs,
        onClear = viewModel::clearHistory,
        onDismiss = onDismiss,
    )
}

@Composable
private fun SessionHistoryDialogContent(
    status: MemoryConsolidationStatus,
    runs: List<MemoryConsolidationRun>,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_memory_history_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = sessionStatusText(status),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.height(8.dp))
                if (runs.isEmpty()) {
                    Text(stringResource(R.string.session_memory_history_empty))
                } else {
                    runs.forEachIndexed { index, run ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        HistoryRunRow(run)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.session_memory_history_close)) }
        },
        dismissButton = if (runs.isNotEmpty()) {
            { TextButton(onClick = onClear) { Text(stringResource(R.string.session_memory_history_clear)) } }
        } else null,
    )
}

@Composable
private fun HistoryRunRow(run: MemoryConsolidationRun) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = run.finishedAt.toDateTimeString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        val changes = run.changedFiles.size + run.deletedFiles.size
        val line = when {
            run.error != null -> stringResource(R.string.session_memory_history_failed, run.error ?: "")
            changes > 0 -> stringResource(R.string.session_memory_history_changed, changes, run.durationMs.formatDuration())
            else -> stringResource(R.string.session_memory_history_no_change, run.durationMs.formatDuration())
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
private fun sessionStatusText(status: MemoryConsolidationStatus): String {
    val progress = status.progress
    return when {
        status.running -> if (progress != null) {
            stringResource(R.string.session_memory_status_running_progress, progress)
        } else {
            stringResource(R.string.session_memory_status_running)
        }
        status.lastRun?.error != null -> stringResource(R.string.session_memory_status_failed, status.lastRun!!.error ?: "")
        status.lastRun != null -> stringResource(
            R.string.session_memory_status_done,
            (status.lastRun?.changedFiles?.size ?: 0) + (status.lastRun?.deletedFiles?.size ?: 0),
        )
        else -> stringResource(R.string.session_memory_status_never)
    }
}

private val dateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun Long.toDateTimeString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime().format(dateTimeFormatter)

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
private fun SessionHistoryDialogContentPreview() {
    MineChatTheme {
        SessionHistoryDialogContent(
            status = MemoryConsolidationStatus(),
            runs = listOf(
                MemoryConsolidationRun(
                    scope = MemoryScope(MemoryScopeType.SESSION, "s1"),
                    finishedAt = System.currentTimeMillis() - 5 * 60 * 1000,
                    fullReview = false,
                    changedFiles = listOf("本局约定", "背景"),
                    deletedFiles = emptyList(),
                    durationMs = 18_200,
                ),
                MemoryConsolidationRun(
                    scope = MemoryScope(MemoryScopeType.SESSION, "s1"),
                    finishedAt = System.currentTimeMillis() - 3600_000,
                    fullReview = false,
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
