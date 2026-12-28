package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.model.ChatMessagePart

internal fun contentDocumentKey(message: String, part: PartKey): String = "$message/$part"

internal fun contentDocumentKeys(message: String, parts: List<ChatMessagePart>): List<String> =
    PartKeyMapper.map(parts).map { (key, _) -> contentDocumentKey(message, key) }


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
    // 流式阶段尚未出现可见字符的暂态空白正文或 NativeState（不占用可见序位，避免增删导致后续移位）
    data class TransientBlank(val rawIndex: Int) : PartKey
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
                is ChatMessagePart.Hook -> {
                    val id = "${part.hookId}:${part.stage}"
                    val ord = mediaCounts.merge("hook:$id", 1, Int::plus)!! - 1
                    PartKey.Media("hook", id, ord)
                }
                is ChatMessagePart.NativeState -> PartKey.TransientBlank(rawIndex)
            }
            result += key to part
        }
        return result
    }
}
