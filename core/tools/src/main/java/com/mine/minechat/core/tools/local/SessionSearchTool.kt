package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.session.SessionQuery
import com.mine.minechat.core.domain.tool.SESSION_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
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
        description = "检索历史内容：默认跨全部会话搜消息全文（找旧对话里聊过的内容），" +
            "in_events=true 时翻本会话的执行事件日志（查之前调过什么工具、参数与结果）。" +
            "适合回忆旧结论、找某句话在哪个会话、审计自己做过什么。",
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
                            put("description", "true = 检索本会话事件日志（工具调用/结果审计）而非消息正文；缺省 false")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("query") })
        },
        source = ToolSource.LOCAL,
        group = SESSION_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val q = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (q.isEmpty()) return ToolResultContent("❌ 缺少参数 query。", isError = true)
        val limit = (arguments["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)
        val sessionIdArg = arguments["session_id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        if (arguments["in_events"]?.jsonPrimitive?.booleanOrNull == true) {
            val sid = sessionIdArg ?: call.sessionId.takeIf { it.isNotBlank() }
                ?: return ToolResultContent("❌ 事件检索需要会话（缺 session_id 且无会话上下文）。", isError = true)
            val lines = query.searchEvents(sid, q, limit)
            if (lines.isEmpty()) {
                return ToolResultContent("事件日志里没有匹配「$q」的记录（日志是进程内审计面，旧会话或未记日志的会话可能为空）。")
            }
            return ToolResultContent("会话事件日志命中 ${lines.size} 条（保最近）：\n" + lines.joinToString("\n"))
        }

        val hits = query.searchMessages(q, sessionIdArg, limit)
        if (hits.isEmpty()) {
            return ToolResultContent("没有搜到包含「$q」的消息。可换关键词；要查执行记录（工具调用/结果）用 in_events=true。")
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