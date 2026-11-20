package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.automation.isStorySession
import com.mine.minechat.core.domain.prompt.memory.StorySceneMemory
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.session.*
import com.mine.minechat.core.domain.task.agent.*
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.memory.dao.MemoryChangeDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.MemoryVersionConflict
import com.mine.minechat.core.memory.tool.MemoryToolRuns
import com.mine.minechat.core.model.*
import kotlinx.coroutines.flow.first
import java.util.UUID

internal class MemoryConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val forkRepo: SessionForkRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    streamRepo: ChatStreamRepository,
    turns: Lazy<SessionTurnService>,
    private val automation: AutomationRepository,
    private val runs: MemoryToolRuns,
    private val config: ConfigRepository,
    private val presets: PresetRepository,
    private val journal: MemoryChangeDao,
) {
    private val dispatcher = MemoryTurnDispatcher(turns)
    private val fileAgent = TaskAgentRunner(streamRepo)

    suspend fun pending(sessionId: String) = pending(sessionId, null, messageRepo.getTimeline(sessionId).messages)

    private suspend fun pending(sessionId: String, range: Pair<String, String>?, chain: List<ChatMessage>): List<ChatMessage> {
        if (chain.any { it.parts.any(StorySceneMemory::isSubmission) }) return emptyList()
        val completed = com.mine.minechat.core.domain.consolidation.completedMemoryConversation(chain)
        val selected = if (range == null) {
            val done = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
            computePendingMessages(completed, done)
        } else {
            val start = completed.indexOfFirst { it.id == range.first }
            val end = completed.indexOfFirst { it.id == range.second }
            require(start >= 0 && end >= start) { "所选消息不在当前已完成分支或顺序有误。" }
            completed.subList(start, end + 1)
        }
        val forgotten = journal.forgottenSources(sessionId).toSet()
        return selected.filterNot { it.id in forgotten }
    }

    suspend fun conversation(id: String, task: AutomationTask?, manual: Boolean, range: Pair<String, String>? = null): MemoryConsolidationRun {
        val start = System.currentTimeMillis()
        val scope = MemoryScope.session(id)
        val session = sessionRepo.getById(id) ?: return skippedRun(scope, start, "来源会话已删除")
        if (session.sessionType != SessionType.MAIN || isStorySession(session, automation.tasks.first())) {
            return skippedRun(scope, start, "仅整理普通主会话")
        }
        val assistant = assistantRepo.getById(session.assistantId) ?: return skippedRun(scope, start, "助手已删除")
        val chain = messageRepo.getTimeline(id).messages
        if (chain.any { it.parts.any(StorySceneMemory::isSubmission) }) return skippedRun(scope, start, "小说正史由场景工具管理")
        val messages = pending(id, range, chain)
        if (messages.isEmpty() && (!manual || range != null)) return skippedRun(scope, start, "无待整理内容")
        check(task == null || MEMORY_TOOL_ID in task.toolGroups) { "任务未启用记忆工具，已保留待整理进度" }
        val base = AgentConfigResolver.forSession(session, assistant)
        val model = task?.modelId ?: base.chatModelId
        check(model.isNotBlank()) { "请先配置整理使用的聊天模型" }
        val owner = ConversationMemoryOwner(id, assistant.id)
        val updated = mutableSetOf<String>()
        val deleted = mutableSetOf<String>()
        var usage: TokenUsage? = null
        for (window in memoryWindows(messages).ifEmpty { listOf(emptyList()) }) {
            val ids = window.map { it.id }
            val child = createMemorySession(sessionRepo, assistant.id, id, 1, model,
                base.copy(presetId = MEMORY_PRESET_ID, localTools = listOf(MEMORY_TOOL_ID)), task)
            if (ids.isNotEmpty()) forkRepo.forkWindow(id, child, ids)
            retryConflict { conflict ->
                val batch = runs.batch(child, scope, owner, ids, window.associate { it.id to it.createdAt })
                runs.using(batch) {
                    val correction = conflict?.let { "上次提交失败：$it。暂存改动已丢弃，请重新读文件并保留较新的来源。" }.orEmpty()
                    val result = dispatcher.run(child, model, correction + MemoryConsolidationPrompts.conversation(window))
                    check(result.status == SessionTurnResult.Status.COMPLETED) { result.error ?: "整理已中止" }
                    check(sessionRepo.getById(id) != null) { "来源会话已删除" }
                    val changes = batch.commit(ids)
                    updated += changes.first
                    deleted += changes.second
                    usage = result.usage
                }
            }
        }
        return MemoryConsolidationRun(scope, System.currentTimeMillis(), changedFiles = updated.toList(),
            deletedFiles = deleted.toList(), durationMs = System.currentTimeMillis() - start, usage = usage)
    }

    suspend fun files(scope: MemoryScope): MemoryConsolidationRun {
        val start = System.currentTimeMillis()
        val assistant = if (scope.type == MemoryScopeType.ASSISTANT) assistantRepo.getById(scope.id) else null
        if (scope.type == MemoryScopeType.ASSISTANT && assistant == null) return skippedRun(scope, start, "助手已删除")
        if (memoryRepo.getFiles(scope).isEmpty()) return skippedRun(scope, start, "当前范围没有记忆文件")
        val model = resolveConsolidationModel(modelRepo, providerRepo, assistant?.modelId?.takeIf(String::isNotBlank) ?: config.global().chatModelId)
        check(model.error == null) { model.error.orEmpty() }
        val preset = checkNotNull(presets.getById(MEMORY_PRESET_ID)) { "找不到整理预设" }
        val seed = preset.entries.filter { it.mounted && it.enabled && !it.marker && it.content.isNotBlank() }
            .map { PromptMessage(it.role, listOf(it.content)) }
        val owner = ConversationMemoryOwner(null, assistant?.id)
        return retryConflict {
            val batch = runs.batch(UUID.randomUUID().toString(), scope, owner, emptyList())
            runs.using(batch) {
                val result = fileAgent.run(TaskAgentSpec(seed + PromptMessage("user", listOf(MemoryConsolidationPrompts.FILES)),
                    checkNotNull(model.model), checkNotNull(model.provider), runs.tools(), maxSteps = 32,
                    toolIdentity = TurnIdentity(batch.id, runSource = RunSource.MEMORY)))
                check(result is TaskAgentOutcome.Success) { (result as? TaskAgentOutcome.Failed)?.reason ?: "整理未完成" }
                if (assistant != null) check(assistantRepo.getById(assistant.id) != null) { "助手已删除" }
                val (updated, deleted) = batch.commit(emptyList())
                MemoryConsolidationRun(scope, System.currentTimeMillis(), fullReview = true, changedFiles = updated,
                    deletedFiles = deleted, durationMs = System.currentTimeMillis() - start, usage = result.result.usage)
            }
        }
    }

    private suspend fun <T> retryConflict(block: suspend (String?) -> T): T = try {
        block(null)
    } catch (e: MemoryVersionConflict) {
        block(e.message)
    }
}

// Preserve chronological order and keep replies with the user turn which started them.
internal fun memoryWindows(messages: List<ChatMessage>): List<List<ChatMessage>> {
    val windows = mutableListOf<List<ChatMessage>>()
    var start = 0
    var turns = 0
    messages.forEachIndexed { index, message ->
        if (message.role == ChatRole.User && ++turns > ConsolidationBudget.MAX_TURNS_PER_CONVERSATION) {
            windows += messages.subList(start, index)
            start = index
            turns = 1
        }
    }
    if (start < messages.size) windows += messages.subList(start, messages.size)
    return windows
}
