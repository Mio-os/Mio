package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.BeforeRunKnowledge
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.BEFORE_RUN_KNOWLEDGE_TASK_ID
import com.mine.minechat.core.model.KnowledgeSearchHit
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal class BeforeRunKnowledgeAction(
    private val tasks: AutomationRepository,
    private val bases: KnowledgeBaseRepository,
    private val index: KnowledgeIndexRepository,
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    streams: ChatStreamRepository,
) : BeforeRunKnowledge {
    private val agent = TaskAgentRunner(streams)

    override suspend fun retrieve(
        identity: TurnIdentity,
        assistantId: String,
        knowledgeBaseId: String,
        sessionModelId: String,
        input: String,
    ): String {
        if (identity.runSource != RunSource.USER || (identity.rootSessionId != null && identity.rootSessionId != identity.sessionId) ||
            identity.sessionId.isBlank() || knowledgeBaseId.isBlank() || input.isBlank()
        ) return ""

        val started = System.currentTimeMillis()
        return runRecoverable("读取回答前检索配置") {
            val task = tasks.getById(BEFORE_RUN_KNOWLEDGE_TASK_ID) ?: return@runRecoverable ""
            if (!task.enabled) return@runRecoverable ""
            val inScope = when (task.anchorType) {
                "GLOBAL" -> true
                "ASSISTANT" -> task.anchorId == assistantId
                "SESSION" -> task.anchorId == identity.sessionId
                else -> false
            }
            if (!inScope) return@runRecoverable ""
            val library = bases.getById(knowledgeBaseId)
            if (library == null || library.embeddingModelId.isBlank() || models.getById(library.embeddingModelId) == null) {
                record(identity.sessionId, started, AutomationRunStatus.SKIPPED, "未绑定可检索的知识库")
                return@runRecoverable ""
            }
            val query = input.trim().take(MAX_INPUT)
            val rewrite = runRecoverable("改写检索查询") {
                withTimeoutOrNull(REWRITE_TIMEOUT_MS) {
                    rewriteQuery(task.modelId.ifBlank { sessionModelId }, query)
                }
            }
            val hits = runRecoverable("回答前知识库检索") {
                withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                    index.search(library.id, rewrite ?: query).hits
                }
            }
            when {
                hits == null -> record(identity.sessionId, started, AutomationRunStatus.FAILED, "检索失败或超时")
                hits.isEmpty() -> record(identity.sessionId, started, AutomationRunStatus.SKIPPED, "没有命中")
                else -> record(identity.sessionId, started, AutomationRunStatus.COMPLETED)
            }
            hits.orEmpty().toExcerpt()
        }.orEmpty()
    }

    private suspend fun rewriteQuery(modelId: String, query: String): String? {
        val model = models.getById(modelId) ?: return null
        val provider = providers.getById(model.providerId) ?: return null
        val result = agent.run(
            TaskAgentSpec(
                seed = listOf(
                    PromptMessage("system", listOf("Rewrite the input as a short knowledge-base search query. Preserve the input language and named entities. Return only the query.")),
                    PromptMessage("user", listOf(query)),
                ),
                wireModelId = model.wireId,
                provider = provider,
            ),
        )
        return (result as? TaskAgentOutcome.Success)?.result?.text
            ?.trim()?.take(MAX_QUERY)?.takeIf { it.isNotBlank() }
    }

    private suspend fun record(sessionId: String, started: Long, status: AutomationRunStatus, reason: String? = null) {
        val now = System.currentTimeMillis()
        runRecoverable("记录回答前检索结果") {
            tasks.recordRun(
                AutomationRun(
                    taskId = BEFORE_RUN_KNOWLEDGE_TASK_ID,
                    sessionId = sessionId,
                    startedAt = started,
                    finishedAt = now,
                    status = status,
                    error = reason,
                    durationMs = now - started,
                ),
            )
        }
    }

    private suspend fun <T> runRecoverable(label: String, action: suspend () -> T): T? =
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MineLog.w("BeforeRunKnowledge", label + "失败")
            null
        }

    private fun List<KnowledgeSearchHit>.toExcerpt(): String = asSequence()
        .filter { it.text.isNotBlank() }
        .take(MAX_HITS)
        .joinToString("\n\n") { hit -> "来源：${hit.docName.take(160)}\n${hit.text.take(MAX_EXCERPT)}" }

    private companion object {
        const val MAX_INPUT = 4_000
        const val MAX_QUERY = 512
        const val MAX_HITS = 5
        const val MAX_EXCERPT = 1_200
        const val REWRITE_TIMEOUT_MS = 5_000L
        const val SEARCH_TIMEOUT_MS = 8_000L
    }
}
