package com.mine.mio.feature.chat.background

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.feature.chat.R
import com.mine.mio.core.designsystem.theme.mioSpacing

// 后台任务弹窗：列表两态——默认分区列表（运行中在前），点行进单条详情
@Composable
internal fun BackgroundJobsDialog(
    jobs: List<BackgroundJobSnapshot>,
    onCancel: (String) -> Unit,
    readOutput: suspend (String) -> String,
    onDismiss: () -> Unit,
) {
    var detailId by remember { mutableStateOf<String?>(null) }
    val detail = jobs.firstOrNull { it.id == detailId }

    // 无焦点弹窗收不到返回键：详情页在场时返回 = 先回列表（否则整窗被宿主关掉）
    androidx.activity.compose.BackHandler(
        enabled = detail != null && com.mine.mio.core.designsystem.component.LocalNavForeground.current,
    ) { detailId = null }

    // 单一稳定弹窗承载列表与详情，避免点击切换时销毁重建两个 Popup 导致闪现；日志区即时占位后局部回填。
    BackgroundDialogScaffold(
        title = stringResource(if (detail != null) R.string.chat_background_job_detail else R.string.chat_background_jobs),
        onDismiss = onDismiss,
    ) {
        if (detail != null) {
            BackgroundJobDetailContent(
                job = detail,
                readOutput = readOutput,
                onBack = { detailId = null },
            )
        } else if (jobs.isEmpty()) {
            EmptyJobsLine()
        } else {
            JobsSection(
                title = stringResource(R.string.chat_background_jobs_running_section),
                rows = jobs.filter { it.state == "running" },
                onCancel = onCancel,
                onOpen = { detailId = it.id },
            )
            JobsSection(
                title = stringResource(R.string.chat_background_jobs_done_section),
                rows = jobs.filter { it.state != "running" },
                onCancel = null,
                onOpen = { detailId = it.id },
            )
        }
    }
}

// 一段作业列表（运行中段带取消钮；空段整段不渲染）
@Composable
private fun JobsSection(
    title: String,
    rows: List<BackgroundJobSnapshot>,
    onCancel: ((String) -> Unit)?,
    onOpen: (BackgroundJobSnapshot) -> Unit,
) {
    if (rows.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        rows.forEach { job ->
            BackgroundWorkRow(
                title = job.title.ifBlank { job.command },
                status = "${jobKindText(job.kind)} · ${jobStateText(job.state)}",
                running = job.state == "running",
                onClick = { onOpen(job) },
                trailing = onCancel?.let { cancel ->
                    { MioTextButton(onClick = { cancel(job.id) }) { Text(stringResource(R.string.chat_background_job_cancel)) } }
                },
            )
        }
    }
}

// 单条作业详情正文：命令、状态、产物与局部加载日志（复用外层同一弹窗容器，不重建 Popup）。
@Composable
private fun BackgroundJobDetailContent(
    job: BackgroundJobSnapshot,
    readOutput: suspend (String) -> String,
    onBack: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        Text(job.title.ifBlank { job.command }, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = "${jobKindText(job.kind)} · ${jobStateText(job.state)} · ${formatElapsed(job)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
        Text(
            text = stringResource(R.string.chat_background_job_started, formatTime(job.startedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
        job.finishedAt?.let {
            Text(
                text = stringResource(R.string.chat_background_job_finished, formatTime(it)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        job.exit?.let {
            Text(
                text = stringResource(R.string.chat_background_job_exit, it),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        job.error?.let {
            Text(
                text = stringResource(R.string.chat_background_job_failed, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }
        if (job.artifacts.isNotEmpty()) {
            Text(stringResource(R.string.chat_background_job_artifacts), style = MaterialTheme.typography.labelMedium)
            SelectionContainer {
                Text(
                    text = job.artifacts.joinToString("\n") { a ->
                        if (a.label.isNotBlank()) "${a.label}：${a.uri}" else a.uri
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (job.state != "running") {
            JobOutput(job.id, readOutput)
        }
    }
    MioTextButton(onClick = onBack) {
        Text(stringResource(R.string.chat_background_job_back))
    }
}

@Composable
private fun JobOutput(jobId: String, readOutput: suspend (String) -> String) {
    val output by produceState<String?>(null, jobId) { value = readOutput(jobId) }
    Text(
        text = stringResource(R.string.chat_background_job_log),
        style = MaterialTheme.typography.labelMedium,
    )
    val text = output
    if (text == null) {
        Text(
            text = stringResource(R.string.chat_background_job_log_loading),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
        return
    }
    SelectionContainer {
        Text(
            text = text.ifEmpty { stringResource(R.string.chat_background_job_log_empty) },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun EmptyJobsLine() {
    Text(
        text = stringResource(R.string.chat_background_jobs_empty),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.textColors.secondary,
        modifier = Modifier.padding(top = MaterialTheme.mioSpacing.s),
    )
}

@Composable
private fun jobKindText(kind: JobKind): String = when (kind) {
    JobKind.SHELL -> stringResource(R.string.chat_background_job_kind_shell)
    JobKind.MCP -> stringResource(R.string.chat_background_job_kind_mcp)
    JobKind.MEDIA -> stringResource(R.string.chat_background_job_kind_media)
}

// 作业状态词（与后台作业协议枚举同名同义）
@Composable
private fun jobStateText(state: String): String = when (state) {
    "running" -> stringResource(R.string.chat_background_job_state_running)
    "finished" -> stringResource(R.string.chat_background_job_state_finished)
    "failed" -> stringResource(R.string.chat_background_job_state_failed)
    else -> stringResource(R.string.chat_background_job_state_cancelled)
}

// 运行时长（运行中 = 至今；终态 = 起止差），秒级粒度够用
private fun formatElapsed(job: BackgroundJobSnapshot): String {
    val end = job.finishedAt ?: System.currentTimeMillis()
    val seconds = ((end - job.startedAt) / 1000).toInt().coerceAtLeast(0)
    return if (seconds < 60) {
        "${seconds}s"
    } else {
        "${seconds / 60}m${seconds % 60}s"
    }
}
