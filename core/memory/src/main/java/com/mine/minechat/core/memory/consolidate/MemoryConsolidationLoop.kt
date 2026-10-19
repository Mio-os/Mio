package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent

/**
 * 沉淀 agent 回环（自 MemoryConsolidator 拆出守 300 行硬门；行为零变化的纯搬家）：
 * ≤32 步 mini agent——stream 请求带 tools → 收 ToolCalls → 本地 invoke → role=tool 回填 → 再请求；
 * 成功才写进度行（失败下次连同新轮次重试）。
 */
internal class MemoryConsolidationLoop(
    private val streamRepo: ChatStreamRepository,
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
) {
    suspend fun run(request: ConsolidationLoopRequest): MemoryConsolidationRun {
        val scope = request.scope
        val started = request.started
        val modelContext = request.modelContext
        val provider = modelContext.provider
            ?: return request.fail("模型上下文缺失。")
        val changedPaths = mutableListOf<String>()
        val deletedPaths = mutableListOf<String>()
        val titles = mutableMapOf<String, String>()
        var finalText: String? = null
        try {
            var history = listOf(
                PromptMessage(role = "system", texts = listOf(request.system)),
                PromptMessage(role = "user", texts = listOf(request.userPrompt)),
            )
            var step = 0
            loop@ while (step < MemoryConsolidator.MAX_STEPS) {
                step++
                val streamRequest = ChatStreamRequest(
                    messages = history,
                    modelId = modelContext.wireId,
                    provider = provider,
                    tools = request.tools.map { it.definition },
                )
                val text = StringBuilder()
                var calls: List<ToolCall> = emptyList()
                var failure: String? = null
                streamRepo.stream(streamRequest).collect { event ->
                    when (event) {
                        is ChatStreamEvent.TextDelta -> text.append(event.text)
                        is ChatStreamEvent.ToolCalls -> calls = event.calls
                        is ChatStreamEvent.Failed -> failure = event.message
                        else -> Unit
                    }
                }
                failure?.let { return request.fail(it) }
                if (calls.isEmpty()) {
                    finalText = text.toString().ifBlank { "（模型未产出内容）" }
                    break@loop
                }
                // assistant 回合（带 toolCalls）+ 各工具结果 role=tool 回填
                history += PromptMessage(role = "assistant", texts = listOf(text.toString()), toolCalls = calls)
                for (call in calls) {
                    val tool = request.tools.find { it.definition.name == call.name }
                    val result = tool?.invoke(call.arguments)
                        ?: ToolResultContent("❌ 未知工具 ${call.name}。", isError = true)
                    if (tool != null && !result.isError) {
                        trackMutation(call, result.text, changedPaths, deletedPaths, titles, scope)
                    }
                    history += PromptMessage(
                        role = "tool",
                        texts = listOf(result.text),
                        toolCallId = call.id,
                        toolName = call.name,
                    )
                }
            }
            if (finalText == null) finalText = "达到步数上限，中途收尾。" + MemoryConsolidationPrompts.STEPS_EXHAUSTED_NOTE
            // 成功（无异常）才写进度：失败不写（下次连同新轮次重试）
            recordProgress(progressDao, scope, request.progressMessageIds)
            return MemoryConsolidationRun(
                scope = scope,
                finishedAt = System.currentTimeMillis(),
                fullReview = request.fullReview,
                changedPaths = changedPaths.distinct(),
                deletedPaths = deletedPaths.distinct(),
                titles = titles,
                durationMs = System.currentTimeMillis() - started,
            )
        } catch (t: Throwable) {
            return request.fail(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 工具成功行 → 变更路径（「已写入 /xxx」/「已删除 /xxx」形态匹配）。 */
    private suspend fun trackMutation(
        call: ToolCall,
        resultText: String,
        changedPaths: MutableList<String>,
        deletedPaths: MutableList<String>,
        titles: MutableMap<String, String>,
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
}

/** 回环一次的完整参数（三条域路共用装配形态）。 */
internal data class ConsolidationLoopRequest(
    val scope: MemoryScope,
    val started: Long,
    val fullReview: Boolean,
    val system: String,
    val userPrompt: String,
    val modelContext: MemoryModelContext,
    val tools: List<Tool>,
    val progressMessageIds: List<String>,
) {
    fun fail(reason: String) = MemoryConsolidationRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = fullReview,
        error = reason,
        durationMs = System.currentTimeMillis() - started,
    )
}
