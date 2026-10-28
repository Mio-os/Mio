package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * 聊天层输入输出转换（ChatViewModel 接线面；附件语义承自旧最小版 PromptBuilder）：
 *  - 历史 [ChatMessage] → [PipelineHistoryMessage]（文档转文本模板，Thinking/Tool 不进提示词，
 *    **Summary 正文计入**（压缩摘要 = 一条 assistant 历史行），
 *    多个文本块以 '\n' 拼接——管线消息是单 content 串，ST 语义）；
 *  - 本轮 userInput → (文本, 图片)：文本并进末尾 user 历史行走管线（可被宏/正则改写）；
 *    图片**不进管线**，组装完由 [toPromptMessages] 挂到产物中最后一条 user 消息上
 *    （纯图无文本时历史行会被丢空闸滤掉 → 补挂一条 user 图片消息）；
 *  - 产物 [PipelineMessage] → [PromptMessage]（单 content 单 text 块）。
 */
object ChatInputMapper {

    /** 聊天历史 → 管线历史行（role 用 OpenAI 语义 user/assistant；[segments] 见 [PipelineHistoryMessage]）。 */
    fun historyOf(history: List<ChatMessage>): List<PipelineHistoryMessage> =
        history.map { PipelineHistoryMessage(it.role.promptRole(), textOf(it.parts), segments = segmentsOf(it)) }

    /** 本轮用户输入 → (文本, 图片)。文本 = 各 Text/Document 块按序 '\n' 拼接。 */
    fun userInputOf(parts: List<ChatMessagePart>): Pair<String, List<PromptImage>> {
        val images = parts.filterIsInstance<ChatMessagePart.Image>().map { PromptImage(it.url) }
        return textOf(parts) to images
    }

