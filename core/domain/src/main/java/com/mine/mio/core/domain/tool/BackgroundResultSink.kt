package com.mine.mio.core.domain.tool

// 后台事件（jobId / 会话 / 类型 / 摘要 / 生产者 / 回执策略 / 标准产物箱）。
data class AgentEvent(
    val jobId: String,
    val sessionId: String,
    val kind: Kind,
    val text: String,
    // 生产者：子代理终局 = SUBAGENT，后台作业 = BACKGROUND；决定 kernel 的 RunSource。
    val source: Source = Source.BACKGROUND,
    val workspaceBindingId: String? = null,
    val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    // true = 终态唤醒目标会话续跑；false = 静默落档，仅旁路观察者可见，不唤醒模型。
    val notify: Boolean = true,
    val artifacts: List<JobArtifact> = emptyList(),
    val jobKind: JobKind? = null,
    val sourceTool: String = "",
) {
    enum class Kind { FINISHED, FAILED, PROGRESS }
    enum class Source { BACKGROUND, SUBAGENT }
}

fun interface BackgroundResultSink {
    suspend fun submit(event: AgentEvent)
}

// 终态多路消费插槽：旁路观察者（如自动化事件总线、系统通知等）订阅全部终态事件。
fun interface BackgroundEventObserver {
    suspend fun onEvent(event: AgentEvent)
}

private const val MAX_INLINE_SETTLEMENT_CHARS = 2_048

// 统一回执正文格式化（D10）：短正文与产物引用直接内联，超长则截断并指引 job_output 分片读取。
fun formatJobSettlementText(
    jobId: String,
    kindLabel: String,
    title: String,
    succeeded: Boolean,
    body: String = "",
    artifacts: List<JobArtifact> = emptyList(),
): String = buildString {
    val header = if (succeeded) "【后台${kindLabel}完成】" else "【后台${kindLabel}失败】"
    append(header).append(jobId)
    if (title.isNotBlank()) append(" · ").append(title.take(80))
    if (artifacts.isNotEmpty()) {
        append("\n产物：")
        append(artifacts.joinToString(", ") { a ->
            if (a.label.isNotBlank()) "${a.label}(${a.uri})" else a.uri
        })
    }
    val trimmed = body.trim()
    if (trimmed.isNotEmpty()) {
        append('\n')
        if (trimmed.length <= MAX_INLINE_SETTLEMENT_CHARS) {
            append(trimmed)
        } else {
            append(trimmed.take(MAX_INLINE_SETTLEMENT_CHARS))
            append("\n…（正文过长，共 ${trimmed.length} 字符，请用 job_output(job_id=\"$jobId\", offset=$MAX_INLINE_SETTLEMENT_CHARS) 续读）")
        }
    }
}
