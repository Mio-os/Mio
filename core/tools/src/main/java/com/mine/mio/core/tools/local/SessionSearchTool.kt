package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.SessionQuery
import com.mine.mio.core.domain.tool.SESSION_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 会话检索工具 session_search（#72 M3）：跨会话全文找旧对话内容，或翻本会话的事件日志（工具调用/结果审计）。
// 双源：消息全文（message_part LIKE，命中带会话/角色/分片类型/片段）+ 事件日志（payload 文本过滤，保最近）。
class SessionSearchTool(private val query: SessionQuery) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "按关键词检索历史消息，默认跨全部会话，可指定 session_id。" +
            "in_events=true 时检索指定会话的执行事件日志，默认当前会话。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "query",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "检索关键词（消息正文或事件内容包含它）")
                        },
                    )
                    put(
                        "session_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "限定会话 id；缺省 = 全部会话（in_events 时缺省用当前会话）")
                        },
                    )
                    put(
                        "limit",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "命中条数上限（1..30，缺省 10）")
                        },
                    )
                    put(
                        "in_events",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "true = 检索指定会话的执行事件日志，默认当前会话；false = 检索消息正文，默认 false")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("query") })
        },
        source = ToolSource.LOCAL,
        group = SESSION_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        com.mine.mio.core.tools.ToolArgGuards.rejectUnknownKeys(arguments, setOf("query", "session_id", "limit", "in_events"), TOOL_NAME)?.let { return it }
        val q = (arguments["query"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (q.isEmpty()) return ToolResultContent("❌ 缺少参数 query。", isError = true)
        val limit = com.mine.mio.core.tools.ToolArgGuards.optPositiveInt(arguments, "limit", DEFAULT_LIMIT, MAX_LIMIT)
        val sessionIdArg = (arguments["session_id"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        if ((arguments["in_events"] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull == true) {
            val sid = sessionIdArg ?: call.sessionId.takeIf { it.isNotBlank() }
                ?: return ToolResultContent("❌ 事件检索需要会话（缺 session_id 且无会话上下文）。", isError = true)
            val lines = query.searchEvents(sid, q, limit)
            if (lines.isEmpty()) {
                return ToolResultContent("事件日志里没有匹配「$q」的记录。")
            }
            return ToolResultContent("会话事件日志命中 ${lines.size} 条（保最近）：\n" + lines.joinToString("\n"))
        }

        val hits = query.searchMessages(q, sessionIdArg, limit)
        if (hits.isEmpty()) {
            return ToolResultContent("没有搜到包含「$q」的消息。")
        }
        val lines = hits.joinToString("\n") { h ->
            "· 「${h.sessionTitle}」sid=${h.sessionId} [${h.role}/${h.partType}] ${h.snippet}"
        }
        return ToolResultContent("命中 ${hits.size} 条：\n$lines")
    }

    companion object {
        const val TOOL_NAME = "session_search"
        const val DEFAULT_LIMIT = 10
        const val MAX_LIMIT = 30
    }
}
