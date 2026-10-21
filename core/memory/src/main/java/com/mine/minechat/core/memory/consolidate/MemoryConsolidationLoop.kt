package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentProgress
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage

/**
 * 沉淀 agent 回环（已平移上 TaskAgentRunner 底座，本类 = 消费者薄壳）：装配回环型 Spec
 * （tools = memory 自动组、maxSteps = 32）+ 沉淀侧失败语义（**吞一切 Throwable → 失败行，含取消**
 * ——现状口径平移）+ 成功才写进度行（失败下次连同新轮次重试）+ 进度转发（D13 过程可见态）。
 *
 * usage = runner 账本透传进 run 行（T2 起落 memory_runs 两列；失败 run = null）。
 */
internal class MemoryConsolidationLoop(
    streamRepo: ChatStreamRepository,
    private val progressDao: MemoryProgressDao,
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
                ),
            )
            when (outcome) {
                is TaskAgentOutcome.Failed -> request.fail(outcome.reason)
                // 自然收尾与步数耗尽都按成功收尾（步数耗尽的收尾话术仅是控制流死值，账目口径不变）
                is TaskAgentOutcome.Success ->
                    recordSuccess(request, outcome.result.usage, changedFiles, deletedFiles)
                is TaskAgentOutcome.StepsExhausted ->
                    recordSuccess(request, outcome.result.usage, changedFiles, deletedFiles)
            }
        } catch (t: Throwable) {
            request.fail(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 成功收尾公共段：成功（无异常）才写进度——失败不写（下次连同新轮次重试）；usage 进 run 行账本。 */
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

    /** 工具成功行 → 变更文件名（「已写入 名（version）」/「已删除 名」形态匹配；名字即展示名，无需回查）。 */
    private data class FileMutation(val name: String, val deleted: Boolean)

    private fun parseMutation(resultText: String): FileMutation? {
        val wrote = resultText.startsWith("已写入 ")
        val deleted = resultText.startsWith("已删除 ")
        if (!wrote && !deleted) return null
        val name = resultText.substringAfter(' ').substringBefore("（").trim()
        if (name.isEmpty()) return null
        return FileMutation(name, deleted)
    }

    /** 进度事件 → 展示行（顺手累积变更/删除账——与产物追踪同一解析，一处维护）。 */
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

/** 回环一次的完整参数（三条域路共用装配形态）。[onProgress] = D13 过程可见态转发（展示行）。 */
internal data class ConsolidationLoopRequest(
    val scope: MemoryScope,
    val started: Long,
    val fullReview: Boolean,
    val system: String,
    val userPrompt: String,
    val modelContext: MemoryModelContext,
    val tools: List<Tool>,
    val progressMessageIds: List<String>,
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
