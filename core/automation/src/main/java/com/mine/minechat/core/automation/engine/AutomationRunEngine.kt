package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.TokenUsage
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// RunEngine（Isolated 轨）：每次触发 = 创建 AUTO 会话 → 任务 prompt 作种子 → 子代理回环 → 转录全落树。
// TranscriptSink 从 core:memory 泛化上提——任何 Isolated 任务的 run 都有完整过程可回看。
class AutomationRunEngine(
    private val streamRepo: ChatStreamRepository,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
) {
    companion object {
        // 单任务步数上限
        const val MAX_STEPS = 32
    }

    private val runner = TaskAgentRunner(streamRepo)
    private val taskLocks = mutableMapOf<String, Mutex>()

    // 一次 Isolated run 的完整参数
    data class IsolatedRequest(
        val taskId: String,
        val title: String,
        val prompt: String,
        val system: String,
        // 模型（wire id + provider 已解析）
        val wireModelId: String,
        val provider: com.mine.minechat.core.model.Provider,
        // 任务工具清单（执行轮 denylist 由调用方裁剪后传入）
        val tools: List<Tool>,
        // 锚：决定 AUTO 会话挂靠
        val anchorAssistantId: String,
        val anchorSessionId: String?,  // null = 全局锚（挂 builtin_system）
        // 进度回调
        val onProgress: ((String) -> Unit)? = null,
    )

    // 一次 Isolated run 的结果
    data class IsolatedResult(
        val autoSessionId: String,
        val outcome: TaskAgentOutcome,
        val durationMs: Long,
    )

    // 执行一次 Isolated run（同任务互斥）
    suspend fun runIsolated(request: IsolatedRequest): IsolatedResult {
        val mutex = synchronized(taskLocks) { taskLocks.getOrPut(request.taskId) { Mutex() } }
        return mutex.withLock {
            val started = System.currentTimeMillis()
            // 建 AUTO 会话（转录载体，TTL 即弃）
            val autoSessionId = createAutoSession(request)
            val transcript = TranscriptSink(autoSessionId, messageRepo)
            val changedFiles = mutableListOf<String>()

            val onProgress = request.onProgress?.let { forward ->
                { step: Int, toolName: String?, resultText: String? ->
                    forward(formatProgress(step, toolName, resultText, changedFiles))
                }
            }

            try {
                val outcome = runner.run(
                    TaskAgentSpec(
                        seed = listOf(
                            PromptMessage(role = "system", texts = listOf(request.system)),
                            PromptMessage(role = "user", texts = listOf(request.prompt)),
                        ),
                        wireModelId = request.wireModelId,
                        provider = request.provider,
                        tools = request.tools,
                        maxSteps = MAX_STEPS,
                        onProgress = onProgress?.let { cb ->
                            { progress -> cb(progress.step, progress.toolName, progress.resultText) }
                        },
                        onHistory = { history -> transcript.appendNew(history) },
                    ),
                )
                // 种子 + 终稿补进转录
                transcript.seed(request.prompt)
                if (outcome is TaskAgentOutcome.Success) {
                    transcript.finish(outcome.result.text)
                }
                IsolatedResult(
                    autoSessionId = autoSessionId,
                    outcome = outcome,
                    durationMs = System.currentTimeMillis() - started,
                )
            } catch (t: Throwable) {
                IsolatedResult(
                    autoSessionId = autoSessionId,
                    outcome = TaskAgentOutcome.Failed(t.message ?: t.javaClass.simpleName),
                    durationMs = System.currentTimeMillis() - started,
                )
            }
        }
    }

    // AUTO 会话：框架派发后台子代理的过程载体（挂 anchor 名下，TTL 即弃）
    private suspend fun createAutoSession(request: IsolatedRequest): String {
        val id = UUID.randomUUID().toString()
        sessionRepo.upsert(
            ChatSession(
                id = id,
                title = request.title,
                assistantId = request.anchorAssistantId,
                modelId = null,
                parentSessionId = request.anchorSessionId,
                sessionType = SessionType.AUTO,
                depth = if (request.anchorSessionId == null) 0 else 1,
            ),
        )
        return id
    }

    // 进度行格式化（子类可覆写定制）
    private fun formatProgress(step: Int, toolName: String?, resultText: String?, changedFiles: MutableList<String>): String {
        val base = "第 $step/$MAX_STEPS 步"
        return when {
            toolName != null -> "$base · $toolName"
            else -> base
        }
    }
}

// AUTO 会话转录落树（从 core:memory TranscriptSink 泛化上提）：
// 种子 user 消息起步，onHistory 快照增量回灌（assistant 回合 + 工具调用/结果合并成 Tool 块）。
class TranscriptSink(
    private val sessionId: String,
    private val messageRepo: MessageRepository,
) {
    private var persisted = 2
    private var lastId: String? = null

    suspend fun seed(userPrompt: String) {
        if (lastId != null) return
        val id = UUID.randomUUID().toString()
        messageRepo.appendUser(sessionId, id, listOf(ChatMessagePart.Text(userPrompt)), parentId = null)
        lastId = id
    }

    suspend fun appendNew(history: List<PromptMessage>) {
        seed(history.getOrNull(1)?.texts?.firstOrNull().orEmpty())
        var index = persisted
        while (index < history.size) {
            val message = history[index]
            if (message.role != "assistant") { index++; continue }
            val calls = message.toolCalls
            if (calls.isEmpty()) {
                persistAssistant(listOf(ChatMessagePart.Text(message.texts.firstOrNull().orEmpty())))
                index++
                continue
            }
            val parts = mutableListOf<ChatMessagePart>(ChatMessagePart.Text(message.texts.firstOrNull().orEmpty()))
            val byId = calls.associateBy { it.id }
            var cursor = index + 1
            while (cursor < history.size && history[cursor].role == "tool") {
                val tool = history[cursor]
                byId[tool.toolCallId]?.let { call ->
                    parts += ChatMessagePart.Tool(
                        name = call.name,
                        arguments = call.arguments.toString(),
                        content = tool.texts.firstOrNull().orEmpty(),
                        toolCallId = call.id,
                    )
                }
                cursor++
            }
            persistAssistant(parts)
            index = cursor
        }
        persisted = history.size
    }

    suspend fun finish(text: String) {
        if (text.isBlank()) return
        persistAssistant(listOf(ChatMessagePart.Text(text)))
    }

    private suspend fun persistAssistant(parts: List<ChatMessagePart>) {
        val id = UUID.randomUUID().toString()
        val parent = lastId ?: return
        messageRepo.appendAssistant(sessionId, id, parent, parts, modelId = null)
        lastId = id
    }
}
