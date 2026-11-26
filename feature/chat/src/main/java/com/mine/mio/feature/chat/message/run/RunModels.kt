package com.mine.mio.feature.chat.message.run

import androidx.compose.runtime.Immutable
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.feature.chat.message.document.PartKey

/**
 * 主会话外层时间线的唯一项模型：
 * - [UserTurn]：用户手动发送的一条消息（独立 UserBubble）；
 * - [AgentRun]：一次完整 Agent Run（一个真实 RunBubble 外壳，支持整体一键折叠）；
 * - [SummaryDivider]：上下文压缩摘要节点（独立分界卡）。
 */
@Immutable
internal sealed interface ConversationItem {
    val itemKey: String
    val anchorMessageId: String
    val messageIds: List<String>

    @Immutable
    data class UserTurn(
        override val itemKey: String,
        val message: ChatMessage,
        val versions: List<String>?,
    ) : ConversationItem {
        override val anchorMessageId: String get() = message.id
        override val messageIds: List<String> get() = listOf(message.id)
    }

    @Immutable
    data class SummaryDivider(
        override val itemKey: String,
        val message: ChatMessage,
        val summary: ChatMessagePart.Summary,
    ) : ConversationItem {
        override val anchorMessageId: String get() = message.id
        override val messageIds: List<String> get() = listOf(message.id)
    }

    @Immutable
    data class AgentRun(
        override val itemKey: String,
        val runId: String,
        val triggerMessage: ChatMessage?,
        val segments: List<RunSegment>,
        val primaryAssistant: ChatMessage?,
        val allMessages: List<ChatMessage>,
        val versions: List<String>?,
        val isLive: Boolean,
        val summary: RunSummary,
        val flowExecution: FlowExecution? = null,
    ) : ConversationItem {
        override val anchorMessageId: String
            get() = primaryAssistant?.id ?: triggerMessage?.id ?: runId
        override val messageIds: List<String>
            get() = allMessages.map { it.id }
    }
}

@Immutable
internal sealed interface RunSegment {
    val message: ChatMessage

    @Immutable
    data class AssistantSegment(
        override val message: ChatMessage,
        val partKeys: List<PartKey>,
        val isLive: Boolean,
    ) : RunSegment

    @Immutable
    data class MidRunInput(
        override val message: ChatMessage,
    ) : RunSegment
}

@Immutable
internal data class RunSummary(
    val toolCount: Int,
    val thinkingSeconds: Float,
    val deliverableCount: Int,
    val runningToolName: String?,
    val isThinking: Boolean,
    val isRunning: Boolean,
    val isInterrupted: Boolean,
    val previewLine: String,
)
