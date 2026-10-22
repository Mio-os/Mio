package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.feature.chat.R
import org.koin.compose.koinInject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 子代理会话只读视图（2026-10-22 用户拍板：本质=子会话，跟主会话一样什么都要显示（思考/正文/工具/结果/终稿），
 * 但**不能续聊**、**只有模型能调**、提示词由模型给且不走 ST）——全屏只读，从「子代理」面板点行进入。
 * 数据 = subagent.db 实时消息流（运行中逐步刷新）；reasoning 行 = 该步模型思考原文（折叠展示）。
 */
@Composable
internal fun SubagentChatDialog(subagentId: String, onDismiss: () -> Unit) {
    val repo: SubagentSessionRepository = koinInject()
    val session by produceState<SubagentSession?>(null, subagentId) {
        value = runCatching { repo.getById(subagentId) }.getOrNull()
    }
    val messages by produceState(emptyList<SubagentMessage>(), subagentId) {
        runCatching { repo.observeMessages(subagentId).collect { list -> value = list.sortedBy { it.seq } } }
    }
    var draft by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.Chevron_Right, contentDescription = stringResource(R.string.chat_subagent_close), modifier = Modifier.width(24.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = session?.task ?: subagentId,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subagentMeta(session),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                HorizontalDivider()
                LazyColumn(
                    modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp),
                ) {
                    items(messages, key = { it.id }) { message -> SubagentMessageRow(message) }
                }
                SubagentReadOnlyBar(
                    draft = draft,
                    onDraftChange = { draft = it; notice = false },
                    showNotice = notice,
                    onSend = { if (draft.isNotBlank()) notice = true },
                )
            }
        }
    }
}

@Composable
private fun SubagentMessageRow(message: SubagentMessage) {
    when (message.role) {
        "system" -> Unit // 系统提示词不展示（与主聊天一致）
        "user" -> ChatBubble(label = "任务", color = MaterialTheme.colorScheme.primary, text = message.text)
        "reasoning" -> ReasoningBlock(text = message.text)
        "tool" -> ChatBubble(
            label = "工具 · " + (message.toolName ?: "?"),
            color = MaterialTheme.colorScheme.tertiary,
            text = message.text,
        )
        else -> {
            message.toolCallsJson?.let { json -> ToolCallsLine(json) }
            ChatBubble(
                label = "子代理",
                color = MaterialTheme.colorScheme.secondary,
                text = message.text.ifBlank { "（空）" },
            )
        }
    }
}

@Composable
private fun ChatBubble(label: String, color: androidx.compose.ui.graphics.Color, text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = color)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ReasoningBlock(text: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (expanded) "思考（点击收起）" else "思考（点击展开）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun subagentMeta(session: SubagentSession?): String {
    if (session == null) return "读取中…"
    val state = when (session.status) {
        SubagentStatus.RUNNING -> "运行中…"
        SubagentStatus.FINISHED -> "完成"
        SubagentStatus.FAILED -> "失败" + (session.error?.let { "：$it" } ?: "")
        SubagentStatus.CANCELLED -> "已取消"
        SubagentStatus.INTERRUPTED -> "进程中断"
    }
    val duration = session.finishedAt?.let { " · ${(it - session.createdAt) / 1000} 秒" } ?: ""
    val tok = session.usage?.let { " · ${it.promptTokens + it.completionTokens} tok" } ?: ""
    return "模型 ${session.modelId ?: "默认"} · $state$duration$tok · ${session.id}（只读，不可续聊）"
}


/** 底部只读输入条（UI 与主会话一致；发送不触发任何调用，仅提示只读）。 */
@Composable
private fun SubagentReadOnlyBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    showNotice: Boolean,
    onSend: () -> Unit,
) {
    Surface(tonalElevation = 2.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.chat_subagent_readonly),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    maxLines = 3,
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onSend) {
                    Text(stringResource(R.string.chat_subagent_send))
                }
            }
            if (showNotice) {
                Text(
                    text = stringResource(R.string.chat_subagent_readonly),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** assistant 回合的工具调用行（工具名列表；参数在工具结果卡里看）。 */
@Composable
private fun ToolCallsLine(toolCallsJson: String) {
    val names = runCatching {
        Json.parseToJsonElement(toolCallsJson).jsonArray.mapNotNull { element ->
            runCatching { element.jsonObject["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        }
    }.getOrDefault(emptyList<String>())
    if (names.isEmpty()) return
    Text(
        text = "调用工具：" + names.joinToString("、"),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
    )
}