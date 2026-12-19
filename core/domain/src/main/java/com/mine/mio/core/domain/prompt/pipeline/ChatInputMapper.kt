package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.attachment.filekind.DocumentPromptText
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptVideo
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class HistoryReplayTarget(
    val protocol: ProviderType,
    val providerOrigin: String,
    val modelId: String,
    val hasTools: Boolean = false,
) {
    fun matches(protocolRaw: String, originProviderId: String, originModelId: String): Boolean {
        if (providerOrigin.isBlank() || modelId.isBlank()) return false
        return protocolRaw.replace("_", "").equals(protocol.name, ignoreCase = true) &&
            originProviderId == providerOrigin &&
            originModelId == modelId
    }

    val isGemini: Boolean get() = protocol == ProviderType.Google || protocol == ProviderType.GeminiInteractions
    val isDeepSeekLike: Boolean get() = modelId.contains("deepseek", ignoreCase = true) || providerOrigin.contains("deepseek", ignoreCase = true)
}

const val GEMINI_SKIP_THOUGHT_SIGNATURE = "skip_thought_signature_validator"

// 聊天层输入输出转换（ChatViewModel 接线面）：历史/本轮输入 → 管线消息，管线产物 → PromptMessage。
// 图片不进管线，组装后挂到产物最后一条 user 消息；工具块历史以原生 wire 段原样回传。
object ChatInputMapper {

    // 聊天历史 → 管线历史行（role 用 OpenAI 语义 user/assistant）。
    // thinkingPassback（提供商级开关，默认开）：开 = 思考原文/签名随行透传（wire 侧各协议挑自己那份）；
    // 关 = 思考载荷一律不进请求（工具段照常配对，只剥思考）。
    fun historyOf(
        history: List<ChatMessage>,
        thinkingPassback: Boolean = true,
        target: HistoryReplayTarget? = null,
    ): List<PipelineHistoryMessage> {
        val sessionHasTools = target?.hasTools == true ||
            history.any { m -> m.parts.any { it is ChatMessagePart.Tool } }
        val keepReasoning = thinkingPassback || (sessionHasTools && target?.isDeepSeekLike == true)
        return history.map {
            val role = it.role.promptRole()
            val collectReasoning = keepReasoning && role == "assistant"
            val collectSig = thinkingPassback && role == "assistant"
            val hasAnyOrigin = it.parts.any { p -> p is ChatMessagePart.NativeState }
            val allowLegacyClaudeSig = !hasAnyOrigin && (target == null || target.protocol == ProviderType.Claude)
            PipelineHistoryMessage(
                role = role,
                content = textOf(it.parts),
                segments = segmentsOf(it, thinkingPassback, keepReasoning, target),
                reasoning = if (collectReasoning) reasoningOf(it.parts) else "",
                thinkingSignatures = if (collectSig && allowLegacyClaudeSig) thinkingSignaturesOf(it.parts) else emptyList(),
                images = if (role == "user") imagesOf(it.parts) else emptyList(),
                videos = if (role == "user") videosOf(it.parts) else emptyList(),
            )
        }
    }

    // 本轮用户输入 → (文本, 图片)。文本 = 各 Text/Document 块按序 '\n' 拼接。
    fun userInputOf(parts: List<ChatMessagePart>): Pair<String, List<PromptImage>> =
        textOf(parts) to imagesOf(parts)

    fun imagesOf(parts: List<ChatMessagePart>): List<PromptImage> =
        parts.filterIsInstance<ChatMessagePart.Image>().map { PromptImage(it.url) }

    fun videosOf(parts: List<ChatMessagePart>): List<PromptVideo> =
        parts.filterIsInstance<ChatMessagePart.Document>().mapNotNull { part ->
            DocumentPromptText.videoMimeOf(part.url, part.fileName)?.let { PromptVideo(part.url, it) }
        }

