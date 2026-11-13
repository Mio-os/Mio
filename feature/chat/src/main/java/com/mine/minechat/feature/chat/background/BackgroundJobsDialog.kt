package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.tool.BackgroundJobSnapshot
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

// 后台任务弹窗：列表两态——默认分区列表（运行中在前），点行进单条详情
@Composable
internal fun BackgroundJobsDialog(onDismiss: () -> Unit) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    var detail by remember { mutableStateOf<BackgroundJobSnapshot?>(null) }

    // 无焦点弹窗收不到返回键：详情页在场时返回 = 先回列表（否则整窗被宿主关掉）
    androidx.activity.compose.BackHandler(enabled = detail != null) { detail = null }

    detail?.let { job ->
        BackgroundJobDetailDialog(job = job, onBack = { detail = null }, onDismiss = onDismiss)
        return
    }

    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_background_jobs),
        onDismiss = onDismiss,
    ) {
        if (jobs.isEmpty()) {
            EmptyJobsLine()
        } else {
            JobsSection(
                title = stringResource(R.string.chat_background_jobs_running_section),
                rows = jobs.filter { it.state == "running" },
                onCancel = viewModel::cancelJob,
                onOpen = { detail = it },
            )
            JobsSection(
                title = stringResource(R.string.chat_background_jobs_done_section),
                rows = jobs.filter { it.state != "running" },
                onCancel = null,
                onOpen = { detail = it },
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
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        CardGroup {
            rows.forEach { job ->
                item(
                    onClick = { onOpen(job) },
                    headlineContent = {
                        Text(job.command, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        Text(
                            text = jobStateText(job.state) + " · " + formatElapsed(job),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        if (onCancel != null) {
                            TextButton(onClick = { onCancel(job.id) }) {
                                Text(stringResource(R.string.chat_background_job_cancel))
                            }
                        }
                    },
                )
            }
        }
    }
}

// 单条作业详情：命令全文 + 状态 + 起止 + 退出码/失败原因 + 输出文件落点
@Composable
private fun BackgroundJobDetailDialog(
    job: BackgroundJobSnapshot,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_background_job_detail),
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            Text(job.command, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = jobStateText(job.state) + " · " + formatElapsed(job),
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
            Text(
                text = stringResource(R.string.chat_background_job_log, job.id),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.chat_background_job_back))
        }
    }
}

@Composable
private fun EmptyJobsLine() {
    Text(
        text = stringResource(R.string.chat_background_jobs_empty),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.textColors.secondary,
        modifier = Modifier.padding(top = Dimens.spacingS),
    )
}

// 作业状态词（与 workenv 引擎枚举同名同义）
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
