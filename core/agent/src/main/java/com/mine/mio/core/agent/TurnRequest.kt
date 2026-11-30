package com.mine.mio.core.agent

import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import java.util.UUID

// 一次「会话任务」的纯数据请求：sealed 家族，每条 turn 一种形状，executor 按种类分派。
// Send / Regenerate 全是基础类型 + 模型消息（可序列化）；Subagent 携带进程内回调，只走进程内提交。
// （#81 T9.3 自 core:kernel 下移 core:agent——执行体分派层（TurnPipelines）落 core:agent 的前置；
//   kernel → agent 单向依赖不变，agent 不得反向引用 kernel。）
sealed interface TurnRequest {
    val sessionId: String
    val source: RunSource
    val context: com.mine.mio.core.model.RunContext

    // 流式与落库回复共用的消息身份，内核在飞态据此关联 KernelLive.replyId。
    val replyId: String?
        get() = null

    data class Send(
        override val sessionId: String,
        val input: List<ChatMessagePart>,
        override val source: RunSource = RunSource.USER,
        // 子代理可覆盖模型；null = 用会话自己的模型
        val modelOverride: String? = null,
        // UI 乐观气泡锚；null = 执行器自生成
        override val replyId: String? = null,
        // UI 主路径已落库的用户行 id；null = 执行器负责落用户行
        val persistedUserId: String? = null,
        // UI 主路径预解析的提示词历史；null = 执行器自解析
        val promptHistory: List<ChatMessage>? = null,
        // 点击时刻快照的助手 id；null = 从会话行解析
        val assistantId: String? = null,
        // 内核待发队列送达（驱动器续跑）时的确定性用户行 id（q_ + inbox 条目 id）：
        // 崩溃后重投走 upsert 幂等不重复；null = 执行器自生成（UI 主路径/常规提交）。
        val inboxUserId: String? = null,
        val workspaceBindingId: String? = null,
        val automationTaskId: String? = null,
        val useFrozenAutomationConfig: Boolean = false,
        val receipts: List<PendingInput> = emptyList(),
        val prepareUser: UserSendPreparation? = null,
        // 会话级生命周期钩子产出的本轮待注入上下文（如回合前压缩 COMPACT 提醒）。
        val sessionReminders: List<com.mine.mio.core.model.PromptMessage> = emptyList(),
        // 停止或崩溃恢复后的续发标记，供首步触发 SessionLifecycleSource.RESUME 钩子。
        val resumed: Boolean = false,
        override val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    ) : TurnRequest

    data class Regenerate(
        override val sessionId: String,
        val targetMessageId: String,
        override val source: RunSource = RunSource.USER,
        // 新版本行 id（UI 预生成并已登记在飞态）
        override val replyId: String = "",
        // 点击时刻快照的助手 id
        val assistantId: String = "",
        // 目标行之前的历史前缀（UI 预算）
        val promptHistory: List<ChatMessage> = emptyList(),
        override val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    ) : TurnRequest

    data class Subagent(
        override val sessionId: String,
        val spec: SessionTurnRequest,
        override val replyId: String = UUID.randomUUID().toString(),
    ) : TurnRequest {
        override val source: RunSource get() = spec.source ?: RunSource.SUBAGENT
        override val context get() = spec.context
    }
}

data class UserSendPreparation(
    val messageId: String,
    val greeting: com.mine.mio.core.domain.greeting.GreetingPreview?,
)

// TurnRequest 的执行管道（宿主装配期注入内核）：内核只排队/串行/取消/记账，生成全在实现里。
fun interface TurnExecutor {
    suspend fun execute(request: TurnRequest, listener: AgentLoopListener)
}
