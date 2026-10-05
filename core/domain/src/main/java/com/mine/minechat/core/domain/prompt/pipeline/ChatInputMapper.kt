package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.PromptMessage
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

    /** 聊天历史 → 管线历史行（role 用 OpenAI 语义 user/assistant）。 */
    fun historyOf(history: List<ChatMessage>): List<PipelineHistoryMessage> =
        history.map { PipelineHistoryMessage(it.role.promptRole(), textOf(it.parts)) }

    /** 本轮用户输入 → (文本, 图片)。文本 = 各 Text/Document 块按序 '\n' 拼接。 */
    fun userInputOf(parts: List<ChatMessagePart>): Pair<String, List<PromptImage>> {
        val images = parts.filterIsInstance<ChatMessagePart.Image>().map { PromptImage(it.url) }
        return textOf(parts) to images
    }

    /** 管线产物 → 请求消息序列；[images] 挂到最后一条 user 消息（无则追加纯图片 user 消息）。 */
    fun toPromptMessages(
        msgs: List<PipelineMessage>,
        images: List<PromptImage> = emptyList(),
    ): List<PromptMessage> {
        val out = msgs.map { PromptMessage(it.role, listOf(it.content)) }.toMutableList()
        if (images.isEmpty()) return out
        val idx = out.indexOfLast { it.role == "user" }
        if (idx >= 0) out[idx] = out[idx].copy(images = images)
        else out += PromptMessage("user", emptyList(), images)
        return out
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
