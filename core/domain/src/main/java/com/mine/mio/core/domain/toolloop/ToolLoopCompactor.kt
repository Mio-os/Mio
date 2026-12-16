package com.mine.mio.core.domain.toolloop

import com.mine.mio.core.domain.prompt.macro.MacroContext
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.task.CompactionBreaker
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.CompressionOutcome
import com.mine.mio.core.domain.task.CompressionPlanner
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.task.FoldPlan
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.Locale

// 工具循环的轮间瘦身：清旧（就地换占位符）与前缀压缩（摘要成一条 user 消息）。
// 只动本轮回环内存里的 messages，DB 永远全量无损；配对 id 与思考签名块不碰。
class ToolLoopCompactor(
    private val engine: ContextCompressor,
    // 只为模板宏 {{user}}（用户档案名）
    private val settingsRepo: UserProfileRepository,
    private val breaker: CompactionBreaker = CompactionBreaker(maxConsecutiveFailures = MAX_CONSECUTIVE_COMPACT_FAILURES),
) {

    // 按会话隔离的连续压缩失败熔断（彻底杜绝单例字段跨会话污染）
    fun resetCircuitBreaker(sessionId: String = DEFAULT_BREAKER_SESSION) {
        synchronized(breaker) { breaker.clear(sessionId) }
    }

    fun isCircuitOpen(sessionId: String = DEFAULT_BREAKER_SESSION): Boolean =
        synchronized(breaker) { breaker.isPaused(sessionId) }

    val isCircuitOpen: Boolean get() = isCircuitOpen(DEFAULT_BREAKER_SESSION)

    // 轮间预算编排（两段式）：估算越线 → 清旧 → 仍越线 → 前缀压缩；压缩失败降级为只清
    suspend fun shrinkIfNeeded(
        messages: MutableList<PromptMessage>,
        lastUsage: TokenUsage?,
        newResultChars: Int,
        toolDefsChars: Int,
        windowTokens: Int,
        assistant: Assistant,
        sessionConfig: SessionConfig,
        chatModelId: String,
        round: Int,
        toolDefinitions: List<com.mine.mio.core.model.ToolDefinition> = emptyList(),
        additionalCompactInstruction: String? = null,
        skipLlmCompact: Boolean = false,
        onCompactError: (suspend (String) -> Unit)? = null,
        sessionId: String = DEFAULT_BREAKER_SESSION,
    ): MutableList<PromptMessage> {
        val triggerPercent = sessionConfig.compressTriggerPercent
        if (windowTokens <= 0 || triggerPercent <= 0) return messages
        val line = ToolLoopBudget.triggerLine(windowTokens, triggerPercent)
        val estimate = ToolLoopBudget.estimateIncremental(lastUsage, newResultChars)
            ?: ToolLoopBudget.estimateFallback(messages, toolDefsChars)
        if (estimate < line) return messages
        // 一段：渐进清旧（零网络调用）。从保留最近 4 条工具结果开始逐轮递减至 KEEP_LAST_TOOL_RESULT（1），
        // 尽量保住近期工具上下文；降到保底 1 条后若仍越线，再对末条超大结果做保头保尾中段裁剪。
        val toolTextBefore = toolResultChars(messages)
        val totalTools = messages.count { it.role == "tool" }
        var shrunk = messages.toMutableList()
        var after = estimate
        if (totalTools > ToolLoopBudget.KEEP_LAST_TOOL_RESULT) {
            var keepPairs = minOf(INITIAL_KEEP_TOOL_RESULTS, totalTools - 1)
                .coerceAtLeast(ToolLoopBudget.KEEP_LAST_TOOL_RESULT)
            var guard = 0
            while (after >= line && keepPairs >= ToolLoopBudget.KEEP_LAST_TOOL_RESULT && guard++ < MAX_CLEAR_ROUNDS) {
                val next = clearOldToolResults(messages, keepPairs = keepPairs).toMutableList()
                shrunk = next
                after = estimateAfterShrink(lastUsage, newResultChars, toolTextBefore, shrunk, toolDefsChars)
                if (keepPairs == ToolLoopBudget.KEEP_LAST_TOOL_RESULT) break
                keepPairs--
            }
        }
        // 二段：保底 1 条工具结果仍越线 ⇒ 对超大单条工具结果做保头保尾中段裁剪（零 LLM 调用）。
        if (after >= line) {
            val pruned = pruneLargeToolResults(shrunk)
            if (pruned != shrunk) {
                shrunk = pruned.toMutableList()
                after = estimateAfterShrink(lastUsage, newResultChars, toolTextBefore, shrunk, toolDefsChars)
            }
        }
        var action = "clear"
        if (after >= line && !skipLlmCompact) {
            action = "clear+compact"
            compactPrefix(
                messages = shrunk,
                assistant = assistant,
                sessionConfig = sessionConfig,
                chatModelId = chatModelId,
                windowTokens = windowTokens,
                toolDefinitions = toolDefinitions,
                additionalCompactInstruction = additionalCompactInstruction,
                onCompactError = onCompactError,
                sessionId = sessionId,
            )?.let { shrunk = it.toMutableList() }
        }
        if (ProbeGate.agentDebugOn) {
            MineLog.w("Mio", "[工具循环预算] round=$round window=$windowTokens line=$line estimate=$estimate after=$after action=$action")
        }
        return shrunk
    }

    private fun estimateAfterShrink(
        lastUsage: TokenUsage?,
        newResultChars: Int,
        toolTextBefore: Int,
        shrunk: List<PromptMessage>,
        toolDefsChars: Int,
    ): Int = ToolLoopBudget.estimateIncremental(lastUsage, newResultChars)
        ?.let { it - ToolLoopBudget.charsToTokens(toolTextBefore - toolResultChars(shrunk)) }
        ?: ToolLoopBudget.estimateFallback(shrunk, toolDefsChars)

    // 溢出恢复：已确证超限时直接清旧 + 压缩；压缩失败退化为只清
    suspend fun recoverFromOverflow(
        messages: MutableList<PromptMessage>,
        assistant: Assistant,
        sessionConfig: SessionConfig,
        chatModelId: String,
        windowTokens: Int,
        toolDefinitions: List<com.mine.mio.core.model.ToolDefinition> = emptyList(),
        additionalCompactInstruction: String? = null,
        sessionId: String = DEFAULT_BREAKER_SESSION,
    ): MutableList<PromptMessage> {
        val cleared = clearOldToolResults(messages, ToolLoopBudget.KEEP_LAST_TOOL_RESULT).toMutableList()
        return (compactPrefix(
            messages = cleared,
            assistant = assistant,
            sessionConfig = sessionConfig,
            chatModelId = chatModelId,
            windowTokens = windowTokens,
            toolDefinitions = toolDefinitions,
            additionalCompactInstruction = additionalCompactInstruction,
            sessionId = sessionId,
        ) ?: cleared).toMutableList()
    }

    // 前缀摘要压缩：[system 不动] + [user: 摘要] + 保尾；返回 null = 不压/熔断/压失败。
    // 同模型优先走 KV 复用压缩（原 tools + system + prefix + 末尾 user 指令），独立压缩小模型或降级时走文本压缩通道。
    suspend fun compactPrefix(
        messages: List<PromptMessage>,
        assistant: Assistant,
        sessionConfig: SessionConfig,
        chatModelId: String,
        windowTokens: Int,
        toolDefinitions: List<com.mine.mio.core.model.ToolDefinition> = emptyList(),
        additionalCompactInstruction: String? = null,
        onCompactError: (suspend (String) -> Unit)? = null,
        sessionId: String = DEFAULT_BREAKER_SESSION,
    ): List<PromptMessage>? {
        val key = sessionId.ifBlank { DEFAULT_BREAKER_SESSION }
        if (isCircuitOpen(key)) return null
        val split = splitForCompact(messages, ToolLoopBudget.retainTokens(windowTokens)) ?: return null
        // 前缀 → 伪 ChatMessage 喂引擎（renderHistory 只取 Text part；工具结果此时已清成占位符，天然短）
        val fabricated = split.prefix.mapIndexedNotNull { i, m ->
            val text = m.texts.joinToString("\n").trim()
            if (text.isEmpty()) return@mapIndexedNotNull null
            ChatMessage(
                id = "inloop_$i",
                // tool 结果按用户侧资料渲染（Anthropic 语义里 tool_result 就住在 user 侧）
                role = if (m.role == "assistant") ChatRole.Assistant else ChatRole.User,
                parts = listOf(ChatMessagePart.Text(text)),
            )
        }
        if (fabricated.isEmpty()) return null
        val targetModelId = TaskModelResolver.compressModelId(sessionConfig).ifBlank { chatModelId }
        val targetTokens = CompressionPlanner.targetTokensFor(
            sessionConfig.compressRatio,
            CompressionBudget.estimateMessagesTokens(fabricated),
        )
        val locale = Locale.getDefault().toLanguageTag()
        // 同模型优先：复用主对话 tools + system + prefix，直接命中云端 KV 缓存
        if (targetModelId == chatModelId) {
            val inline = try {
                engine.compressInlineWithPrefix(
                    prefixMessages = split.system + split.prefix,
                    tools = toolDefinitions,
                    modelId = chatModelId,
                    targetTokens = targetTokens,
                    locale = locale,
                    additionalInstruction = additionalCompactInstruction,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                CompressionOutcome.Failed("同前缀压缩异常")
            }
            if (inline is CompressionOutcome.Success) {
                synchronized(breaker) { breaker.noteAutoSuccess(key) }
                return assembleCompacted(split, inline.content)
            }
        }
        val profile = try {
            settingsRepo.userProfile.first()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            synchronized(breaker) { breaker.noteAutoFailure(key) }
            onCompactError?.invoke(t.message ?: "读取用户档案失败")
            return null // 档案取不到只是少一段宏替换，不至于停整个生成
        }
        val plan = FoldPlan(
            foldedMessages = fabricated,
            // id 只被落库路径（applyTo/insertSummary）消费，in-loop 不走那条路——占位即可
            foldedFromId = "inloop",
            foldedToId = "inloop",
            keepMessages = emptyList(),
            modelId = targetModelId,
            // 摘要目标 = 折叠区 ÷ 压缩比，与会话级 CompressionPlanner.decide 同源（两条路径一种粒度）
            targetTokens = targetTokens,
        )
        val outcome = try {
            engine.compress(plan, MacroContext(user = profile.name, char = assistant.name), locale)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            synchronized(breaker) { breaker.noteAutoFailure(key) }
            onCompactError?.invoke(t.message ?: t.javaClass.simpleName)
            return null
        }
        return when (outcome) {
            is CompressionOutcome.Failed -> {
                synchronized(breaker) { breaker.noteAutoFailure(key) }
                onCompactError?.invoke(outcome.reason)
                null
            }
            is CompressionOutcome.Success -> {
                synchronized(breaker) { breaker.noteAutoSuccess(key) }
                assembleCompacted(split, outcome.content)
            }
        }
    }

    private fun toolResultChars(messages: List<PromptMessage>): Int =
        messages.filter { it.role == "tool" }.sumOf { m -> m.texts.sumOf { it.length } }

    // 压缩切分产物：system / prefix / tail
    internal data class CompactSplit(
        val system: List<PromptMessage>,
        val prefix: List<PromptMessage>,
        val tail: List<PromptMessage>,
    )

    companion object {
        // 旧工具结果占位符（调用入参仍保留在配对的 assistant 消息里）
        internal const val CLEARED_PLACEHOLDER = "[旧工具结果已清除：调用入参保留于 assistant 消息]"

        // 摘要行前缀：说明这是进度摘要而非用户新指令
        internal const val SUMMARY_PREFIX = "（以下是本任务此前进度的摘要，请据此继续）\n\n"

        // 逐级多清一轮的上限（防无限循环）
        private const val MAX_CLEAR_ROUNDS = 8
        internal const val MAX_CONSECUTIVE_COMPACT_FAILURES = 3
        private const val DEFAULT_BREAKER_SESSION = "__default__"
        private const val INITIAL_KEEP_TOOL_RESULTS = 4
        internal const val LAST_RESULT_PRUNE_THRESHOLD_CHARS = 8_192
        internal const val LAST_RESULT_HEAD_CHARS = 4_096
        internal const val LAST_RESULT_TAIL_CHARS = 1_024
        internal const val PRUNED_MIDDLE_MARKER = "\n\n[...工具结果中段已压缩裁剪...]\n\n"

        // 压缩产物组装：[system 原样] + [user: 摘要] + tail 原样
        internal fun assembleCompacted(split: CompactSplit, summary: String): List<PromptMessage> =
            split.system + PromptMessage("user", listOf(SUMMARY_PREFIX + summary)) + split.tail

        // 清旧工具结果：保最近 keepPairs 个 tool 消息，更早的文本换占位符；不删消息、不动配对与签名块
        fun clearOldToolResults(messages: List<PromptMessage>, keepPairs: Int): List<PromptMessage> {
            val toolIndices = messages.indices.filter { messages[it].role == "tool" }
            if (toolIndices.size <= keepPairs) return messages
            val cutoff = toolIndices[toolIndices.size - keepPairs]
            return messages.mapIndexed { i, m ->
                if (i < cutoff && m.role == "tool") m.copy(texts = listOf(CLEARED_PLACEHOLDER)) else m
            }
        }

        // 零 LLM 中段裁剪：对超阈值的残留 tool 消息保头保尾，保护配对与非文本块不动。
        internal fun pruneLargeToolResults(
            messages: List<PromptMessage>,
            thresholdChars: Int = LAST_RESULT_PRUNE_THRESHOLD_CHARS,
            headChars: Int = LAST_RESULT_HEAD_CHARS,
            tailChars: Int = LAST_RESULT_TAIL_CHARS,
        ): List<PromptMessage> {
            var changed = false
            val out = messages.map { m ->
                if (m.role != "tool") return@map m
                val joined = m.texts.joinToString("\n")
                if (joined.length <= thresholdChars || joined == CLEARED_PLACEHOLDER) return@map m
                changed = true
                m.copy(texts = listOf(joined.take(headChars) + PRUNED_MIDDLE_MARKER + joined.takeLast(tailChars)))
            }
            return if (changed) out else messages
        }

        // 压缩切分：保尾 retainTokens token、整对不切（尾部首条若是 tool 则边界前移吃进 assistant 伙伴）；无可摘要文本返回 null
        internal fun splitForCompact(messages: List<PromptMessage>, retainTokens: Int): CompactSplit? {
            val system = messages.filter { it.role == "system" } // ST 管线产物，永不动
            val body = messages.filterNot { it.role == "system" }
            if (body.isEmpty()) return null
            var acc = 0
            var tailStart = body.size
            for (i in body.size - 1 downTo 0) {
                acc += ToolLoopBudget.messageTokens(body[i])
                tailStart = i
                if (acc >= retainTokens && i > 0) break
            }
            // 整对不切：尾部首条若是 tool，说明它的 assistant 伙伴留在前缀里 = 孤儿结果，边界前移吃进伙伴
            while (tailStart > 0 && body[tailStart].role == "tool") tailStart--
            if (tailStart == 0) return null
            val prefix = body.subList(0, tailStart)
            if (prefix.all { it.texts.joinToString("").isBlank() }) return null
            return CompactSplit(system, prefix.toList(), body.subList(tailStart, body.size).toList())
        }
    }
}