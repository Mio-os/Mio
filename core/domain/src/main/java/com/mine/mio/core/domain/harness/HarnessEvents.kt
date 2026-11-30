package com.mine.mio.core.domain.harness

import com.mine.mio.core.domain.prompt.pipeline.AssembledPrompt
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.tool.GoalAccess
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.RunCapabilities
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.Flow

// 单次回合成功收口事件：由 TurnPipelines 在终态出口发布，Goal 驱动器等扩展通过 HarnessEventBus 订阅。
data class ConversationCompletedEvent(
    val sessionId: String,
    val source: RunSource,
    val context: RunContext,
    val capabilities: RunCapabilities = context.capabilities(source),
)

// 单次工具执行洋葱中间件入参：允许插件经 waterfall(TOOL_EXECUTE) 改参、审计、重试、短路或包裹执行器。
data class ToolExecuteInvocation(
    val context: ToolCallContext,
)

// 提示词总装洋葱中间件入参：允许插件在组装前后改写或按作用域直接短路接管整套提示词工程管线。
data class PromptAssembleInvocation(
    val context: PromptContributionContext,
    val runId: String? = null,
    val systemPromptOverride: String = context.systemPromptOverride,
    val extraMacros: Map<String, String> = emptyMap(),
)

// 模型流式请求洋葱中间件入参：支持改写请求、虚拟路由模型、观测流事件或直接短路返回自定义事件流。
data class LlmStreamInvocation(
    val request: ChatStreamRequest,
)

// Goal 续跑宿主服务端口：通过 HarnessServiceRegistry 拓扑就绪提供，消灭可变 var submitFn 接线。
interface GoalContinuationHost {
    fun isSendHeld(sessionId: String): Boolean
    fun goalFor(sessionId: String): GoalAccess
    fun submitGoalTurn(sessionId: String, parts: List<ChatMessagePart>, context: RunContext): Boolean
}

object HarnessEvents {
    val CONVERSATION_COMPLETED =
        HarnessEventKey<ConversationCompletedEvent, Unit>("turn.conversation_completed")
    val TOOL_EXECUTE =
        HarnessEventKey<ToolExecuteInvocation, ToolResultContent>("tools.execute")
    val PROMPT_ASSEMBLE =
        HarnessEventKey<PromptAssembleInvocation, AssembledPrompt>("prompt.assemble")
    val LLM_STREAM =
        HarnessEventKey<LlmStreamInvocation, Flow<ChatStreamEvent>>("llm.stream")
}

object HarnessServiceKeys {
    val GOAL_HOST = ServiceKey<GoalContinuationHost>("goal.host")
}