    /**
     * 管线产物 → 请求消息序列；[images] 挂到最后一条 user 消息（无则追加纯图片 user 消息）。
     *
     * **结构化放行**（2026-10-28）：[PipelineMessage.segments] 非空的行按段展开成多条 wire 消息
     * （assistant 段带 toolCalls、tool 段带 toolCallId/toolName）——这是「原生工具请求一律不动」的终点；
     * 空 segments 的行照旧单条 `role + content`，既有路径逐字不变。
     */
    fun toPromptMessages(
        msgs: List<PipelineMessage>,
        images: List<PromptImage> = emptyList(),
    ): List<PromptMessage> {
        val out = msgs.flatMap { m ->
            if (m.segments.isEmpty()) {
                listOf(PromptMessage(m.role, listOf(m.content)))
            } else {
                m.segments.map { s ->
                    if (s.role == "assistant") {
                        PromptMessage(
                            role = "assistant",
                            texts = listOfNotNull(s.text.takeIf { it.isNotBlank() }),
                            toolCalls = s.toolCalls,
                            nativeBlocks = s.nativeBlocks,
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
        if (idx >= 0) out[idx] = out[idx].copy(images = images)
        else out += PromptMessage("user", emptyList(), images)
        return out
    }

    /**
     * 一条历史消息 → **原生 wire 段**（2026-10-28 结构化历史骨架）。
     *
     * 只在消息**真的带工具块**时才产出；否则返回空表 = 走旧的单条正文形态（零行为变化）。
     * 段序 = 块序：思考块不开独立消息（它由协议专有载荷承载），正文块各自成一段，
     * 工具块产出「assistant(tool_use) + tool(result)」一对——这是协议要求的**立即配对**，
     * 也是跨轮原样回传的唯一合法形态。
     *
     * **id 与签名都取落库真值**（2026-10-28 B 轮补列后）：
     *  - `toolCallId` 优先用 [ChatMessagePart.Tool.toolCallId]（服务商原样 id）；老行没存才按
     *    `message.id + 段序` 派生（稳定，但重生成后与 provider 对不上——仅作兼容兜底）。
     *  - 思考签名经 [ChatMessagePart.Thinking.signature] 还原成 Claude 的 `{type,thinking,signature}` 块，
     *    否则 Claude 回传历史 thinking 直接 400。
     */
    private fun segmentsOf(message: ChatMessage): List<HistorySegment> {
        val hasTool = message.parts.any { it is ChatMessagePart.Tool }
        if (!hasTool) return emptyList()
        val out = mutableListOf<HistorySegment>()
        // 当前挂起、尚未落到某段上的 thinking 签名（Claude 一条 assistant 轮次里可能有多个 thinking 块；
        // 思考块本身不开独立消息，它的签名搭在**紧随其后的那段** assistant 消息上一起回传）
        val pendingSignatures = mutableListOf<String>()
        for (part in message.parts) {
            when (part) {
                is ChatMessagePart.Thinking ->
                    part.signature?.takeIf { it.isNotBlank() }?.let { pendingSignatures += it }
                is ChatMessagePart.Text ->
                    if (part.content.isNotBlank()) {
                        out += HistorySegment(
                            role = "assistant",
                            text = part.content,
                            nativeBlocks = drainClaudeThinking(pendingSignatures),
                        )
                    }
                is ChatMessagePart.Tool -> {
                    // 调用与结果同处一个 part（MineChat 形状）：先发 tool_use，再发它的配对结果
                    val argJson = runCatching {
                        Json.parseToJsonElement(part.arguments.ifBlank { "{}" }).jsonObject
                    }.getOrElse { JsonObject(emptyMap()) }
                    val callId = part.toolCallId?.takeIf { it.isNotBlank() } ?: "${message.id}_${out.size}"
                    out += HistorySegment(
                        role = "assistant",
                        toolCalls = listOf(ToolCall(id = callId, name = part.name, arguments = argJson)),
                        nativeBlocks = drainClaudeThinking(pendingSignatures),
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
        return out
    }

    /**
     * 把挂起的 Claude thinking 签名还原成可回传的协议块：`{type:"thinking", thinking:"", signature}`。
     *
     * 思考正文由 [ChatMessagePart.Thinking.content] 承载、但**不回传**（官方只校验签名；重复发正文反而
     * 与「已摘录的思考」不一致）——故这里 thinking 传空串，签名一字不动。
     */
    private fun drainClaudeThinking(signatures: MutableList<String>): List<NativeBlock> {
        if (signatures.isEmpty()) return emptyList()
        val blocks = signatures.map { sig ->
            NativeBlock(
                protocol = ProviderType.Claude,
                payload = buildJsonObject {
                    put("type", "thinking")
                    put("thinking", "")
                    put("signature", sig)
                },
            )
        }
        signatures.clear()
        return blocks
    }

    /**
     * 内容块 → 单文本：Document 转提示模板、Text 非空保留、**Summary 正文保留**（压缩摘要行以
     * `assistant` 历史行的身份进 prompt，与压缩引擎 `renderHistory` 的 `[Assistant]: 摘要` 同构）、
     * 其余（Thinking/Tool/Image）忽略。
     */
    private fun textOf(parts: List<ChatMessagePart>): String = parts.mapNotNull { part ->
        when (part) {
            is ChatMessagePart.Document -> documentAsPrompt(part)
            is ChatMessagePart.Text -> part.content.takeIf { it.isNotBlank() }
            is ChatMessagePart.Summary -> part.content.takeIf { it.isNotBlank() }
            else -> null
        }
    }.joinToString("\n")

    /** 文件 → 文本提示模板：`## The File: NAME` 前缀 + `<file>…</file>` 包裹原文。 */
    private fun documentAsPrompt(document: ChatMessagePart.Document): String {
        val content = readDocumentText(document.url)
        return """
            ## The File: ${document.fileName}
            <file>
            $content
            </file>
        """.trimIndent()
    }

    private fun readDocumentText(url: String): String {
        val file = urlToFile(url)
        if (file == null || !file.exists()) return "[ERROR: 文件不存在]"
        return runCatching { file.readText() }.getOrElse { "[ERROR: 读取文件失败]" }
    }

    /**
     * `file://` 地址 → java.io.File（纯 JVM，避开 androidx.Uri 依赖）。
     *
     * ⚠ 必须经 [AttachmentPaths.localPathOf] **解码**（2026-09-26 #18）：落库 url 是 `Uri.fromFile` 的
     * 百分号转义形态（物理名的扩展名取自用户文件名，可为中文/带空格），裸剥前缀得到的是不存在的路径
     * ⇒ 文档内容被静默换成「[ERROR: 文件不存在]」——模型看不到文件，UI 无任何提示。
     * 非 `file://` 的 url 返回 null ⇒ 走既有的「文件不存在」降级（与改前行为一致）。
     */
    private fun urlToFile(url: String): File? {
        val path = AttachmentPaths.localPathOf(url) ?: return null
        return if (path.isBlank()) null else File(path)
    }

    private fun ChatRole.promptRole(): String = when (this) {
        ChatRole.User -> "user"
        ChatRole.Assistant -> "assistant"
    }
}
