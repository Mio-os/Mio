package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionForkRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.model.MEMORY_PRESET_ID
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.domain.automation.isStorySession
import com.mine.minechat.core.domain.prompt.memory.StorySceneMemory
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.flow.first
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 沉淀整理器（2026-11-09 派发统一立法：沉淀 = 被派发的主聊天，不再走私有回环）：
// 会话路 = 真 fork（待整理窗口按消息树结构拷进 MEMORY 子会话）+ 经 SessionTurnService 跑一轮主管线生成；
// 预设/世界书/正则/工具组全部走 SessionConfig（preset 钉内置记忆预设、工具组默认只勾记忆组，用户可编辑）；
// 全局路委托 [MemoryGlobalConsolidator]（map 提取 + reduce 融合，reduce 同口径走 MEMORY 会话）。
// 自动记忆开关与工具组无关（三级继承：会话 → 助手 → 全局），闸门在调度器；本类只管跑。
internal class MemoryConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val forkRepo: SessionForkRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    providerRepo: ProviderRepository,
    streamRepo: ChatStreamRepository,
    turns: Lazy<SessionTurnService>,
    private val automation: AutomationRepository? = null,
) {
    private val scopeLocks = mutableMapOf<String, Mutex>()
    private val turnDispatcher = MemoryTurnDispatcher(progressDao, turns)
    private val globalPath = MemoryGlobalConsolidator(
        memoryRepo = memoryRepo,
        progressDao = progressDao,
        messageRepo = messageRepo,
        sessionRepo = sessionRepo,
        assistantRepo = assistantRepo,
        modelRepo = modelRepo,
        providerRepo = providerRepo,
        streamRepo = streamRepo,
        turnDispatcher = turnDispatcher,
        automation = automation,
    )

    // 会话路整理：待整理 ≤12 轮窗口 fork 进 MEMORY 子会话 → 派发一轮 → 终局桥接回 run 行。
    // 模型 = 会话当前模型（回退助手模型）；forceAssistantModel = 助手批量档。
    suspend fun consolidateConversation(
        sessionId: String,
        forceAssistantModel: Boolean = false,
        recipe: AutomationTask? = null,
    ): MemoryConsolidationRun = withScopeLock("SESSION:$sessionId") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.session(sessionId)
        val session = sessionRepo.getById(sessionId)
            ?: return@withScopeLock failedRun(scope, started, "会话不存在（可能已删除）。")
        if (isStorySession(session, automation?.tasks?.first().orEmpty())) {
            return@withScopeLock skippedRun(scope, started, "小说剧情按消息版本保存。")
        }
        val assistant = assistantRepo.getById(session.assistantId)
            ?: return@withScopeLock failedRun(scope, started, "所属助手不存在（可能已删除）。")

        // 喂料 = 待整理窗口（链上消息 ∖ 已整理进度，7 天窗，尾部整轮裁 ≤12）
        val pending = runCatching {
            val timeline = messageRepo.getTimeline(sessionId)
            if (timeline.messages.any { it.parts.any(StorySceneMemory::isSubmission) }) {
                return@withScopeLock skippedRun(scope, started, "会话含分支剧情。")
            }
            val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
            capToTurnBudget(computePendingMessages(timeline.messages, consolidated))
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话数据失败：${it.message}") }
        if (pending.isEmpty()) return@withScopeLock skippedRun(scope, started, "无待整理内容")

        val modelId = recipe?.modelId?.takeIf { it.isNotBlank() }
            ?: if (forceAssistantModel) assistant.modelId else session.modelId ?: assistant.modelId
        // MEMORY 会话 = 被派发的主聊天：配置继承源会话，preset 钉记忆预设、工具组默认只勾记忆组
        val base = session.config ?: SessionConfig.of(assistant)
        val memorySessionId = createMemorySession(
            sessionRepo = sessionRepo,
            assistantId = assistant.id,
            parentSessionId = sessionId,
            depth = 1,
            modelId = modelId,
            config = base.copy(
                presetId = recipe?.presetId.orEmpty().ifBlank { MEMORY_PRESET_ID },
                localTools = recipe?.toolGroups.orEmpty().ifEmpty { listOf(MEMORY_TOOL_ID) },
                enabledMcpTools = emptyList(),
            ),
        )
        // 真 fork：待整理窗口按原结构拷进子会话（用户轮/助手轮/图片/工具过程全保真，非文本转述）
        runCatching { forkRepo.forkWindow(sessionId, memorySessionId, pending.map { it.id }) }
            .onFailure { return@withScopeLock failedRun(scope, started, "拷贝待整理对话失败：${it.message}") }
        turnDispatcher.dispatch(
            scope = scope,
            started = started,
            fullReview = false,
            memorySessionId = memorySessionId,
            modelId = modelId,
            task = recipe?.prompt.orEmpty().ifBlank { MemoryConsolidationPrompts.CONVERSATION_TASK },
            progressMessageIds = pending.map { it.id },
        )
    }

    // 全局路：map-reduce 委托（域级互斥由本类收口）；taskModelId = 任务三件套的模型绑定（空 = 回退会话模型）
    suspend fun consolidateGlobal(fullReview: Boolean, taskModelId: String = "", recipe: AutomationTask? = null): MemoryConsolidationRun = withScopeLock("GLOBAL") {
        globalPath.run(fullReview, taskModelId, recipe)
    }

    private suspend fun withScopeLock(key: String, block: suspend () -> MemoryConsolidationRun): MemoryConsolidationRun {
        val mutex = synchronized(scopeLocks) { scopeLocks.getOrPut(key) { Mutex() } }
        return mutex.withLock { block() }
    }
}
