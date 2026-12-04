package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.TokenUsage

// 任意会话的一轮无头生成（子代理用）：接口在 core:domain，实现在进程级 AgentRuntime 装配，
// 供 core:tools 以接口形式发起/取消指定会话的一轮生成。
interface SessionTurnService {

    // 启动一轮；同会话已有在飞回合 = false（不排队）。user 消息由实现落库。
    fun start(request: SessionTurnRequest): Boolean = startExecution(request) != null

    // 返回内核接纳的本次执行 ID，供派遣方与这次执行的终态回执对账。
    fun startExecution(request: SessionTurnRequest): String?

    fun isRunning(sessionId: String): Boolean

    // 向正在运行的子会话注入一条轮内插话纠偏指令（下一步边界生效）；未在运行或不支持返回 false。
    fun steer(sessionId: String, parts: List<ChatMessagePart>, preview: String = ""): Boolean = false

    // 停止该会话在飞回合；终局仍会以 ABORTED 回调。无在飞 = 忽略。
    fun cancel(sessionId: String)
}

// 默认空增量回调哨兵：与 RoundStreamApplier 共享同一引用以跳过无观察者子代理的每 token 全量 snapshot 物化。
val NoopTurnDelta: (List<ChatMessagePart>) -> Unit = {}

// 一轮无头生成的入参：新 user 消息 parts + 可选模型覆盖 + 各阶段回调（后台线程发出）。
data class SessionTurnRequest(
    val sessionId: String,
    val input: List<ChatMessagePart>,
    val modelId: String? = null,
    val onFirstToken: () -> Unit = {},
    val onRoundAwaiting: () -> Unit = {},
    val onDelta: (List<ChatMessagePart>) -> Unit = NoopTurnDelta,
    val onFinished: suspend (SessionTurnResult) -> Unit = {},
    val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    val parentContinuation: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    val source: com.mine.mio.core.model.RunSource? = null,
    val requiredParentSessionId: String? = null,
    // 归属父会话与停机级联开关：非空且 cascadeStopWithParent=true 时，父会话停机/取消会级联取消本子执行。
    val parentSessionId: String? = requiredParentSessionId,
    val cascadeStopWithParent: Boolean = true,
    // 子代理精细化作用域（P1-3）：工具白名单、只收不放的权限上限、步数上限与专职指令覆盖。
    val allowedToolNames: Set<String>? = null,
    val maxPermissionMode: com.mine.mio.core.model.SessionPermission? = null,
    val maxSteps: Int? = null,
    val rolePromptOverride: String? = null,
)

// 一轮的终局：完成 / 停止 / 失败都算终局。
data class SessionTurnResult(
    // 落库的 assistant 消息 id；空内容/未落库 = null。
    val messageId: String?,
    val parts: List<ChatMessagePart>,
    val usage: TokenUsage?,
    val status: Status,
    // 失败原因（status = FAILED 时非空）。
    val error: String? = null,
) {
    enum class Status { COMPLETED, ABORTED, FAILED }

    // 最终可见正文（只取 Text 块）。
    val text: String
        get() = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
}
