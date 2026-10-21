package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

/**
 * 子代理会话 sheet（工具异步 T4，入口 = 聊天配置面板「子代理」块，放在记忆块旁边）：
 * 本会话名下的子代理会话列表（状态 · 用时 · token）+ 点行看**过程回放**（真会话 transcript）。
 * 依据 = 父聊天会话（repo.observeByParent）；进程死遗留的 running = 启动对账改 interrupted。
 */
@Composable
internal fun SubagentSheet(
    show: Boolean,
    viewModel: SubagentViewModel = koinViewModel(),
    onDismiss: () -> Unit,
) {
    if (!show) return
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    var openId by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.chat_subagent_title), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                if (sessions.isNotEmpty()) {
                    Text(
                        text = "${sessions.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (sessions.isEmpty()) {
                Text(
                    text = stringResource(R.string.chat_subagent_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            } else {
                CardGroup {
                    sessions.forEach { session ->
                        item(
                            onClick = { openId = session.id },
                            leadingContent = { EntityIcon(name = "子") },
                            headlineContent = {
                                Text(session.task, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(
                                    text = subagentStatusText(session),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Text(
                                    text = session.id.removePrefix("sub-"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(12.dp))
        }
    }

    openId?.let { id ->
        SubagentChatDialog(subagentId = id, onDismiss = { openId = null })
    }
}

/** 状态行：状态 · 用时 · token（运行中无用时；失败附原因）。 */
private fun subagentStatusText(session: SubagentSession): String {
    val status = when (session.status) {
        SubagentStatus.RUNNING -> "运行中…"
        SubagentStatus.FINISHED -> "完成"
        SubagentStatus.FAILED -> "失败" + (session.error?.let { "：$it" } ?: "")
        SubagentStatus.CANCELLED -> "已取消"
        SubagentStatus.INTERRUPTED -> "进程中断"
    }
    val duration = session.finishedAt?.let { " · ${formatDuration(it - session.createdAt)}" } ?: ""
    val tok = session.usage?.let { " · ${it.promptTokens + it.completionTokens} tok" } ?: ""
    return status + duration + tok
}

/** 过程回放：按 seq 顺序列 transcript（system/user/assistant/tool）。 */
@Composable
private fun SubagentTranscriptDialog(messages: List<SubagentMessage>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_subagent_transcript_title)) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                messages.forEach { message ->
                    val label = when (message.role) {
                        "system" -> "系统"
                        "user" -> "任务"
                        "assistant" -> "子代理"
                        "tool" -> "工具"
                        else -> message.role
                    }
                    Text(
                        text = "$label：",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = message.text.ifBlank { "（空）" },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_subagent_close)) }
        },
    )
}

private fun formatDuration(ms: Long): String {
    val seconds = ms / 1000.0
    return when {
        seconds < 1.0 -> "<1 秒"
        seconds < 60.0 -> "${(seconds * 10).toLong() / 10.0} 秒"
        else -> "${seconds.toInt() / 60} 分 ${seconds.toInt() % 60} 秒"
    }
}
