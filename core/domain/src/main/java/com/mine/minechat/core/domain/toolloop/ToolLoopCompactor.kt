package com.mine.minechat.core.domain.toolloop

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.task.CompressionBudget
import com.mine.minechat.core.domain.task.CompressionOutcome
import com.mine.minechat.core.domain.task.CompressionPlanner
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.task.FoldPlan
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * 工具循环的轮间瘦身：**清旧**（就地换占位符，零网络调用）与**压缩**
 * （前缀摘要成一条 user 消息，复用 [ContextCompressor]）。
 *
 * 两条协议安全线：
 *  - 清旧只动 tool 结果的文本（tool_result 是模型可编辑数据）；配对 id 与思考签名块一概不碰。
 *  - 压缩整条消息换出（摘要行 + 保尾），边界永不切在 assistant（带调用）与其 tool 结果之间——
 *    孤儿配对在三家协议上都是 400。
 *
 * in-loop 纯内存：每次 generate 从 DB 全量历史重组，这里只改本轮回环里的 `messages`，DB 永远全量无损。
 */
class ToolLoopCompactor(
    private val engine: ContextCompressor,
    /** 只为模板宏 `{{user}}`（用户档案名），与 feature:chat `ChatCompressor` 同源取法。 */
    private val settingsRepo: SettingsRepository,
) {

    /**
     * 轮间预算编排（两段式）：估算越线 → 清旧 → 仍越线 → 前缀压缩。
     * `windowTokens` 为 0（聊天模型行缺失）⇒ 预算闸禁用，原样返回。
     * 任何压缩失败都降级为只清不压，绝不阻塞生成。
     */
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
    ): MutableList<PromptMessage> {
        if (windowTokens <= 0) return messages
        val line = ToolLoopBudget.triggerLine(windowTokens)
        val estimate = ToolLoopBudget.estimateIncremental(lastUsage, newResultChars)
            ?: ToolLoopBudget.estimateFallback(messages, toolDefsChars)
        if (estimate < line) return messages
        // 一段：清旧（零网络调用）。按 token 预算清到估算回落到触发线下，只保留最后一条结果作协议安全底线。
        val toolTextBefore = toolResultChars(messages)
        var shrunk = clearOldToolResults(messages, keepPairs = ToolLoopBudget.KEEP_LAST_TOOL_RESULT).toMutableList()
        // 清后重估：增量基准（上轮真实数）只减被清走的量；兜底口径直接按清后消息重算
        var after = ToolLoopBudget.estimateIncremental(lastUsage, newResultChars)
            ?.let { it - ToolLoopBudget.charsToTokens(toolTextBefore - toolResultChars(shrunk)) }
            ?: ToolLoopBudget.estimateFallback(shrunk, toolDefsChars)
        // 仍越线 ⇒ 继续清（每次多放掉一条更早的结果），清到线下一或无可清为止
        var clearedPairs = ToolLoopBudget.KEEP_LAST_TOOL_RESULT + 1
        var guard = 0
        while (after >= line && guard++ < MAX_CLEAR_ROUNDS) {
            val more = clearOldToolResults(messages, keepPairs = clearedPairs).toMutableList()
            if (more == shrunk) break
            val beforeText = toolResultChars(shrunk)
            shrunk = more
            clearedPairs++
            after = ToolLoopBudget.estimateIncremental(lastUsage, newResultChars)
                ?.let { it - ToolLoopBudget.charsToTokens(toolTextBefore - toolResultChars(shrunk)) }
                ?: ToolLoopBudget.estimateFallback(shrunk, toolDefsChars)
            if (toolResultChars(shrunk) == beforeText) break
        }
        var action = "clear"
        if (after >= line) {
            action = "clear+compact"
            compactPrefix(shrunk, assistant, sessionConfig, chatModelId, windowTokens)?.let { shrunk = it.toMutableList() }
        }
        if (ProbeGate.ON) {
            MineLog.w("MineChat", "[工具循环预算] round=$round window=$windowTokens line=$line estimate=$estimate after=$after action=$action")
        }
        return shrunk
    }

    /** 溢出恢复：已确证超限时不判线，直接清旧 + 压缩；压缩失败退化为只清。 */
    suspend fun recoverFromOverflow(
        messages: MutableList<PromptMessage>,
        assistant: Assistant,
        sessionConfig: SessionConfig,
        chatModelId: String,
        windowTokens: Int,
    ): MutableList<PromptMessage> {
        val cleared = clearOldToolResults(messages, ToolLoopBudget.KEEP_LAST_TOOL_RESULT).toMutableList()
        return (compactPrefix(cleared, assistant, sessionConfig, chatModelId, windowTokens) ?: cleared).toMutableList()
    }

    /**
     * 前缀摘要压缩：`[system 不动] + [user: 摘要] + 保尾`。
     * 返回 null = 本次不压 / 压失败（调用方保留清旧后的列表继续跑），不抛业务异常
     * （[CancellationException] 照常透传）。
     *
     * 保尾按 token 预算选边界：自链尾累加 [ToolLoopBudget.messageTokens] 攒够
     * [ToolLoopBudget.retainTokens] 即停——条数口径会让「3 万字结果」与「20 字寒暄」等价。
     *
     * 摘要模型：会话快照已配压缩模型则用之，否则聊天模型（in-loop 频发，零新配置）。
     */
    suspend fun compactPrefix(
        messages: List<PromptMessage>,
        assistant: Assistant,
        sessionConfig: SessionConfig,
        chatModelId: String,
        windowTokens: Int,
    ): List<PromptMessage>? {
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
        val profile = try {
            settingsRepo.userProfile.first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return null // 档案取不到只是少一段宏替换，不至于停整个生成
        }
        val plan = FoldPlan(
            foldedMessages = fabricated,
            // id 只被落库路径（applyTo/insertSummary）消费，in-loop 不走那条路——占位即可
            foldedFromId = "inloop",
            foldedToId = "inloop",
            keepMessages = emptyList(),
            modelId = TaskModelResolver.compressModelId(sessionConfig).ifBlank { chatModelId },
            // 摘要目标 = 折叠区 ÷ 压缩比，与会话级 CompressionPlanner.decide 同源（两条路径一种粒度）
            targetTokens = CompressionPlanner.targetTokensFor(
                sessionConfig.compressRatio,
                CompressionBudget.estimateMessagesTokens(fabricated),
            ),
        )
        val outcome = try {
            engine.compress(plan, MacroContext(user = profile.name, char = assistant.name), Locale.getDefault().toLanguageTag())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return null
        }
        return when (outcome) {
            is CompressionOutcome.Failed -> null
            is CompressionOutcome.Success -> assembleCompacted(split, outcome.content)
        }
    }

    private fun toolResultChars(messages: List<PromptMessage>): Int =
        messages.filter { it.role == "tool" }.sumOf { m -> m.texts.sumOf { it.length } }

    /** 压缩切分产物：system（原样保留）/ prefix（进摘要）/ tail（原样保留）。 */
    internal data class CompactSplit(
        val system: List<PromptMessage>,
        val prefix: List<PromptMessage>,
        val tail: List<PromptMessage>,
    )

    companion object {
        /** 旧工具结果占位符：调用入参仍完整保留在配对的 assistant 消息里（模型可据此追问重调）。 */
        internal const val CLEARED_PLACEHOLDER = "[旧工具结果已清除：调用入参保留于 assistant 消息]"

        /** 摘要行前缀：把「这是进度摘要」说清，避免模型把它当用户新指令。 */
        internal const val SUMMARY_PREFIX = "（以下是本任务此前进度的摘要，请据此继续）\n\n"

        /** 逐级多清一轮的上限（防病态链上「每轮只省一点点」时无限循环）。 */
        private const val MAX_CLEAR_ROUNDS = 8

        /** 压缩产物组装（纯函数，JVM 可测）：`[system 原样] + [user: 摘要] + tail 原样`。 */
        internal fun assembleCompacted(split: CompactSplit, summary: String): List<PromptMessage> =
            split.system + PromptMessage("user", listOf(SUMMARY_PREFIX + summary)) + split.tail

        /**
         * 清旧工具结果：保最近 [keepPairs] 个 tool 消息，更早的文本换占位符。
         * 不删消息、不动配对、不动思考签名块。
         * [keepPairs] 是协议安全底线（至少留最后一条结果），不是内容预算。
         */
        fun clearOldToolResults(messages: List<PromptMessage>, keepPairs: Int): List<PromptMessage> {
            val toolIndices = messages.indices.filter { messages[it].role == "tool" }
            if (toolIndices.size <= keepPairs) return messages
            val cutoff = toolIndices[toolIndices.size - keepPairs]
            return messages.mapIndexed { i, m ->
                if (i < cutoff && m.role == "tool") m.copy(texts = listOf(CLEARED_PLACEHOLDER)) else m
            }
        }

        /**
         * 压缩切分（保尾 [retainTokens] token，整对不切）：尾部首条若是 tool 结果（其 assistant 伙伴留在
         * 前缀里 = 孤儿结果 400），边界前移吃进伙伴；前缀无可摘要文本 ⇒ null。
         * 自链尾累加 token 到 ≥ [retainTokens] 即停，链尾那条无条件进尾部。
         */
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