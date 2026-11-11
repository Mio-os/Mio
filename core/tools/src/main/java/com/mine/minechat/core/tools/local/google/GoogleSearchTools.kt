package com.mine.minechat.core.tools.local.google

import com.mine.minechat.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 谷歌网页搜索：关键词 → 标题/链接/摘要列表（参数语义照搬源项目已验证设计）。
internal class GoogleSearchTool(
    private val grabber: GoogleGrabber,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_search",
        description = "谷歌网页搜索：返回标题、链接与摘要，支持时间范围、站点限定、分页与语言地区。" +
            "需要搜索网络信息时优先用本工具；被风控拦截时会如实报错。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "搜索关键词")
                    })
                    put("num_results", buildJsonObject {
                        put("type", "integer")
                        put("description", "返回条数 1-10，默认 5")
                    })
                    put("time_range", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            GoogleUrl.TIME_RANGES.keys.forEach { add(it) }
                        })
                        put("description", "时间过滤，可空：past_hour/past_day/past_week/past_month/past_year")
                    })
                    put("site", buildJsonObject {
                        put("type", "string")
                        put("description", "限定站点域名（如 github.com、reddit.com），可空")
                    })
                    put("page", buildJsonObject {
                        put("type", "integer")
                        put("description", "结果页码 1-10，默认 1")
                    })
                    put("language", buildJsonObject {
                        put("type", "string")
                        put("description", "语言代码（如 en/zh/ja/de），可空默认英文")
                    })
                    put("region", buildJsonObject {
                        put("type", "string")
                        put("description", "地区代码（如 us/jp/de），可空")
                    })
                },
            )
            put("required", buildJsonArray { add("query") })
        },
        source = ToolSource.LOCAL,
        group = GOOGLE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val query = jsonStr(arguments["query"])
        if (query.isBlank()) return fail("未提供 query")
        val num = jsonInt(arguments["num_results"], 5)
        val timeRange = jsonStr(arguments["time_range"]).trim()
        if (timeRange.isNotEmpty() && timeRange !in GoogleUrl.TIME_RANGES) {
            return fail("time_range 只支持 ${GoogleUrl.TIME_RANGES.keys.joinToString("/")}，收到：$timeRange")
        }
        val site = jsonStr(arguments["site"]).trim()
        val page = jsonInt(arguments["page"], 1)
        val language = jsonStr(arguments["language"]).trim()
        val region = jsonStr(arguments["region"]).trim()

        val url = GoogleUrl.searchUrl(query, num, timeRange.ifEmpty { null }, site.ifEmpty { null }, page, language.ifEmpty { null }, region.ifEmpty { null })
        val key = "search|q=$query|n=${GoogleUrl.clampResults(num)}|t=$timeRange|s=$site|p=${GoogleUrl.clampPage(page)}|l=$language|r=$region"
        return grabber.grabStructured(key, url, GoogleScript.serp(GoogleUrl.clampResults(num))) {
            GoogleJson.formatSerpOrNull(query, "网页", it)
        }
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)
}

// 谷歌新闻搜索：同 SERP 壳换 tbm=nws，多抽来源与时间两字段。
internal class GoogleNewsTool(
    private val grabber: GoogleGrabber,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_news",
        description = "谷歌新闻搜索：返回近期相关新闻的标题、来源、时间与链接。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "新闻搜索关键词")
                    })
                    put("num_results", buildJsonObject {
                        put("type", "integer")
                        put("description", "返回条数 1-10，默认 5")
                    })
                },
            )
            put("required", buildJsonArray { add("query") })
        },
        source = ToolSource.LOCAL,
        group = GOOGLE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val query = jsonStr(arguments["query"])
        if (query.isBlank()) return fail("未提供 query")
        val num = GoogleUrl.clampResults(jsonInt(arguments["num_results"], 5))
        val url = GoogleUrl.newsUrl(query, num)
        return grabber.grabStructured("news|q=$query|n=$num", url, GoogleScript.serp(num)) {
            GoogleJson.formatSerpOrNull(query, "新闻", it)
        }
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)
}
