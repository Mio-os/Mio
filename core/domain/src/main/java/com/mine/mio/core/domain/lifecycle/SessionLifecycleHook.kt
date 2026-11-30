package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.model.PromptMessage

// 会话级生命周期来源（对齐 ZCode SessionStart source + DELETE 清理总线）。
enum class SessionLifecycleSource { STARTUP, RESUME, COMPACT, DELETE }

data class SessionLifecycleInput(
    val sessionId: String,
    val assistantId: String = "",
    val source: SessionLifecycleSource,
    val foldedCount: Int = 0,
    val attributes: Map<String, Any?> = emptyMap(),
)

// 会话级可插拔钩子：启动、恢复或上下文压缩完成后触发，可返回需注入/回注模型的上下文片段。
interface SessionLifecycleHook {
    val id: String
    val priority: Int get() = 100

    fun appliesTo(input: SessionLifecycleInput): Boolean = true

    suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> = emptyList()
}

// 会话级钩子执行管道：按优先级汇总上下文片段，并记录审计事实。
class SessionLifecyclePipeline(
    private val hooks: List<SessionLifecycleHook>,
    private val onRecord: (HookExecutionRecord) -> Unit = {},
) {
    fun isEmpty(): Boolean = hooks.isEmpty()

    suspend fun run(input: SessionLifecycleInput): List<String> {
        if (hooks.isEmpty()) return emptyList()
        val contexts = mutableListOf<String>()
        for (hook in hooks) {
            if (!hook.appliesTo(input)) continue
            val started = System.nanoTime()
            try {
                val added = hook.onSessionEvent(input).map(String::trim).filter(String::isNotEmpty)
                contexts += added
                onRecord(
                    HookExecutionRecord(
                        hookId = hook.id,
                        event = "session/${input.source.name.lowercase()}",
                        outcome = HookOutcome.COMPLETED,
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                        detail = added.size.takeIf { it > 0 }?.let { "contexts=$it" },
                        sessionId = input.sessionId,
                    ),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                onRecord(
                    HookExecutionRecord(
                        hookId = hook.id,
                        event = "session/${input.source.name.lowercase()}",
                        outcome = HookOutcome.FAILED,
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                        detail = t.message?.take(200),
                        sessionId = input.sessionId,
                    ),
                )
            }
        }
        return contexts
    }

    companion object {
        val EMPTY = SessionLifecyclePipeline(emptyList())
    }
}

// 运行时上下文去重投影（对齐 DsHerness RuntimeContextProjection + ZCode SessionStart 逐字去重）：
// 仅当汇总正文相对上次已投影内容确实变化时，才生成 <system-reminder> 消息，保护 KV Cache 前缀。
class SessionContextDiff {
    private var lastProjected: String? = null

    fun project(contexts: List<String>, source: SessionLifecycleSource = SessionLifecycleSource.COMPACT): PromptMessage? {
        val body = RuntimeReminderEnvelope.wrapParts(
            contexts,
            header = "Session context (${source.name.lowercase()}):",
        ) ?: return null
        if (body == lastProjected) return null
        lastProjected = body
        return PromptMessage(role = "user", texts = listOf(body))
    }

    fun reset() {
        lastProjected = null
    }
}
