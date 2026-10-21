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

/** 压缩结果：要么一段可落库的摘要文本，要么一个可读的失败原因（阶段 4 拿它出 Snackbar）。 */
sealed interface CompressionOutcome {
    /** [content] 已 trim 且非空；[chunkCount] 供日志/统计（多块结果经融合去重合并成**一段**文本）。 */
    data class Success(val content: String, val modelId: String, val chunkCount: Int) : CompressionOutcome

    /** 失败**不携带任何半截文本**（§7.2「部分失败即整体失败」）——失败降级放行的前提是不留脏数据。 */
    data class Failed(val reason: String) : CompressionOutcome
}

/**
 * 上下文压缩引擎（2026-09-27 阶段 3，方案 §7 三条红线 + §7.1 占位符 + §7.2 分块并行；
 * 2026-10-21 起单块执行 = TaskAgentRunner 单发退化形态——本类只剩「查表 + 模板 + 编排」；
 * 多块路径 = 分块并行 → 一次融合调用收口成一段最终摘要，T3 起替代生拼）。
 *
 * 输入 = [CompressionPlanner] 出的 [FoldPlan]（边界已对齐、门禁已过、模型已解析），
 * 输出 = 摘要文本。**本类不做任何边界判定**——那是规划器的活；这里只负责「把计划变成一段文本」。
 *
 * 三条红线（§7）的落法：
 *  1. **模型**：`plan.modelId` 已是 `TaskModelResolver` 的解析结果（空串在 [CompressionPlanner.decide] 就被拦下），
 *     本类只做「库主键 → `ModelInfo` + `Provider`」的查表（对齐 `ChatGenerationRunner` 的取法），**不回落聊天模型**。
 *  2. **绝不进 `PromptBuilder`**：请求体自建 = `[system: 模板] + [user: 该块历史文本]`，`tools = emptyList()`，
 *     世界书 / 正则 / 预设一律不过。宏**只跑模板**（`{{user}}`/`{{char}}`），**待折叠文本永不过宏**（用户原文里的 `{{…}}` 不该被吃掉）。
 *  3. **与主生成状态机隔离**：独立 collect 住 [TaskAgentRunner]（只认 TextDelta / Failed，**不共用 `onDelta` 与「生成中」态**
 *     ——否则压缩的流会被当回复渲染出来）。
 *
 * ⚠ 不注入助手级采样与「思考」配置（`temperature`/`topP`/`extraBody` 留 null）：压缩是**抽取式**任务，
 * 用的是压缩模型自己的默认采样；把聊天用的旋钮串过来会让「思考模板」把压缩输出污染成推理流（一期知情项）。
 *
 * ⚠ [timeoutMs] / [concurrency] 是构造参数（默认取 [TaskDefinitions]）：① 单测能把超时压到毫秒级
 * ② 二期「全局块」要调这两个值时不必动本类。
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
     * 执行一次压缩。[macro] 供模板里的 `{{user}}`/`{{char}}`（§7.1），[locale] 供 `{{locale}}`。
     *
     * 超时 = **整体**超时（§5.1「超时 60s」指的是这次压缩的墙钟时间，不是每块的）⇒ 一个 [withTimeout] 包住全部块 + 融合。
     *
     * 分块 > 1 时追加一次**融合调用**（T3）：把各块摘要去重合并成一段最终摘要（替代生拼 `joinToString`）；
     * 单块路径零增量（直接用块摘要，不发融合请求）。融合失败 = 整体失败（「部分失败即整体失败」语义不变）。
     */
    suspend fun compress(plan: FoldPlan, macro: MacroContext, locale: String): CompressionOutcome {
        if (plan.foldedMessages.isEmpty()) return CompressionOutcome.Failed("待压缩区间为空")

        val model = models.getById(plan.modelId)
            ?: return CompressionOutcome.Failed("压缩模型已不存在（可能刚被删除）")
        val provider = providers.getById(model.providerId)
            ?: return CompressionOutcome.Failed("压缩模型「${model.name}」的提供商已不存在")

        val chunks = CompressionPlanner.chunks(plan.foldedMessages)
        // 每块目标 = 计划里**已生效**的总目标（助手级配置）按块均分——门禁 ② 用的尺子与这里填进
        // `{{target_tokens}}` 的数同源（见 FoldPlan.targetTokens），不得各算一遍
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
            // ⚠ 外部取消（用户停止 / 作用域销毁）必须透传，不得被吞成「失败」（否则取消语义被改写）
            throw e
        } catch (e: Throwable) {
            CompressionOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "压缩失败")
        }
    }

    /** 并发跑块并**按块序**收齐（§7.2：顺序必须稳定，否则前缀又漂）；任一块失败由 `coroutineScope` 取消其余并抛出 ⇒ 整体失败。 */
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

    /** 多块融合（仅 chunks > 1）：各块摘要去重合并成**一段**最终摘要——六要素 + 关键事实落产物（T3）。 */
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

    /** 单块请求 = 单发退化形态（Spec：种子自建 + 无工具 + maxSteps=1；红线 2/3 住 runner）。 */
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
            // 单发无工具不可达（runner 只在「带工具回环」里会耗尽步数）；防御收口与空产出同途
            is TaskAgentOutcome.StepsExhausted -> ""
        }
        val out = text.trim()
        if (out.isEmpty()) error("${model.name}：返回内容为空")
        return out
    }

    /** 模板填充（§7.1）：先字面替换 `{{target_tokens}}` / `{{locale}}`，再对**模板**跑宏（见 [TaskDefinitions.COMPRESS_PROMPT_TEMPLATE] 的顺序契约）。 */
    private fun buildSystemPrompt(targetTokens: Int, locale: String, macro: MacroContext): String {
        val filled = TaskDefinitions.COMPRESS_PROMPT_TEMPLATE
            .replace(TaskDefinitions.PLACEHOLDER_TARGET_TOKENS, targetTokens.toString())
            .replace(TaskDefinitions.PLACEHOLDER_LOCALE, locale)
        return TavernMacroResolver(macro).apply(filled) ?: filled
    }
}

/**
 * 待折叠文本的渲染（§7 红线 2 那条 user 消息的内容）：每条一行 `[角色]: 正文`，
 * 文本块按序拼接（正文 / 摘要正文），**工具调用与结果不进文本**——理由见下。
 *
 * ⚠ **不取**工具 part（对拍结论）：参照实现 `summaryAsText()` 同样只取 Text part，
 * 且它的 `Tool` part 同样是「入参 + 出参同处一块」。丢失面很小：模型调用工具后通常会在**自己的正文里**
 * 复述结论（「根据搜索结果……」），结论随正文进摘要；而把入参 JSON 与整段结果原文塞进摘要请求
 * 会显著撑大待折叠文本（与「摘要要短」的目的相反）。二期若要精算，再谈是否补一行工具摘要。
 *
 * 空正文的消息仍然保留（`[Assistant]: `）——它标记「这一轮确实发生过」，比整条抹掉更忠实。
 * `internal` 而非 private：JVM 单测直接钉它的形态（它是落进 prompt 的**实际文本**，值得单测）。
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