    // 管线产物 → 请求消息序列；images 挂到最后一条 user 消息（无则追加纯图片 user 消息）。
    // 带 segments 的历史行按段展开成多条 wire 消息（原生工具请求原样回传）；空 segments 走单条 role + content。
    fun toPromptMessages(
        msgs: List<PipelineMessage>,
        images: List<PromptImage> = emptyList(),
    ): List<PromptMessage> {
        val out = msgs.flatMap { m ->
            if (m.segments.isEmpty()) {
                listOf(
                    PromptMessage(
                        m.role,
                        if (m.content.isNotEmpty() || (m.images.isEmpty() && m.videos.isEmpty())) listOf(m.content) else emptyList(),
                        images = m.images,
                        reasoning = m.reasoning,
                        nativeBlocks = claudeSignatureBlocks(m.thinkingSignatures),
                        videos = m.videos,
                    ),
                )
            } else {
                m.segments.map { s ->
                    if (s.role == "assistant") {
                        PromptMessage(
                            role = "assistant",
                            texts = listOfNotNull(s.text.takeIf { it.isNotBlank() }),
                            toolCalls = s.toolCalls,
                            nativeBlocks = s.nativeBlocks,
                            blockOrder = s.blockOrder,
                            reasoning = s.reasoning,
                        )
                    } else if (s.role == "tool") {
                        PromptMessage(
                            role = "tool",
                            texts = listOf(s.text),
                            toolCallId = s.toolCallId,
                            toolName = s.toolName,
                        )
                    } else {
                        PromptMessage(s.role, listOfNotNull(s.text.takeIf { it.isNotBlank() }))
                    }
                }
            }
        }.toMutableList()
        if (images.isEmpty()) return out
        val idx = out.indexOfLast { it.role == "user" }
        if (idx >= 0) out[idx] = out[idx].copy(images = out[idx].images + images)
        else out += PromptMessage("user", emptyList(), images)
        return out
    }

