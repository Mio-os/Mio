package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// 沉淀历史 run 列表（记忆页历史弹窗 + 聊天页后台中心沉淀弹窗共用）：
// 逐条「时间 + 更新 n 处/无变更/失败 + 耗时 + token」；空列表不渲染任何占位，空态归调用方。
@Composable
fun MemoryRunList(runs: List<MemoryConsolidationRun>, modifier: Modifier = Modifier) {
    Column(modifier) {
        runs.forEachIndexed { index, run ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            MemoryRunRow(run)
        }
    }
}

@Composable
private fun MemoryRunRow(run: MemoryConsolidationRun) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = run.finishedAt.toDateTimeString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        val changes = run.changedFiles.size + run.deletedFiles.size
        val line = when {
            run.error != null -> stringResource(R.string.memory_run_failed, run.error ?: "")
            changes > 0 -> stringResource(R.string.memory_run_changed, changes, run.durationMs.formatDuration())
            else -> stringResource(R.string.memory_run_no_change, run.durationMs.formatDuration())
        }
        Text(
            text = run.usage?.let { usage ->
                "$line · ${usage.promptTokens.formatTokens()}+${usage.completionTokens.formatTokens()} tok"
            } ?: line,
            style = MaterialTheme.typography.bodySmall,
            color = if (run.error != null) MaterialTheme.textColors.danger else MaterialTheme.textColors.primary,
        )
    }
}

private val dateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun Long.toDateTimeString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime().format(dateTimeFormatter)

// 耗时格式化：<1s 显「<1 秒」，≥1 分钟显分秒。
private fun Long.formatDuration(): String {
    val seconds = this / 1000.0
    return when {
        seconds < 1.0 -> "<1 秒"
        seconds < 60.0 -> "${(seconds * 10).toLong() / 10.0} 秒"
        else -> "${seconds.toInt() / 60} 分 ${seconds.toInt() % 60} 秒"
    }
}

// token 紧凑显示（≥1k 显一位小数 k）。
private fun Int.formatTokens(): String =
    if (this >= 1000) "${(this / 100.0).toLong() / 10.0}k" else toString()

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun MemoryRunListPreview() {
    MineChatTheme {
        MemoryRunList(
            runs = listOf(
                MemoryConsolidationRun(
                    scope = MemoryScope(MemoryScopeType.SESSION, "s"),
                    finishedAt = System.currentTimeMillis() - 5 * 60 * 1000,
                    changedFiles = listOf("背景", "用户"),
                    durationMs = 34_500,
                ),
                MemoryConsolidationRun(
                    scope = MemoryScope(MemoryScopeType.SESSION, "s"),
                    finishedAt = System.currentTimeMillis() - 3600_000,
                    error = "网络超时",
                    durationMs = 2_000,
                ),
            ),
        )
    }
}
