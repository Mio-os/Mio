package com.mine.minechat.core.memory.dream

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.memory.tool.NoSceneResolver
import com.mine.minechat.core.memory.tool.PinnedSceneResolver
import com.mine.minechat.core.memory.tool.memoryAutoTools
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.MemoryDreamRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 做梦整理器（方案 §3.6）：单域 Mutex 内的 mini agent 回环——
 * domain 纪律 prompt + 工具（自动摘 delete）→ ChatStreamRepository.stream →
 * 收 ToolCalls → 本地 invoke → role=tool 回填 → 再请求；≤32 步；成功才写进度行。
 *
 * 模型 = 会话当前模型（须 TOOL 能力 + OpenAI 兼容 wire，否则跳过 + 可读原因；方案 §3.6）。
 * dream 消息 ephemeral 不落库；memory.db 只落进度行与产物。
 * 失败不自动重试——scheduler 的 failed 标记决定下次触发（新内容或手动）。
 */
internal class MemoryDreamConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val streamRepo: ChatStreamRepository,
) {
    companion object {
        /** 整理步数上限（方案 §3.10）。 */
        const val MAX_STEPS = 32
    }

    private val scopeLocks = mutableMapOf<String, Mutex>()

    /** SESSION 域整理（单会话，≤12 轮）。 */
    suspend fun consolidateSession(sessionId: String): MemoryDreamRun = withScopeLock("SESSION:$sessionId") {
        val started = System.currentTimeMillis()
        val session = sessionRepo.getById(sessionId)
        if (session == null) return@withScopeLock failedRun(MemoryScope.session(sessionId), started, "会话不存在（可能已删除）。")
        val assistant = assistantRepo.getById(session.assistantId)
        val prepared = runCatching {
            val timeline = messageRepo.getTimeline(sessionId)
            val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
            val pendingMessages = capToTurnBudget(computePendingMessages(timeline.messages, consolidated))
            val card = memoryRepo.readSceneCard(sessionId, timeline.messages.map { it.id }.toSet())
            Triple(
                MemoryDreamPrompts.SESSION_SYSTEM,
                MemoryDreamPrompts.sessionUserPrompt(card?.content, renderTranscript(sessionId, pendingMessages)),
                pendingMessages,
            )
        }.getOrElse { return@withScopeLock failedRun(MemoryScope.session(sessionId), started, "读取会话数据失败：${it.message}") }
        val (system, userPrompt, pending) = prepared

        if (pending.isEmpty()) return@withScopeLock skippedRun(MemoryScope.session(sessionId), started)

        val modelContext = resolveDreamModel(modelRepo, providerRepo, session.modelId ?: assistant?.modelId)
        if (modelContext.error != null) {
            return@withScopeLock failedRun(MemoryScope.session(sessionId), started, modelContext.error)
        }

        val tools = memoryAutoTools(PinnedSceneResolver(sessionId, messageRepo), memoryRepo)
        runLoop(
            scope = MemoryScope.session(sessionId),
            started = started,
            fullReview = false,
            system = system,
            userPrompt = userPrompt,
            modelContext = modelContext,
            tools = tools,
            progressMessageIds = pending.map { it.id },
        )
    }

    /** GLOBAL 域整理（勾组助手全部会话，≤8 会话/批）。[fullReview] = 手动「立即整理」全库检查。 */
    suspend fun consolidateGlobal(fullReview: Boolean): MemoryDreamRun = withScopeLock("GLOBAL") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.global()

        // 喂料：勾了记忆组的助手的会话（按最后活跃倒序 ≤8）
        val sessions = runCatching {
            assistantRepo.assistantsNow()
                .filter { it.localTools.contains(MEMORY_TOOL_ID) }
                .flatMap { assistant -> sessionRepo.observeByAssistant(assistant.id).firstOrNull().orEmpty() }
                .sortedByDescending { it.updatedAt }
                .take(MemoryDreamBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val consolidated = progressDao.getConsolidatedMessageIds("GLOBAL", "").toSet()
        val now = System.currentTimeMillis()
        val batches = sessions.mapNotNull { session ->
            runCatching { messageRepo.getTimeline(session.id).messages }.getOrNull()
                ?.let { session to computePendingMessages(it, consolidated, now) }
        }
        val hasPending = batches.any { it.second.isNotEmpty() }
        if (!fullReview && !hasPending) return@withScopeLock skippedRun(scope, started)

        // 模型取自首个有待整理内容的会话（其当前模型），回退其助手默认模型
        val feedSession = batches.firstOrNull { it.second.isNotEmpty() }?.first
            ?: sessions.firstOrNull()
        val modelId = feedSession?.modelId
            ?: feedSession?.let { sessionRepo.getById(it.id)?.assistantId }
                ?.let { assistantRepo.getById(it)?.modelId }
        val modelContext = resolveDreamModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        val transcripts = batches.joinToString("\n\n") { (session, messages) ->
            renderTranscript(session.id, capToTurnBudget(messages))
        }
        val listing = memoryRepo.getFiles(scope)
            .joinToString("\n") { "${it.path} | ${it.title} | ${it.description}" }

        val tools = memoryAutoTools(NoSceneResolver, memoryRepo)
        runLoop(
            scope = scope,
            started = started,
            fullReview = fullReview,
            system = MemoryDreamPrompts.GLOBAL_SYSTEM,
            userPrompt = MemoryDreamPrompts.globalUserPrompt(listing, transcripts, fullReview),
            modelContext = modelContext,
            tools = tools,
            progressMessageIds = batches.flatMap { (_, messages) -> capToTurnBudget(messages).map { it.id } },
        )
    }

    // ---- 回环 ----

    private suspend fun runLoop(
        scope: MemoryScope,
        started: Long,
        fullReview: Boolean,
        system: String,
        userPrompt: String,
        modelContext: MemoryModelContext,
        tools: List<Tool>,
        progressMessageIds: List<String>,
    ): MemoryDreamRun {
        val provider = modelContext.provider ?: return failedRun(scope, started, "模型上下文缺失。")
        val changedPaths = mutableListOf<String>()
        val deletedPaths = mutableListOf<String>()
        val titles = mutableMapOf<String, String>()
        var finalText: String? = null
        try {
            var history = listOf(
                PromptMessage(role = "system", texts = listOf(system)),
                PromptMessage(role = "user", texts = listOf(userPrompt)),
            )
            var step = 0
            loop@ while (step < MAX_STEPS) {
                step++
                val request = ChatStreamRequest(
                    messages = history,
                    modelId = modelContext.wireId,
                    provider = provider,
                    tools = tools.map { it.definition },
                )
                val text = StringBuilder()
                var calls: List<ToolCall> = emptyList()
                var failure: String? = null
                streamRepo.stream(request).collect { event ->
                    when (event) {
                        is ChatStreamEvent.TextDelta -> text.append(event.text)
                        is ChatStreamEvent.ToolCalls -> calls = event.calls
                        is ChatStreamEvent.Failed -> failure = event.message
                        else -> Unit
                    }
                }
                failure?.let { return failedRun(scope, started, it) }
                if (calls.isEmpty()) {
                    finalText = text.toString().ifBlank { "（模型未产出内容）" }
                    break@loop
                }
                // assistant 回合（带 toolCalls）+ 各工具结果 role=tool 回填
                history += PromptMessage(
                    role = "assistant",
                    texts = listOf(text.toString()),
                    toolCalls = calls,
                )
                for (call in calls) {
                    val tool = tools.find { it.definition.name == call.name }
                    val result = if (tool == null) {
                        com.mine.minechat.core.model.ToolResultContent("❌ 未知工具 ${call.name}。", isError = true)
                    } else {
                        tool.invoke(call.arguments)
                    }
                    if (tool != null && !result.isError) {
                        trackMutation(call, result.text, changedPaths, deletedPaths, titles, memoryRepo, scope)
                    }
                    history += PromptMessage(
                        role = "tool",
                        texts = listOf(result.text),
                        toolCallId = call.id,
                        toolName = call.name,
                    )
                }
            }
            if (finalText == null) finalText = "达到步数上限，中途收尾。" + MemoryDreamPrompts.STEPS_EXHAUSTED_NOTE
            // 成功（无异常）才写进度：失败不写（下次连同新轮次重试）
            recordProgress(progressDao, scope, progressMessageIds)
            return MemoryDreamRun(
                scope = scope,
                finishedAt = System.currentTimeMillis(),
                fullReview = fullReview,
                changedPaths = changedPaths.distinct(),
                deletedPaths = deletedPaths.distinct(),
                titles = titles,
                durationMs = System.currentTimeMillis() - started,
            )
        } catch (t: Throwable) {
            return failedRun(scope, started, t.message ?: t.javaClass.simpleName)
        }
    }

    /** 工具成功行 → 变更路径（「已写入 /xxx」/「已删除 /xxx」形态匹配）。 */
    private suspend fun trackMutation(
        call: ToolCall,
        resultText: String,
        changedPaths: MutableList<String>,
        deletedPaths: MutableList<String>,
        titles: MutableMap<String, String>,
        memoryRepo: MemoryRepository,
        scope: MemoryScope,
    ) {
        val wrote = resultText.startsWith("已写入 ")
        val deleted = resultText.startsWith("已删除 ")
        if (!wrote && !deleted) return
        val path = resultText.substringAfter(' ').substringBefore("（").trim()
        if (path.isEmpty()) return
        if (deleted) {
            deletedPaths += path
        } else {
            changedPaths += path
        }
        if (wrote) {
            runCatching { memoryRepo.getFile(scope, path) }.getOrNull()?.let { file ->
                titles[path] = file.title
            }
        }
    }

    private fun skippedRun(scope: MemoryScope, started: Long) = MemoryDreamRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        error = null,
        durationMs = System.currentTimeMillis() - started,
    )

    private fun failedRun(scope: MemoryScope, started: Long, reason: String) = MemoryDreamRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        error = reason,
        durationMs = System.currentTimeMillis() - started,
    )

    private suspend fun withScopeLock(key: String, block: suspend () -> MemoryDreamRun): MemoryDreamRun {
        val mutex = synchronized(scopeLocks) { scopeLocks.getOrPut(key) { Mutex() } }
        return mutex.withLock { block() }
    }
}