    // 一条历史消息 → 原生 wire 段；仅当消息真的带工具块时产出，否则空表走旧单条正文形态。
    // 工具块产出 assistant(tool_use) + tool(result) 立即配对；id/签名取落库真值。
    // thinkingPassback = false 时思考签名块不随段回传（工具配对照常，只剥思考）。
    private fun segmentsOf(
        message: ChatMessage,
        thinkingPassback: Boolean = true,
        keepReasoning: Boolean = thinkingPassback,
        target: HistoryReplayTarget? = null,
    ): List<HistorySegment> {
        val parts = message.parts.filterNot(com.mine.mio.core.domain.prompt.memory.StorySceneMemory::isSubmission)
        if (message.role == ChatRole.Assistant) claudeSearchHistory(parts, thinkingPassback)?.let { return it }
        val matchingNative = if (target != null) {
            parts.filterIsInstance<ChatMessagePart.NativeState>().filter { ns ->
                !ServerStateAnchor.isAnchorPayload(ns.payload) &&
                    target.matches(ns.protocol, ns.originProviderId, ns.originModelId) &&
                    (thinkingPassback || !isThinkingNativePayload(ns.payload))
            }
        } else {
            emptyList()
        }
        val hasTool = parts.any { it is ChatMessagePart.Tool }
        if (!hasTool && matchingNative.isEmpty()) return emptyList()
        val hasAnyOriginNative = parts.any { it is ChatMessagePart.NativeState }
        val allowLegacyClaudeSig = !hasAnyOriginNative && (target == null || target.protocol == ProviderType.Claude)
        val originMatchesForTools = if (hasAnyOriginNative) {
            target != null && parts.any { it is ChatMessagePart.NativeState && target.matches(it.protocol, it.originProviderId, it.originModelId) }
        } else {
            target == null || target.isGemini
        }
        val out = mutableListOf<HistorySegment>()
        val pendingSignatures = mutableListOf<String>()
        val pendingReasoning = StringBuilder()
        val pendingNative = mutableListOf<NativeBlock>()
        var pendingOrder: List<BlockKind> = emptyList()
        for (part in parts) {
            when (part) {
                is ChatMessagePart.Thinking -> {
                    if (thinkingPassback && allowLegacyClaudeSig) {
                        part.signature?.takeIf { it.isNotBlank() }?.let { pendingSignatures += it }
                    }
                    if (keepReasoning && part.content.isNotBlank()) pendingReasoning.append(part.content).append('\n')
                }
                is ChatMessagePart.NativeState -> {
                    if (target != null && !ServerStateAnchor.isAnchorPayload(part.payload) &&
                        target.matches(part.protocol, part.originProviderId, part.originModelId) &&
                        (thinkingPassback || !isThinkingNativePayload(part.payload))
                    ) {
                        val obj = part.payload as? JsonObject ?: continue
                        val nb = NativeBlock(protocol = target.protocol, payload = obj)
                        val parsedOrder = part.blockOrder?.mapNotNull(::parseBlockKind).orEmpty()
                        val lastAsst = out.indexOfLast { it.role == "assistant" }
                        if (lastAsst >= 0 && pendingSignatures.isEmpty() && pendingReasoning.isEmpty()) {
                            val prev = out[lastAsst]
                            out[lastAsst] = prev.copy(
                                nativeBlocks = prev.nativeBlocks + nb,
                                blockOrder = prev.blockOrder.ifEmpty { parsedOrder },
                            )
                        } else {
                            pendingNative += nb
                            if (pendingOrder.isEmpty() && parsedOrder.isNotEmpty()) pendingOrder = parsedOrder
                        }
                    }
                }
                is ChatMessagePart.Text ->
                    if (part.content.isNotBlank()) {
                        out += HistorySegment(
                            role = "assistant",
                            text = part.content,
                            nativeBlocks = drainNative(pendingNative, pendingSignatures),
                            reasoning = drainReasoning(pendingReasoning),
                            blockOrder = pendingOrder.also { pendingOrder = emptyList() },
                        )
                    }
                is ChatMessagePart.A2ui ->
                    if (part.raw.isNotBlank()) {
                        out += HistorySegment(
                            role = "assistant",
                            text = part.raw,
                            nativeBlocks = drainNative(pendingNative, pendingSignatures),
                            reasoning = drainReasoning(pendingReasoning),
                            blockOrder = pendingOrder.also { pendingOrder = emptyList() },
                        )
                    }
                is ChatMessagePart.Tool -> {
                    val argJson = runCatching {
                        Json.parseToJsonElement(part.arguments.ifBlank { "{}" }).jsonObject
                    }.getOrElse { JsonObject(emptyMap()) }
                    val callId = part.toolCallId?.takeIf { it.isNotBlank() } ?: "${message.id}_${out.size}"
                    val sig = part.thoughtSignature?.trim()?.takeIf { it.isNotEmpty() && originMatchesForTools }
                        ?: if (target?.isGemini == true) GEMINI_SKIP_THOUGHT_SIGNATURE else null
                    out += HistorySegment(
                        role = "assistant",
                        toolCalls = listOf(ToolCall(id = callId, name = part.name, arguments = argJson, thoughtSignature = sig)),
                        nativeBlocks = drainNative(pendingNative, pendingSignatures),
                        reasoning = drainReasoning(pendingReasoning),
                        blockOrder = pendingOrder.also { pendingOrder = emptyList() },
                    )
                    out += HistorySegment(
                        role = "tool",
                        text = part.content,
                        toolCallId = callId,
                        toolName = part.name,
                    )
                }
                else -> Unit
            }
        }
        if (pendingNative.isNotEmpty()) {
            out += HistorySegment(
                role = "assistant",
                nativeBlocks = drainNative(pendingNative, pendingSignatures),
                reasoning = drainReasoning(pendingReasoning),
                blockOrder = pendingOrder,
            )
        }
        return out
    }

