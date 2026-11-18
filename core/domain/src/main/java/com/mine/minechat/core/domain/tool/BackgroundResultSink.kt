package com.mine.minechat.core.domain.tool

// 后台事件（jobId / 会话 / 类型 / 摘要 / 生产者）。
data class AgentEvent(
    val jobId: String,
    val sessionId: String,
    val kind: Kind,
    val text: String,
    // 生产者：子代理终局 = SUBAGENT，后台作业 = BACKGROUND；决定 kernel 的 RunSource。
    val source: Source = Source.BACKGROUND,
    val workspaceBindingId: String? = null,
    val context: com.mine.minechat.core.model.RunContext = com.mine.minechat.core.model.RunContext(),
) {
    enum class Kind { FINISHED, FAILED }
    enum class Source { BACKGROUND, SUBAGENT }
}

fun interface BackgroundResultSink {
    suspend fun submit(event: AgentEvent)
}
