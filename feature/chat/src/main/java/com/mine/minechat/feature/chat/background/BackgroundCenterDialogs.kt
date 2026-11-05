package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

// 二级弹窗高度帽：列表超长在弹窗内滚动，不铺满全屏
private val dialogMaxHeight = 420.dp
private val dialogContentPadding = 20.dp

// 弹窗路由：一分区一弹窗
@Composable
internal fun BackgroundCenterDialogHost(dialog: BackgroundDialog, onDismiss: () -> Unit) {
    when (dialog) {
        BackgroundDialog.Subagents -> BackgroundSubagentsDialog(onDismiss = onDismiss)
        BackgroundDialog.Jobs -> BackgroundJobsDialog(onDismiss = onDismiss)
        BackgroundDialog.Consolidation -> BackgroundConsolidationDialog(onDismiss = onDismiss)
    }
}

// 弹窗壳：圆角面 + 标题行（关闭钮）+ 高度帽内容区
@Composable
internal fun BackgroundDialogScaffold(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(modifier = Modifier.padding(dialogContentPadding)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.spacingM),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.chat_subagent_close))
                    }
                }
                Column(
                    modifier = Modifier
                        .heightIn(max = dialogMaxHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                ) {
                    content()
                }
            }
        }
    }
}

// 子代理弹窗：本会话子会话列表（运行态 + 短 id），只读
@Composable
internal fun BackgroundSubagentsDialog(onDismiss: () -> Unit) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val children by viewModel.children.collectAsStateWithLifecycle()
    val runningIds by viewModel.runningSubagentIds.collectAsStateWithLifecycle()

    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_subagent_title),
        onDismiss = onDismiss,
    ) {
        if (children.isEmpty()) {
            EmptyLine(text = stringResource(R.string.chat_subagent_empty))
        } else {
            CardGroup {
                children.forEach { session ->
                    item(
                        leadingContent = { EntityIcon(name = "子") },
                        headlineContent = {
                            Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text(
                                text = subagentStateText(session, runningIds),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            Text(
                                text = session.id.take(8),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun subagentStateText(session: ChatSession, runningIds: Set<String>): String =
    if (session.id in runningIds) {
        stringResource(R.string.chat_subagent_running)
    } else {
        stringResource(R.string.chat_subagent_finished)
    }

// 沉淀弹窗：本会话路状态（运行进度/上次结果/失败重试）+ 全局路一行
@Composable
internal fun BackgroundConsolidationDialog(onDismiss: () -> Unit) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val sessionStatus by viewModel.sessionStatus.collectAsStateWithLifecycle()
    val globalStatus by viewModel.globalStatus.collectAsStateWithLifecycle()

    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_background_consolidation),
        onDismiss = onDismiss,
    ) {
        ConsolidationSection(
            label = stringResource(R.string.chat_background_consolidation_session),
            status = sessionStatus,
            retryEnabled = true,
            onRetry = viewModel::retryConsolidation,
        )
        ConsolidationSection(
            label = stringResource(R.string.chat_background_consolidation_global),
            status = globalStatus,
            retryEnabled = false,
            onRetry = {},
        )
    }
}

// 一个沉淀域的状态块：运行进度 / 待整理 / 上次结果 / 失败原因 + 重试
@Composable
private fun ConsolidationSection(
    label: String,
    status: MemoryConsolidationStatus?,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
) {
    CardGroup {
        item(
            headlineContent = { Text(label) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    val line = consolidationLine(status)
                    if (line != null) Text(line, style = MaterialTheme.typography.bodySmall)
                    status?.lastRun?.let { last ->
                        Text(
                            text = stringResource(
                                R.string.chat_background_consolidation_last,
                                formatTime(last.finishedAt),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val failure = last.error
                        if (failure != null) {
                            Text(
                                text = stringResource(R.string.chat_background_consolidation_failed, failure),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            trailingContent = {
                if (retryEnabled && status?.running != true && status != null) {
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.chat_background_consolidation_retry))
                    }
                }
            },
        )
    }
}

// 沉淀状态一行字：运行中带进度 > 待整理 > 暂无
@Composable
private fun consolidationLine(status: MemoryConsolidationStatus?): String? = when {
    status == null -> null
    status.running -> status.progress ?: stringResource(R.string.chat_background_consolidating)
    status.pendingTurns > 0 -> stringResource(R.string.chat_background_pending_turns, status.pendingTurns)
    else -> stringResource(R.string.chat_background_none)
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.fillMaxWidth(),
    )
}

// 毫秒时间戳 → 月-日 时:分（状态行用途，不做相对时间）
internal fun formatTime(epochMs: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(epochMs))
