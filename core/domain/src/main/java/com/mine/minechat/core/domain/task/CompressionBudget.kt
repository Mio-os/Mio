package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.attachment.filekind.DocumentPromptText
import com.mine.minechat.core.domain.attachment.filekind.FileClassifier
import com.mine.minechat.core.domain.attachment.filekind.FileKind
import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import java.io.File

// 预算尺子：估算当前发送窗口的历史规模，供触发线比较与门禁使用
object CompressionBudget {

    // 拉丁文每多少字符算 1 token（中文按 1 字 ≈ 1 token）
    const val CHARS_PER_TOKEN_LATIN = 4

    // 每条消息的固定开销，避免极短消息被估成 0
    const val PER_MESSAGE_OVERHEAD_TOKENS = 4

    // 附件占位符的固定计额（一行占位符 + 模板开销的粗量）
    private const val PLACEHOLDER_TOKENS = 32

    // 文本附件的粗估密度：混合内容（拉丁 4 字符/token ≈ 4 字节、CJK 3 字节/字 ≈ 3 字节/token）取 3 字节
    private const val BYTES_PER_TOKEN_ROUGH = 3L

    // 字符估算：CJK 按 1 token/字，其余按 CHARS_PER_TOKEN_LATIN 字符 1 token，向上取整
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (isCjk(ch)) cjk++ else other++
        }
        return cjk + (other + CHARS_PER_TOKEN_LATIN - 1) / CHARS_PER_TOKEN_LATIN
    }

    // 一组消息的估算：可计量文本 + 每条固定开销 + 附件计额；图片不计（vision 通道不占文本位）
    fun estimateMessagesTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { estimateTokens(measurableText(it)) + PER_MESSAGE_OVERHEAD_TOKENS + attachmentTokens(it) }

    // 附件计额（2026-11-13 归一化后 Document 不再零计）：Text 型按 min(文件大小, 内联帽) 粗估，
    // 其余按占位符固定小值；未知后缀按文本方向估（宁过额触发压缩，不漏计撑爆上下文）。
    private fun attachmentTokens(message: ChatMessage): Int =
        message.parts.filterIsInstance<ChatMessagePart.Document>().sumOf { attachmentTokens(it) }

    private fun attachmentTokens(d: ChatMessagePart.Document): Int {
        val kind = FileClassifier.kindByExtension(d.fileName) ?: FileKind.Text
        if (kind != FileKind.Text) return PLACEHOLDER_TOKENS
        val path = AttachmentPaths.localPathOf(d.url) ?: return PLACEHOLDER_TOKENS
        val size = runCatching { File(path).length() }.getOrDefault(0L)
        if (size <= 0L) return PLACEHOLDER_TOKENS
        return (minOf(size, DocumentPromptText.INLINE_CAP_BYTES.toLong()) / BYTES_PER_TOKEN_ROUGH).toInt()
    }

    // 当前发送窗口的历史规模：锚点 = 窗口内最近一条带 usage 的消息，其后与输入用字符估算补齐
    fun historyTokens(chain: List<ChatMessage>, pendingInput: String = ""): Int {
        val window = chain.subList(ChainWindow.foldStartIndex(chain), chain.size)
        val anchor = window.indexOfLast { ((it.lastUsage ?: it.usage)?.promptTokens ?: 0) > 0 }
        val anchorTokens = if (anchor < 0) {
            0
        } else {
            window[anchor].lastUsage?.promptTokens ?: window[anchor].usage?.promptTokens ?: 0
        }
        val tail = if (anchor < 0) window else window.subList(anchor + 1, window.size)
        return anchorTokens + estimateMessagesTokens(tail) + estimateTokens(pendingInput)
    }

    // 参与计量的文本：正文 / 摘要正文 / 工具入参与结果
    private fun measurableText(message: ChatMessage): String = buildString {
        for (part in message.parts) {
            when (part) {
                is ChatMessagePart.Text -> append(part.content)
                is ChatMessagePart.Summary -> append(part.content)
                is ChatMessagePart.Tool -> append(part.arguments).append(part.content)
                else -> Unit
            }
        }
    }

    // CJK 区判定：按 1 字 ≈ 1 token 计
    private fun isCjk(ch: Char): Boolean = when (ch.code) {
        in 0x3000..0x303F -> true   // CJK 标点
        in 0x3040..0x30FF -> true   // 日文假名
        in 0x3400..0x4DBF -> true   // 汉字扩展 A
        in 0x4E00..0x9FFF -> true   // 汉字基本区
        in 0xAC00..0xD7AF -> true   // 谚文音节
        in 0xF900..0xFAFF -> true   // 汉字兼容区
        in 0xFF00..0xFF60 -> true   // 全角形式
        else -> false
    }
}