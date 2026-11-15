package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class FlowExecutionStatus { QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED }

@Serializable
data class FlowTaskExecution(
    val id: String,
    val nodeId: String,
    val name: String,
    val input: String,
    val status: FlowExecutionStatus = FlowExecutionStatus.RUNNING,
    val output: String = "",
    val details: String = "",
    val error: String? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val parts: List<ChatMessagePart> = emptyList(),
)

@Serializable
enum class FlowNodePhase { PARALLEL, MAIN, ADVANCING, ROUTED, DONE }

@Serializable
data class FlowNodeProgress(
    val nodeId: String,
    val phase: FlowNodePhase,
    val nextNodeId: String? = null,
    val routeLabel: String? = null,
)

// 图快照与执行结果独立于聊天树；id 对应顶层 Kernel run，replyId 关联最终消息。
@Serializable
data class FlowExecution(
    val id: String,
    val sessionId: String,
    val replyId: String,
    val graph: FlowGraph,
    val input: String,
    val startedAt: Long,
    val status: FlowExecutionStatus = FlowExecutionStatus.RUNNING,
    val tasks: List<FlowTaskExecution> = emptyList(),
    val error: String? = null,
    val userMessageId: String? = null,
    val replacedReplyId: String? = null,
    val nodes: List<FlowNodeProgress> = emptyList(),
)
