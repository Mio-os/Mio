package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.tool.PinnedConversationResolver
import com.mine.minechat.core.memory.tool.memoryAutoTools
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 沉淀整理器（两路，框架派发的后台子代理：MEMORY 会话承载过程、回传恒 null）：
// 会话路 = mini agent 回环双桶落笔（会话桶 + 角色桶），MEMORY 会话挂源会话名下；
// 全局路委托 [MemoryGlobalConsolidator]（map-reduce，MEMORY 会话挂系统代理名下）。
// 自动记忆开关与工具组无关（三级继承：会话 → 助手 → 全局），闸门在调度器；本类只管跑。
internal class MemoryConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    configRepo: ConfigRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    streamRepo: ChatStreamRepository,
) {
    companion object {
        // 整理步数上限。
        const val MAX_STEPS = 32
    }

    private val scopeLocks = mutableMapOf<String, Mutex>()
    private val agentLoop = MemoryConsolidationLoop(streamRepo, progressDao, messageRepo)
    private val globalPath = MemoryGlobalConsolidator(
        memoryRepo = memoryRepo,
        progressDao = progressDao,
        messageRepo = messageRepo,
        sessionRepo = sessionRepo,
        assistantRepo = assistantRepo,
        configRepo = configRepo,
        modelRepo = modelRepo,
        providerRepo = providerRepo,
        streamRepo = streamRepo,
        agentLoop = agentLoop,
    )

    // 会话路整理：本会话 ≤12 轮 → 会话桶 + 角色桶双落笔；进度键 = SESSION:sessionId。
    // forceAssistantModel = 助手批量档（助手记忆的整理用助手模型）；会话路默认会话模型回退助手模型。
    suspend fun consolidateConversation(
        sessionId: String,
        forceAssistantModel: Boolean = false,
        onProgress: ((String) -> Unit)? = null,
    ): MemoryConsolidationRun = withScopeLock("SESSION:$sessionId") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.session(sessionId)
        val session = sessionRepo.getById(sessionId)
            ?: return@withScopeLock failedRun(scope, started, "会话不存在（可能已删除）。")
        val assistant = assistantRepo.getById(session.assistantId)
            ?: return@withScopeLock failedRun(scope, started, "所属助手不存在（可能已删除）。")

        // 喂料：12 轮 pending + 会话桶清单 + 角色桶清单（基线在，模型自行合并更新）
        val pending = runCatching {
            val timeline = messageRepo.getTimeline(sessionId)
            val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
            capToTurnBudget(computePendingMessages(timeline.messages, consolidated))
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话数据失败：${it.message}") }
        if (pending.isEmpty()) return@withScopeLock skippedRun(scope, started, "无待整理内容")

        val sessionListing = memoryRepo.getFiles(scope)
            .joinToString("\n") { "${it.name} | ${it.description}" }
        val assistantListing = memoryRepo.getFiles(MemoryScope.assistant(assistant.id))
            .joinToString("\n") { "${it.name} | ${it.description}" }

        val modelId = if (forceAssistantModel) assistant.modelId else session.modelId ?: assistant.modelId
        val modelContext = resolveConsolidationModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        val tools = memoryAutoTools(PinnedConversationResolver(sessionId, assistant.id), memoryRepo)
        agentLoop.run(
            ConsolidationLoopRequest(
                scope = scope,
                started = started,
                fullReview = false,
                system = MemoryConsolidationPrompts.CONVERSATION_SYSTEM,
                userPrompt = MemoryConsolidationPrompts.conversationUserPrompt(
                    sessionListing,
                    assistantListing,
                    renderTranscript(sessionId, pending),
                ),
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = pending.map { it.id },
                memorySessionId = createMemorySession(
                    sessionRepo = sessionRepo,
                    assistantId = assistant.id,
                    parentSessionId = sessionId,
                    depth = 1,
                    modelId = modelId,
                ),
                onProgress = onProgress,
            ),
        )
    }

    // 全局路：map-reduce 委托（域级互斥由本类收口）
    suspend fun consolidateGlobal(
        fullReview: Boolean,
        onProgress: ((String) -> Unit)? = null,
    ): MemoryConsolidationRun = withScopeLock("GLOBAL") {
        globalPath.run(fullReview, onProgress)
    }

    private suspend fun withScopeLock(key: String, block: suspend () -> MemoryConsolidationRun): MemoryConsolidationRun {
        val mutex = synchronized(scopeLocks) { scopeLocks.getOrPut(key) { Mutex() } }
        return mutex.withLock { block() }
    }
}
