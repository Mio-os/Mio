package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.TokenUsage

/**
 * 任意会话的一轮生成（无头）。
 *
 * 子代理 = 普通会话（2026-10-25 真会话化二次修订，方案 A）：它不复用浏览器的「当前选中会话」，
 * 而是明确指定 [SessionTurnRequest.sessionId]；生成仍走主聊天同一条 `ChatGenerationRunner`
 * （`PromptBuilder` / `SessionConfig` / 工具回环 / 统计 / 落库），不另造系统提示与回环。
 *
 * 本接口住 `core:domain`，实现住 `feature:chat`；`core:tools` 只拿接口（依赖方向不变）。
 * [start] 立即返回，终局经 [SessionTurnRequest.onFinished] 回到调用方；[cancel] 停该会话在飞回合。
 */
interface SessionTurnService {

    /**
     * 启动一轮；同一会话已有在飞回合 = false（调用方转可读错误，不排队）。
     * 任务 user 消息由实现落库（调用方不要先写，避免重复）。
     */
    fun start(request: SessionTurnRequest): Boolean

    /** 停止该会话在飞回合；终局仍会以 `ABORTED` 回调（有半截内容则一并带回）。无在飞 = 忽略。 */
    fun cancel(sessionId: String)
}

/**
 * 一轮无头生成的入参。
 *
 * [input] = 本轮新 user 消息的 parts（子代理派发 = 任务文本；续聊 = 新消息）。
 * [modelId] = 覆盖模型（缺省 = 会话行 modelId → 助手 modelId，由实现解析）。
 * 回调都从后台线程发出；UI 侧只做线程安全的状态更新。
 */
data class SessionTurnRequest(
    val sessionId: String,
    val input: List<ChatMessagePart>,
    val modelId: String? = null,
    val onFirstToken: () -> Unit = {},
    val onRoundAwaiting: () -> Unit = {},
    val onDelta: (List<ChatMessagePart>) -> Unit = {},
    val onFinished: (SessionTurnResult) -> Unit = {},
)

/** 一轮的终局：完成 / 停止 / 失败都算终局（对齐 DSH settlement：不能只有成功才回父级）。 */
data class SessionTurnResult(
    /** 落库的 assistant 消息 id；空内容/未落库 = null。 */
    val messageId: String?,
    val parts: List<ChatMessagePart>,
    val usage: TokenUsage?,
    val status: Status,
    /** 失败原因（status = FAILED 时非空）；中断时可为空。 */
    val error: String? = null,
) {
    enum class Status { COMPLETED, ABORTED, FAILED }

    /** 最终可见正文（只取 Text 块，思考/工具不回父级）。 */
    val text: String
        get() = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
}