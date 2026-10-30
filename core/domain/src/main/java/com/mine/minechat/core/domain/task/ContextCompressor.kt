package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** 压缩结果：要么一段可落库的摘要文本，要么一个可读的失败原因。 */
sealed interface CompressionOutcome {
    /** [content] 已 trim 且非空；[chunkCount] 供日志 / 统计（多块经融合合并成一段文本）。 */
    data class Success(val content: String, val modelId: String, val chunkCount: Int) : CompressionOutcome

    /** 失败不携带任何半截文本（部分失败即整体失败），失败降级放行的前提是不留脏数据。 */
    data class Failed(val reason: String) : CompressionOutcome
}

/**
 * 上下文压缩引擎：把 [FoldPlan] 变成一段摘要文本。本类不做边界判定（那是 [CompressionPlanner] 的活）。
 *
 * 三条红线：
 *  1. **模型**：`plan.modelId` 已是解析结果，本类只做「库主键 → [ModelInfo] + [Provider]」查表，不回落聊天模型。
 *  2. **绝不进 PromptBuilder**：请求体自建 = `[system: 模板] + [user: 该块历史文本]`，`tools` 为空，
 *     世界书 / 正则 / 预设一律不过。宏只跑模板，待折叠文本永不过宏。
 *  3. **与主生成状态机隔离**：独立 collect [TaskAgentRunner]，不共用 onDelta 与「生成中」态
 *     （否则压缩的流会被当回复渲染）。
 *
 * 不注入助手级采样与思考配置：压缩是抽取式任务，串用聊天旋钮会让思考模板污染压缩输出。
 *
 * [timeoutMs] / [concurrency] 是构造参数，便于单测压到毫秒级、也便于二期调参而不动本类。
 */
