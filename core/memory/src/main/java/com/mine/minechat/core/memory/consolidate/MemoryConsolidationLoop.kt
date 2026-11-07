package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentProgress
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import java.util.UUID

// 沉淀 agent 回环（消费 TaskAgentRunner 底座）：吞一切 Throwable → 失败行；成功才写进度行；usage 透传进 run 行。
// memorySessionId 非空时：种子 user 消息 + 每轮回灌转录落进 MEMORY 会话（过程可回看，TTL 即弃）。
internal class MemoryConsolidationLoop(
    streamRepo: ChatStreamRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
) {
    private val runner = TaskAgentRunner(streamRepo)

    suspend fun run(request: ConsolidationLoopRequest): MemoryConsolidationRun {
        val provider = request.modelContext.provider
            ?: return request.fail("模型上下文缺失。")
        val changedFiles = mutableListOf<String>()
        val deletedFiles = mutableListOf<String>()
        val onProgress = request.onProgress?.let { forward ->
            { progress: TaskAgentProgress -> forward(progressLine(progress, changedFiles, deletedFiles)) }
        }
        val transcript = request.memorySessionId?.let { TranscriptSink(it, messageRepo) }
        return try {
            val outcome = runner.run(
                TaskAgentSpec(
                    seed = listOf(
                        PromptMessage(role = "system", texts = listOf(request.system)),
                        PromptMessage(role = "user", texts = listOf(request.userPrompt)),
                    ),
                    wireModelId = request.modelContext.wireId,
                    provider = provider,
                    tools = request.tools,
                    maxSteps = MemoryConsolidator.MAX_STEPS,
                    onProgress = onProgress,
                    onHistory = transcript?.let { sink -> { history -> sink.appendNew(history) } },
                ),
            )
            transcript?.seed(request.userPrompt)
            when (outcome) {
                is TaskAgentOutcome.Failed -> request.fail(outcome.reason)
                // 自然收尾与步数耗尽都按成功收尾；终稿文本补进转录
                is TaskAgentOutcome.Success -> {
                    transcript?.finish(outcome.result.text)
                    recordSuccess(request, outcome.result.usage, changedFiles, deletedFiles)
                }
                is TaskAgentOutcome.StepsExhausted ->
                    recordSuccess(request, outcome.result.usage, changedFiles, deletedFiles)
            }
        } catch (t: Throwable) {
            request.fail(t.message ?: t.javaClass.simpleName)
        }
    }

    // 成功收尾公共段：成功才写进度（失败不写，下次连同新轮次重试）；usage 进 run 行账本。
    private suspend fun recordSuccess(
        request: ConsolidationLoopRequest,
        usage: TokenUsage?,
        changedFiles: List<String>,
        deletedFiles: List<String>,
    ): MemoryConsolidationRun {
        recordProgress(progressDao, request.scope, request.progressMessageIds)
        return MemoryConsolidationRun(
            scope = request.scope,
            finishedAt = System.currentTimeMillis(),
            fullReview = request.fullReview,
            changedFiles = changedFiles.distinct(),
            deletedFiles = deletedFiles.distinct(),
            durationMs = System.currentTimeMillis() - request.started,
            usage = usage,
        )
    }

    // 工具成功行 → 变更文件名（「已写入 名（version）」/「已删除 名」形态匹配）。
    private data class FileMutation(val name: String, val deleted: Boolean)

    private fun parseMutation(resultText: String): FileMutation? {
        val wrote = resultText.startsWith("已写入 ")
        val deleted = resultText.startsWith("已删除 ")
        if (!wrote && !deleted) return null
        val name = resultText.substringAfter(' ').substringBefore("（").trim()
        if (name.isEmpty()) return null
        return FileMutation(name, deleted)
    }

    // 进度事件 → 展示行（顺手累积变更/删除账）。
    private fun progressLine(
        progress: TaskAgentProgress,
        changedFiles: MutableList<String>,
        deletedFiles: MutableList<String>,
    ): String {
        val mutation = progress.resultText?.let(::parseMutation)
        if (mutation != null) {
            if (mutation.deleted) deletedFiles += mutation.name else changedFiles += mutation.name
        }
        val base = "第 ${progress.step}/${MemoryConsolidator.MAX_STEPS} 步"
        return when {
            mutation != null -> "$base · 正在${if (mutation.deleted) "删" else "写"} ${mutation.name}"
            else -> base
        }
    }
}

// MEMORY 会话转录落树：种子 user 消息起步，onHistory 快照增量回灌（快照只含完整回合：assistant(带调用) + tool 结果成对）。
private class TranscriptSink(
    private val sessionId: String,
    private val messageRepo: MessageRepository,
) {
    // 已回灌的 history 下标（0=system 跳过、1=user 由 seed 落树）
    private var persisted = 2
    private var lastId: String? = null

    // 种子 user 消息（沉淀请求原文）
    suspend fun seed(userPrompt: String) {
        if (lastId != null) return
        val id = UUID.randomUUID().toString()
        messageRepo.appendUser(sessionId, id, listOf(ChatMessagePart.Text(userPrompt)), parentId = null)
        lastId = id
    }

    // 增量回灌：assistant(带调用) + 其后连续 tool 结果合并成一条助手消息（Tool 块带结果文本）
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

    // 终稿文本（自然收尾的总结行）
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

// 回环一次的完整参数（三条域路共用装配形态）。
internal data class ConsolidationLoopRequest(
    val scope: MemoryScope,
    val started: Long,
    val fullReview: Boolean,
    val system: String,
    val userPrompt: String,
    val modelContext: MemoryModelContext,
    val tools: List<Tool>,
    val progressMessageIds: List<String>,
    // MEMORY 会话 id（null = 不落转录，测试/无会话锚场景）
    val memorySessionId: String? = null,
    val onProgress: ((String) -> Unit)? = null,
) {
    fun fail(reason: String) = MemoryConsolidationRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = fullReview,
        error = reason,
        durationMs = System.currentTimeMillis() - started,
    )
}
