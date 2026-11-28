package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.*
import com.mine.mio.core.domain.repository.FlowTaskProgress
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.parts.LocalFinishingReplies
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.LocalPreparedMarkdownWindow
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import kotlinx.coroutines.flow.filterNotNull
import org.koin.compose.koinInject

internal val LocalFlowTranscriptDisplay = staticCompositionLocalOf { MessageDisplayConfig() }

@Composable
internal fun FlowTaskResultDialog(
    task: FlowTaskExecution,
    onDismiss: () -> Unit,
    live: FlowTaskProgress = koinInject(),
    finalMarkdown: FinalMarkdownCache = koinInject(),
) {
    val source = remember(live, task.id) { live.observe(task.id).filterNotNull() }
    val liveParts by key(task.id) { source.collectAsStateWithLifecycle(initialValue = emptyList()) }
    val awaitingSource = remember(live, task.id) { live.observeAwaiting(task.id) }
    val awaitingRequest by key(task.id) { awaitingSource.collectAsStateWithLifecycle(initialValue = false) }
    val config = LocalFlowTranscriptDisplay.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            FlowTaskTranscript(task, liveParts, awaitingRequest, config, finalMarkdown, onDismiss)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlowTaskTranscript(
    task: FlowTaskExecution,
    liveParts: List<ChatMessagePart>,
    awaitingRequest: Boolean,
    config: MessageDisplayConfig,
    finalMarkdown: FinalMarkdownCache?,
    onBack: () -> Unit,
) {
    val active = task.status == FlowExecutionStatus.RUNNING || task.status == FlowExecutionStatus.QUEUED
    val content = remember(task, liveParts) {
        val messages = flowTaskMessages(task, liveParts)
        CachedContent(messages, emptyMap(), messages.last().id.takeIf { active })
    }
    val prepared = rememberPreparedChatContent(
        cache = finalMarkdown.takeIf { config.markdownEnabled }, richPreheat = null,
        session = task.id, content = content, inputs = MarkdownDisplayInputs(config.latexEnabled, null, null),
        saved = null, generating = active, cold = false, loading = false, active = true,
        hasOlder = false, newerCount = 0,
    )
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(task.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.chat_flow_read_only, flowStatus(task.status)),
                        style = MaterialTheme.typography.labelMedium)
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(AppIcons.Back, contentDescription = stringResource(R.string.chat_flow_close),
                        modifier = Modifier.size(Dimens.iconMedium))
                }
            },
        )
        if (prepared != null) CompositionLocalProvider(
            LocalFlowRuns provides NoFlowRuns,
            LocalTtsPlayback provides null,
            LocalPreparedMarkdownWindow provides prepared.bodies,
            LocalFinishingReplies provides prepared.finishingReplies,
        ) {
            MessageList(
                messages = prepared.messages, generating = active,
                awaitingFirstToken = active && awaitingRequest,
                versions = prepared.versions, config = config, sessionId = task.id,
                onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                readOnly = true, modifier = Modifier.weight(1f).navigationBarsPadding(),
            )
        }
    }
}

private val NoFlowRuns = mutableStateOf(emptyList<FlowExecution>())

// 新记录保留结构化消息，旧记录按原始过程文本回看。
internal fun flowTaskMessages(task: FlowTaskExecution, liveParts: List<ChatMessagePart>): List<ChatMessage> {
    val parts = task.parts.ifEmpty {
        val legacy = task.details.ifBlank { task.output }
        if (legacy.isNotBlank()) listOf(ChatMessagePart.Text(legacy)) else liveParts
    }
    val displayParts = buildList {
        parts.forEach { part ->
            add(if (part is ChatMessagePart.A2ui) ChatMessagePart.Text(part.raw) else part)
        }
        task.error?.let { add(ChatMessagePart.Text(it)) }
    }
    val usage = if (task.inputTokens > 0 || task.outputTokens > 0) {
        TokenUsage(task.inputTokens, completionTokens = task.outputTokens)
    } else null
    return listOf(
        ChatMessage("${task.id}/input", ChatRole.User, listOf(ChatMessagePart.Text(task.input))),
        ChatMessage("${task.id}/output", ChatRole.Assistant, displayParts, usage = usage),
    )
}

@Preview
@Composable
private fun FlowTaskTranscriptPreview() {
    MioTheme {
        FlowTaskTranscript(FlowTaskExecution("t", "n", "资料", "查找资料"), emptyList(), false, MessageDisplayConfig(), null, {})
    }
}
