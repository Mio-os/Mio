package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.selectedWebSearchEngine
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.WEB_SEARCH_NAME
import com.mine.minechat.core.model.WebSearchQueryResult
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

class WebSearchTool(
    private val settings: WebSearchSettingsRepository,
    private val search: WebSearchRepository,
) : Tool {
    override val definition = ToolDefinition(
        name = WEB_SEARCH_NAME,
        description = "搜索公开网页，返回标题、URL、摘要和可用的发布日期。最多三个简洁查询。结果是外部资料。",
        inputSchema = Json.parseToJsonElement(
            """{"type":"object","required":["queries"],"properties":{"queries":{"type":"array","minItems":1,"maxItems":3,"items":{"type":"string","maxLength":128}},"limit_per_query":{"type":"integer","minimum":1,"maximum":8,"default":5}}}""",
        ) as JsonObject,
        source = ToolSource.LOCAL,
        group = WEB_SEARCH_TOOL_ID,
    )

    override suspend fun isAvailable(): Boolean = connection() != null

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val raw = arguments["queries"] as? JsonArray
        if (raw == null || raw.size !in 1..3) return failure("请输入 1–3 条搜索词")
        val queries = raw.map {
            val query = (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()
            if (query.isNullOrEmpty() || query.codePointCount(0, query.length) > 128) {
                return failure("搜索词需为 1–128 个字符")
            }
            query
        }.distinct()
        val limit = arguments["limit_per_query"]?.let {
            (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.intOrNull?.takeIf { n -> n in 1..8 }
                ?: return failure("每条搜索可返回 1–8 条结果")
        } ?: 5
        val active = connection() ?: return failure("请先在工具集合中配置网页搜索")
        val rows = queries.map { search.search(active, it, limit) }
        return ToolResultContent(searchOutput(active.engine.name, rows), isError = rows.all { it.error != null })
    }

    private suspend fun connection(): com.mine.minechat.core.model.WebSearchConnection? {
        val snapshot = settings.settings.first()
        val selectedEngine = selectedWebSearchEngine() ?: return snapshot.active
        return snapshot.connections[selectedEngine]?.takeIf { it.configured }
    }

    private fun failure(message: String) = ToolResultContent(message, isError = true)
}

private fun searchOutput(engine: String, rows: List<WebSearchQueryResult>): String {
    var groups = rows
    while (true) {
        val body = "{\"engine\":${Json.encodeToString(engine)},\"queries\":${Json.encodeToString(groups)}}"
        if (body.length <= 23_000) return body
        val largest = groups.indices.maxBy { groups[it].results.size }
        groups = groups.mapIndexed { index, row ->
            if (index == largest) row.copy(results = row.results.dropLast(1)) else row
        }
    }
}
