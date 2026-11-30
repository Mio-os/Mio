package com.mine.mio.core.domain.task

import kotlinx.serialization.json.put
import com.mine.mio.core.domain.prompt.macro.MacroContext
import com.mine.mio.core.domain.prompt.macro.TavernMacroResolver
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.task.agent.TaskAgentOutcome
import com.mine.mio.core.domain.task.agent.TaskAgentRunner
import com.mine.mio.core.domain.task.agent.TaskAgentSpec
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.chatRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

// 压缩结果：要么一段可落库的摘要文本，要么一个可读的失败原因
sealed interface CompressionOutcome {
    // content 已 trim 且非空；chunkCount 供日志 / 统计
    data class Success(val content: String, val modelId: String, val chunkCount: Int) : CompressionOutcome

    // 失败不携带任何半截文本（部分失败即整体失败）
    data class Failed(val reason: String) : CompressionOutcome
}

// 上下文压缩引擎：把 FoldPlan 变成一段摘要文本；不做边界判定（那是 CompressionPlanner 的活）
// 请求体自建、绝不进 PromptBuilder，与主生成状态机隔离
class ContextCompressor(
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val streams: ChatStreamRepository,
    private val timeoutMs: Long = TaskDefinitions.COMPRESS_TIMEOUT_MS,
    private val concurrency: Int = TaskDefinitions.COMPRESS_CONCURRENCY,
) {
    private val agentRunner = TaskAgentRunner(streams)

    // 执行一次压缩：整体墙钟超时包住全部块 + 融合；分块 > 1 时追加一次融合调用，融合失败 = 整体失败
    suspend fun compress(plan: FoldPlan, macro: MacroContext, locale: String): CompressionOutcome =
        com.mine.mio.core.domain.session.withTraceFields({
            put("compressionId", java.util.UUID.randomUUID().toString())
            put("fromMessageId", plan.foldedFromId); put("toMessageId", plan.foldedToId)
            put("foldedMessages", plan.foldedMessages.size); put("targetTokensEstimate", plan.targetTokens)
        }) {
            com.mine.mio.core.domain.session.traceInterval("compression", { if (it is CompressionOutcome.Success) "completed" else "failed" }, {
                when (it) {
                    is CompressionOutcome.Success -> put("chunks", it.chunkCount)
                    is CompressionOutcome.Failed -> put("error", it.reason)
                }
            }) {
                compressPlan(plan, macro, locale)
            }
        }

    private suspend fun compressPlan(plan: FoldPlan, macro: MacroContext, locale: String): CompressionOutcome {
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

    // 同模型 KV 缓存复用压缩：原样保留主对话 tools + system + 待折叠前缀，在最末尾挂一条 user 总结指令。
    // 若模型未输出纯文本正文（例如误发工具调用）则返回 Failed，由调用方透明降级至常规文本摘要通道。
    suspend fun compressInlineWithPrefix(
        prefixMessages: List<PromptMessage>,
        tools: List<ToolDefinition>,
        modelId: String,
        targetTokens: Int,
        locale: String,
        additionalInstruction: String? = null,
    ): CompressionOutcome {
        if (prefixMessages.isEmpty()) return CompressionOutcome.Failed("待压缩前缀为空")
        val model = models.getById(modelId)
            ?: return CompressionOutcome.Failed("压缩模型已不存在（可能刚被删除）")
        val provider = providers.getById(model.providerId)
            ?: return CompressionOutcome.Failed("压缩模型「${model.name}」的提供商已不存在")
        val basePrompt = TaskDefinitions.INLINE_COMPACT_USER_PROMPT
            .replace(TaskDefinitions.PLACEHOLDER_TARGET_TOKENS, targetTokens.coerceAtLeast(200).toString())
            .replace(TaskDefinitions.PLACEHOLDER_LOCALE, locale)
        val userPrompt = additionalInstruction?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "$basePrompt\n\n补充要求：\n$it" }
            ?: basePrompt
        val outgoing = prefixMessages + PromptMessage("user", listOf(userPrompt))
        val request = model.chatRequest(provider, outgoing, tools)
        return try {
            val text = withTimeout(timeoutMs) {
                val sb = StringBuilder()
                var streamError: String? = null
                streams.stream(request).collect { event ->
                    when (event) {
                        is ChatStreamEvent.TextDelta -> sb.append(event.text)
                        is ChatStreamEvent.Failed -> streamError = event.message
                        else -> Unit
                    }
                }
                streamError?.let { error(it) }
                sb.toString().trim()
            }
            if (text.isEmpty()) CompressionOutcome.Failed("${model.name}：同前缀压缩未返回正文")
            else CompressionOutcome.Success(text, model.id, chunkCount = 1)
        } catch (_: TimeoutCancellationException) {
            CompressionOutcome.Failed("同前缀压缩超时（超过 ${timeoutMs / 1000} 秒）")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            CompressionOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "同前缀压缩失败")
        }
    }

    // 并发跑块并按块序收齐；任一块失败即整体失败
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

    // 多块融合（仅 chunks > 1）：各块摘要去重合并成一段最终摘要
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

    // 单块请求：单发退化形态（种子自建 + 无工具 + maxSteps=1）
    private suspend fun requestChunk(
        chunk: List<ChatMessage>,
        system: String,
        model: ModelInfo,
        provider: Provider,
    ): String = runSingle(system, renderHistory(chunk), model, provider)

    // 单发执行（块摘要 / 融合共用）：空产出按失败处理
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
                model = model,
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

    // 模板填充：先字面替换 {{target_tokens}} / {{locale}}，再对模板跑宏
    private fun buildSystemPrompt(targetTokens: Int, locale: String, macro: MacroContext): String {
        val filled = TaskDefinitions.COMPRESS_PROMPT_TEMPLATE
            .replace(TaskDefinitions.PLACEHOLDER_TARGET_TOKENS, targetTokens.toString())
            .replace(TaskDefinitions.PLACEHOLDER_LOCALE, locale)
        return TavernMacroResolver(macro).apply(filled) ?: filled
    }
}

private const val TOOL_ARGS_MAX_CHARS = 240
private const val TOOL_RESULT_MAX_CHARS = 1_200

// 待折叠文本的渲染：每条一行 `[角色]: 正文`，保留 Text / Summary 与 Tool 执行事实（大入参/大输出按预算裁剪）。
internal fun renderHistory(messages: List<ChatMessage>): String =
    messages.joinToString("\n\n") { message ->
        val body = message.parts
            .mapNotNull { part ->
                when (part) {
                    is ChatMessagePart.Text -> part.content.takeIf { it.isNotBlank() }
                    is ChatMessagePart.Summary -> part.content.takeIf { it.isNotBlank() }
                    is ChatMessagePart.Tool -> renderToolPart(part)
                    else -> null
                }
            }
            .joinToString("\n")
        "[${message.role.name}]: $body"
    }

private fun renderToolPart(part: ChatMessagePart.Tool): String {
    val args = part.arguments.trim().let { raw ->
        if (raw.length <= TOOL_ARGS_MAX_CHARS) raw else raw.take(TOOL_ARGS_MAX_CHARS) + "…"
    }
    val result = part.content.trim().let { raw ->
        when {
            raw.isEmpty() -> if (part.running) "(执行中)" else "(无输出)"
            raw.length <= TOOL_RESULT_MAX_CHARS -> raw
            else -> raw.take(TOOL_RESULT_MAX_CHARS) + "…(已裁剪)"
        }
    }
    val header = if (args.isBlank() || args == "{}") "[Tool ${part.name}]" else "[Tool ${part.name}($args)]"
    return "$header => $result"
}