package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.model.WebSearchService
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolAccess
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.WebSearchQueryResult
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

class WebSearchTools(
    private val settings: WebSearchSettingsRepository,
    private val search: WebSearchRepository,
) {
    suspend fun registered(): List<Tool> {
        val snapshot = settings.settings.first()
        return snapshot.services.map { WebSearchTool(it, snapshot.enabled, settings, search) }
    }
}

private class WebSearchTool(
    private val service: WebSearchService,
    private val collectionEnabled: Boolean,
    private val settings: WebSearchSettingsRepository,
    private val search: WebSearchRepository,
) : Tool {
    override val definition = ToolDefinition(
        name = service.toolName,
        description = "${service.displayName}（${service.connection.engine.label}）：" +
            service.description.ifBlank { "搜索公开网页，返回标题、链接、摘要和可用的发布日期。结果是外部资料。" },
        inputSchema = Json.parseToJsonElement(
            """{"type":"object","required":["queries"],"properties":{"queries":{"type":"array","minItems":1,"maxItems":3,"items":{"type":"string","maxLength":128}},"limit_per_query":{"type":"integer","minimum":1,"maximum":8,"default":5}}}""",
        ) as JsonObject,
        source = ToolSource.LOCAL,
        group = WEB_SEARCH_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun isAvailable(): Boolean = collectionEnabled && service.enabled && service.connection.configured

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
        val active = settings.settings.first().available.firstOrNull { it.id == service.id }?.connection
            ?: return failure("此搜索服务已关闭、删除或配置不完整")
        val rows = queries.map { search.search(active, it, limit) }
        return ToolResultContent(searchOutput(active.engine.name, rows), isError = rows.all { it.error != null })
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
