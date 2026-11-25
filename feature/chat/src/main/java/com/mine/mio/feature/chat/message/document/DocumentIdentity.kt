package com.mine.mio.feature.chat.message.document

import com.mine.mio.core.model.ChatMessagePart

// 稳定逻辑 part 身份：不依赖可能因 PartFlow.finalParts 过滤空白 Text 而漂移的数组下标。
sealed interface PartKey {
    // 非空正文段（按规范化非空序稳定编号，跨 live→final 过滤空白 Text 不移位）
    data class Body(val ordinal: Int) : PartKey
    // 思考段（按思考段逻辑序稳定编号）
    data class Thinking(val ordinal: Int) : PartKey
    // 工具调用（直接锚定稳定 callId）
    data class Tool(val callId: String) : PartKey
    // 附件（按 uri + 同 uri 出现序号锚定）
    data class Attachment(val uri: String, val ordinal: Int) : PartKey
    // 生成物 / 音频 / 其它非文本分片（按类型 + 稳定标识锚定）
    data class Media(val kind: String, val id: String, val ordinal: Int) : PartKey
    // 流式阶段尚未出现可见字符的暂态空白正文（不占用 Body 序位，避免结算剥离导致后续移位）
    data class TransientBlank(val rawIndex: Int) : PartKey
}

// 文档全局唯一逻辑身份（跨 live / terminal / 冷历史恒等）。
data class DocumentId(
    val sessionId: String,
    val messageId: String,
    val partKey: PartKey,
)

// 语义修复模式：进行中（允许未闭围栏/半标签容错）vs 终态规范编译。
enum class CompletionMode { STREAMING_REPAIR, TERMINAL }

// 决定文档语义产物的全量配置指纹（任一字段变化触发完整重编，绝不复用不兼容旧稿）。
data class DisplayOptions(
    val markdownEnabled: Boolean = true,
    val latexEnabled: Boolean = true,
    val htmlEnabled: Boolean = true,
    val mermaidEnabled: Boolean = true,
    val skinFingerprint: Long = 0L,
    val macroFingerprint: Long = 0L,
)

// 源版本戳：chainEpoch 区分纯追加链与非追加重置（编辑/换肤/重生成）；revision 单调递增。
data class SourceStamp(
    val chainEpoch: Long,
    val revision: Long,
    val completionMode: CompletionMode,
)

// 半开 UTF-16 字符区间 [start, end)。
data class SourceSpan(val start: Int, val end: Int) {
    init {
        require(start >= 0 && end >= start) { "Invalid SourceSpan [$start, $end)" }
    }

    val length: Int get() = end - start
    val isEmpty: Boolean get() = start == end

    fun contains(offset: Int): Boolean = offset in start until end

    fun overlaps(other: SourceSpan): Boolean = start < other.end && other.start < end

    fun intersect(other: SourceSpan): SourceSpan? {
        val s = maxOf(start, other.start)
        val e = minOf(end, other.end)
        return if (s <= e) SourceSpan(s, e) else null
    }

    companion object {
        val EMPTY = SourceSpan(0, 0)
    }
}

// 将消息的 ChatMessagePart 列表映射为稳定 (PartKey, part) 对：
// 关键不变量：PartFlow.finalParts 在结算时过滤 content.isBlank() 的 Text；
// 本映射仅对非空 Text 分配 Body(ordinal)，空白 Text 归 TransientBlank，
// 因此结算剥离空白段时，后续所有 Body / Thinking / Tool 身份 100% 保持不变且冷启动可完全重现。
object PartKeyMapper {

    fun map(parts: List<ChatMessagePart>): List<Pair<PartKey, ChatMessagePart>> {
        var bodyOrdinal = 0
        var thinkingOrdinal = 0
        var unnamedToolOrdinal = 0
        val attachmentCounts = HashMap<String, Int>()
        val mediaCounts = HashMap<String, Int>()
        val result = ArrayList<Pair<PartKey, ChatMessagePart>>(parts.size)
        parts.forEachIndexed { rawIndex, part ->
            val key: PartKey = when (part) {
                is ChatMessagePart.Text -> if (part.content.isBlank()) {
                    PartKey.TransientBlank(rawIndex)
                } else {
                    PartKey.Body(bodyOrdinal++)
                }
                is ChatMessagePart.Thinking -> PartKey.Thinking(thinkingOrdinal++)
                is ChatMessagePart.Tool -> {
                    val cid = part.toolCallId?.takeIf { it.isNotBlank() }
                        ?: "legacy:${part.name}:${unnamedToolOrdinal++}"
                    PartKey.Tool(cid)
                }
                is ChatMessagePart.Image -> {
                    val ord = attachmentCounts.merge("img:${part.url}", 1, Int::plus)!! - 1
                    PartKey.Attachment(part.url, ord)
                }
                is ChatMessagePart.Document -> {
                    val ord = attachmentCounts.merge("doc:${part.url}", 1, Int::plus)!! - 1
                    PartKey.Attachment(part.url, ord)
                }
                is ChatMessagePart.Deliverable -> {
                    val ord = mediaCounts.merge("deliv:${part.path}", 1, Int::plus)!! - 1
                    PartKey.Media("deliverable", part.path, ord)
                }
                is ChatMessagePart.A2ui -> {
                    val ord = mediaCounts.merge("a2ui", 1, Int::plus)!! - 1
                    PartKey.Media("a2ui", "", ord)
                }
                is ChatMessagePart.McpApp -> {
                    val id = "${part.serverId}:${part.resourceUri}"
                    val ord = mediaCounts.merge("mcp:$id", 1, Int::plus)!! - 1
                    PartKey.Media("mcp_app", id, ord)
                }
                is ChatMessagePart.Summary -> {
                    val id = "${part.foldedFromId}:${part.foldedToId}"
                    val ord = mediaCounts.merge("sum:$id", 1, Int::plus)!! - 1
                    PartKey.Media("summary", id, ord)
                }
                is ChatMessagePart.WebSearch -> {
                    val ord = mediaCounts.merge("web_search", 1, Int::plus)!! - 1
                    PartKey.Media("web_search", "", ord)
                }
            }
            result += key to part
        }
        return result
    }
}
