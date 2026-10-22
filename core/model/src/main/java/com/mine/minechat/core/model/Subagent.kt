package com.mine.minechat.core.model

/** 子代理会话状态（工具异步 T4）：running / finished / failed / cancelled；进程死 = interrupted（启动对账）。 */
enum class SubagentStatus { RUNNING, FINISHED, FAILED, CANCELLED, INTERRUPTED }

/**
 * 子代理会话头（T4 细化：独立桶 subagent.db）——一个父聊天会话 × N 个子代理；
 * 子代理之间用 [parentSubagentId] 成树（深度链 ≤3）。
 * [finalText] = 最近一次收尾报告正文（通知/工具结果取它）；[usage] = 该子代理累计 token 账。
 */
data class SubagentSession(
    val id: String,
    /** 父聊天会话 UUID（归属键；父会话删除 = 级联删）。 */
    val parentSessionId: String,
    /** 由哪个子代理派生（null = 父会话直接派发）。 */
    val parentSubagentId: String? = null,
    /** 0 = 父直接派发。 */
    val depth: Int = 0,
    /** 自包含任务（spawn 子会话只有这一条 user 消息）。 */
    val task: String,
    /** 显示用短标题（3-5 词；null = 回退任务原文单行；不进模型）。 */
    val description: String? = null,
    val status: SubagentStatus,
    val modelId: String? = null,
    val providerId: String? = null,
    val createdAt: Long = 0L,
    val finishedAt: Long? = null,
    val error: String? = null,
    val finalText: String? = null,
    val usage: TokenUsage? = null,
)

/** 子代理会话消息（真·对话日志：user/assistant/tool 全量；[seq] = 会话内顺序）。 */
data class SubagentMessage(
    val id: String,
    val subagentId: String,
    val seq: Int,
    val role: String,
    val text: String,
    /** 该回合模型思考原文（T4 子会话页面展示；null = 无思考或模型不支持）。 */
    val reasoning: String? = null,
    /** assistant 回合的工具调用（JSON 数组：[{id,name,arguments}]；历史重建用）。 */
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val createdAt: Long = 0L,
)