    private fun drainNative(native: MutableList<NativeBlock>, signatures: MutableList<String>): List<NativeBlock> {
        val merged = ArrayList<NativeBlock>(native.size + signatures.size)
        merged.addAll(native)
        native.clear()
        merged.addAll(drainClaudeThinking(signatures))
        return merged
    }

    private fun isThinkingNativePayload(payload: kotlinx.serialization.json.JsonElement): Boolean {
        val t = (payload as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull ?: return false
        return t == "thinking" || t == "redacted_thinking" || t == "reasoning" || t == "thought"
    }

    private fun parseBlockKind(raw: String): BlockKind? = when (raw.uppercase()) {
        "NATIVE" -> BlockKind.NATIVE
        "TEXT" -> BlockKind.TEXT
        "TOOL" -> BlockKind.TOOL
        else -> null
    }

    // 挂起的 Claude thinking 签名还原成可回传的协议块：thinking 传空串，签名一字不动。
    private fun drainClaudeThinking(signatures: MutableList<String>): List<NativeBlock> {
        if (signatures.isEmpty()) return emptyList()
        val blocks = claudeSignatureBlocks(signatures)
        signatures.clear()
        return blocks
    }

    // 挂起的思考原文结算给当前 assistant 段（与签名同款 drain 语义）。
    private fun drainReasoning(pending: StringBuilder): String {
        if (pending.isEmpty()) return ""
        val out = pending.toString().trimEnd('\n')
        pending.clear()
        return out
    }

    // Claude thinking 签名列表 → 可回传协议块（纯文本轮与工具段共用同一形态）。
    private fun claudeSignatureBlocks(signatures: List<String>): List<NativeBlock> =
        signatures.map { sig ->
            NativeBlock(
                protocol = ProviderType.Claude,
                payload = buildJsonObject {
                    put("type", "thinking")
                    put("thinking", "")
                    put("signature", sig)
                },
            )
        }

    // 思考原文（回传载荷）：各 Thinking 块按序 '\n' 拼接；无思考 = 空串。
    private fun reasoningOf(parts: List<ChatMessagePart>): String =
        parts.filterIsInstance<ChatMessagePart.Thinking>()
            .mapNotNull { it.content.takeIf { c -> c.isNotBlank() } }
            .joinToString("\n")

    // Claude 思考块签名（回传载荷）：按序收非空签名；无签名 = 空表。
    private fun thinkingSignaturesOf(parts: List<ChatMessagePart>): List<String> =
        parts.filterIsInstance<ChatMessagePart.Thinking>()
            .mapNotNull { it.signature?.takeIf { s -> s.isNotBlank() } }

    // 内容块 → 单文本：Document 转提示模板，Text/Summary/A2ui 非空保留，其余忽略。
    private fun textOf(parts: List<ChatMessagePart>): String = parts.mapNotNull { part ->
        when (part) {
            is ChatMessagePart.Document -> documentAsPrompt(part)
            is ChatMessagePart.Text -> part.content.takeIf { it.isNotBlank() }
            is ChatMessagePart.Summary -> part.content.takeIf { it.isNotBlank() }
            is ChatMessagePart.A2ui -> part.raw.takeIf { it.isNotBlank() }
            else -> null
        }
    }.joinToString("\n")

    // 文件 → 文本提示：归一化漏斗（2026-11-13）——Text 内联（256KB 帽）、视频/音频/压缩包等
    // 七型降一行占位符，二进制绝不进文本通道；[ERROR] 语义与旧实现逐字一致（有测试钉死）。
    private fun documentAsPrompt(document: ChatMessagePart.Document): String =
        DocumentPromptText.of(document.url, document.fileName)

    private fun ChatRole.promptRole(): String = when (this) {
        ChatRole.User -> "user"
        ChatRole.Assistant -> "assistant"
    }
}