class ContextCompressor(
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    streams: ChatStreamRepository,
    private val timeoutMs: Long = TaskDefinitions.COMPRESS_TIMEOUT_MS,
    private val concurrency: Int = TaskDefinitions.COMPRESS_CONCURRENCY,
) {
    private val agentRunner = TaskAgentRunner(streams)

    /**
     * 执行一次压缩。[macro] 供模板里的 `{{user}}` / `{{char}}`，[locale] 供 `{{locale}}`。
     *
     * 超时是**整体**墙钟超时（不是每块），一个 [withTimeout] 包住全部块 + 融合。
     * 分块 > 1 时追加一次融合调用把各块摘要去重合并；单块路径零增量。
     * 融合失败 = 整体失败。
     */
    suspend fun compress(plan: FoldPlan, macro: MacroContext, locale: String): CompressionOutcome {
        if (plan.foldedMessages.isEmpty()) return CompressionOutcome.Failed("待压缩区间为空")

        val model = models.getById(plan.modelId)
            ?: return CompressionOutcome.Failed("压缩模型已不存在（可能刚被删除）")
        val provider = providers.getById(model.providerId)
            ?: return CompressionOutcome.Failed("压缩模型「${model.name}」的提供商已不存在")

        val chunks = CompressionPlanner.chunks(plan.foldedMessages)
        // 每块目标由计划里已生效的总目标按块均分，与门禁 ④ 的加数同源
        val system = buildSystemPrompt(
            CompressionPlanner.chunkTargetTokens(chunks.size, plan.targetTokens),
            locale,
            macro,
        )
        return try {
            val text = withTimeout(timeoutMs) {
                val chunkSummaries = runChunks(chunks, system, model, provider)
                if (chunkSummaries.size > 1) {
                    fuse(chunkSummaries, plan.targetTokens, locale, model, provider)
                } else {
                    chunkSummaries.single()
                }
            }.trim()
            if (text.isEmpty()) CompressionOutcome.Failed("压缩模型没有返回内容")
            else CompressionOutcome.Success(text, model.id, chunks.size)
        } catch (e: TimeoutCancellationException) {
            CompressionOutcome.Failed("压缩超时（超过 ${timeoutMs / 1000} 秒）")
        } catch (e: CancellationException) {
            // 外部取消必须透传，不得被吞成「失败」
            throw e
        } catch (e: Throwable) {
            CompressionOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "压缩失败")
        }
    }

    /** 并发跑块并按块序收齐（顺序必须稳定）；任一块失败由 coroutineScope 取消其余并抛出 ⇒ 整体失败。 */
    private suspend fun runChunks(
        chunks: List<List<ChatMessage>>,
        system: String,
        model: ModelInfo,
        provider: Provider,
    ): List<String> = coroutineScope {
        val gate = Semaphore(concurrency)
        chunks
            .map { chunk -> async { gate.withPermit { requestChunk(chunk, system, model, provider) } } }
            .awaitAll()
    }

    /** 多块融合（仅 chunks > 1）：各块摘要去重合并成一段最终摘要。 */
    private suspend fun fuse(
        chunkSummaries: List<String>,
        targetTokens: Int,
        locale: String,
        model: ModelInfo,
        provider: Provider,
    ): String {
        val fusionSystem = TaskDefinitions.FUSION_PROMPT_TEMPLATE
            .replace(TaskDefinitions.PLACEHOLDER_TARGET_TOKENS, targetTokens.toString())
            .replace(TaskDefinitions.PLACEHOLDER_LOCALE, locale)
        val fusionUser = chunkSummaries
            .mapIndexed { index, text -> "【分块 ${index + 1}】\n$text" }
            .joinToString("\n\n")
        return runSingle(fusionSystem, fusionUser, model, provider)
    }

    /** 单块请求：单发退化形态（种子自建 + 无工具 + maxSteps=1）。 */
    private suspend fun requestChunk(
        chunk: List<ChatMessage>,
        system: String,
        model: ModelInfo,
        provider: Provider,
    ): String = runSingle(system, renderHistory(chunk), model, provider)

    /** 单发执行（块摘要 / 融合共用）：空产出按失败处理（空白摘要落库比不落更糟）。 */
    private suspend fun runSingle(
        system: String,
        user: String,
        model: ModelInfo,
        provider: Provider,
    ): String {
        val outcome = agentRunner.run(
            TaskAgentSpec(
                seed = listOf(
                    PromptMessage("system", listOf(system)),
                    PromptMessage("user", listOf(user)),
                ),
                wireModelId = model.wireId,
                provider = provider,
            ),
        )
        val text = when (outcome) {
            is TaskAgentOutcome.Success -> outcome.result.text
            is TaskAgentOutcome.Failed -> error("${model.name}：${outcome.reason}")
            // 单发无工具不可达；防御收口与空产出同途
            is TaskAgentOutcome.StepsExhausted -> ""
        }
        val out = text.trim()
        if (out.isEmpty()) error("${model.name}：返回内容为空")
        return out
    }

    /** 模板填充：先字面替换 `{{target_tokens}}` / `{{locale}}`，再对模板跑宏。 */
    private fun buildSystemPrompt(targetTokens: Int, locale: String, macro: MacroContext): String {
        val filled = TaskDefinitions.COMPRESS_PROMPT_TEMPLATE
            .replace(TaskDefinitions.PLACEHOLDER_TARGET_TOKENS, targetTokens.toString())
            .replace(TaskDefinitions.PLACEHOLDER_LOCALE, locale)
        return TavernMacroResolver(macro).apply(filled) ?: filled
    }
}

/**
 * 待折叠文本的渲染：每条一行 `[角色]: 正文`，文本块按序拼接（正文 / 摘要正文），
 * **工具调用与结果不进文本**——只取 Text / Summary part。
 *
 * 丢失面小：模型调用工具后通常会在自己的正文里复述结论，结论随正文进摘要；
 * 把入参 JSON 与整段结果原文塞进摘要请求会显著撑大待折叠文本，与「摘要要短」相反。
 *
 * 空正文的消息仍然保留（`[Assistant]: `），标记「这一轮确实发生过」，比整条抹掉更忠实。
 * `internal` 而非 private：单测直接钉它的形态（它是落进 prompt 的实际文本）。
 */
internal fun renderHistory(messages: List<ChatMessage>): String =
    messages.joinToString("\n\n") { message ->
        val body = message.parts
            .mapNotNull { part ->
                when (part) {
                    is ChatMessagePart.Text -> part.content
                    is ChatMessagePart.Summary -> part.content
                    else -> null
                }
            }
            .filter { it.isNotBlank() }
            .joinToString("\n")
        "[${message.role.name}]: $body"
    }