package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.util.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

// 萌娘百科本地工具：3 个工具走 MediaWiki API，返回纯文本供 LLM 汇总。

private const val API_BASE = "https://moegirl.icu/api.php"
private const val SITE_BASE = "https://moegirl.icu"

// 萌娘百科本地工具组 id（存进 Assistant.localTools，勾选后其 search/page/sections 三子工具全部可用）。

// 可取消阻塞 HTTP（协程取消 → call.cancel 掐 socket）——工具在生成里跑，用户按停要能立刻醒
private suspend fun moegirlGet(params: Map<String, String>, http: OkHttpClient): String {
    val qs = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    val request = Request.Builder()
        .url("$API_BASE?$qs")
        .header("User-Agent", "Mozilla/5.0")
        .header("Accept", "*/*")
        .build()
    return http.newCall(request).executeCancellable().use { response -> response.body?.string() ?: "{}" }
}

private fun cleanWikiText(text: String): String = text
    .replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
    .replace(Regex("'''(.*?)'''"), "**$1**")
    .replace(Regex("''(.*?)''"), "*$1*")
    .replace(Regex("\\[\\[([^|\\]]+)\\|([^\\]]+)\\]\\]"), "[$2]($1)")
    .replace(Regex("\\[\\[([^\\]]+)\\]\\]"), "[$1]($1)")
    .replace(Regex("(?m)^==\\s*(.*?)\\s*==$"), "## $1")
    .replace(Regex("(?m)^===\\s*(.*?)\\s*===$"), "### $1")

private fun extractHeadings(text: String): String {
    val headings = Regex("(?m)^(#{1,6})\\s+(.+)$").findAll(text).toList()
    if (headings.isEmpty()) return ""
    val sb = StringBuilder()
    sb.appendLine("📋 页面目录")
    sb.appendLine("=".repeat(20))
    headings.forEach { m ->
        val level = m.groupValues[1].length
        sb.appendLine("  ".repeat(level - 1) + "• " + m.groupValues[2])
    }
    sb.appendLine()
    return sb.toString()
}

private fun jsonInt(json: JsonElement?, default: Int = 0): Int = json?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: default
private fun jsonStr(json: JsonElement?, default: String = ""): String = json?.jsonPrimitive?.contentOrNull ?: default

// 1. moegirl_search
private class MoegirlSearchTool(private val http: OkHttpClient) : Tool {
    override val definition = ToolDefinition(
        name = "moegirl_search",
        description = "搜索萌娘百科条目，返回标题、链接和摘要。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("keyword", buildJsonObject { put("type", "string"); put("description", "搜索关键词") })
                    put(
                        "limit",
                        buildJsonObject { put("type", "integer"); put("description", "返回结果数量，默认5"); put("default", 5) },
                    )
                },
            )
            put("required", buildJsonArray { add("keyword") })
        },
        source = ToolSource.LOCAL,
        group = MOEGIRL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val keyword = jsonStr(arguments["keyword"])
        if (keyword.isBlank()) return@withContext ToolResultContent("❌ 未提供搜索关键词", isError = true)
        val limit = jsonInt(arguments["limit"], 5)

        val raw = moegirlGet(
            mapOf(
                "action" to "query", "format" to "json", "list" to "search",
                "srsearch" to keyword, "srlimit" to limit.toString(), "srprop" to "snippet",
            ),
            http,
        )

        val data = Json.parseToJsonElement(raw).jsonObject
        if (data.containsKey("error")) return@withContext ToolResultContent("❌ API 错误: $raw", isError = true)
        val items = data["query"]?.jsonObject?.get("search")?.jsonArray
        if (items == null || items.isEmpty()) return@withContext ToolResultContent("❌ 未找到相关条目")

        val sb = StringBuilder()
        sb.appendLine("🔍 萌娘百科搜索结果")
        sb.appendLine("=".repeat(20))
        items.forEachIndexed { i, item ->
            val obj = item.jsonObject
            val snippet = jsonStr(obj["snippet"]).replace(Regex("<[^>]*>"), "")
            val pageid = jsonInt(obj["pageid"])
            sb.appendLine()
            sb.appendLine("${i + 1}. ${jsonStr(obj["title"])}")
            sb.appendLine("   页面ID: $pageid")
            sb.appendLine("   链接: $SITE_BASE/index.php?curid=$pageid")
            sb.appendLine("   摘要: $snippet")
        }
        ToolResultContent(sb.toString())
    }
}

// 2. moegirl_page
private class MoegirlPageTool(private val http: OkHttpClient) : Tool {
    override val definition = ToolDefinition(
        name = "moegirl_page",
        description = "读取萌娘百科页面内容和目录，按 max_length 限制正文长度。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pageid", buildJsonObject { put("type", "integer"); put("description", "页面ID（与 title 二选一）") })
                    put("title", buildJsonObject { put("type", "string"); put("description", "页面标题（与 pageid 二选一）") })
                    put(
                        "max_length",
                        buildJsonObject { put("type", "integer"); put("description", "最大返回字符数，默认2000"); put("default", 2000) },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = MOEGIRL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val pageid = jsonInt(arguments["pageid"])
        val title = jsonStr(arguments["title"])
        val maxLen = if (jsonInt(arguments["max_length"]) == 0) 2000 else jsonInt(arguments["max_length"], 2000)

        if (pageid == 0 && title.isBlank()) return@withContext ToolResultContent("❌ 请提供 pageid 或 title", isError = true)

        val params = mutableMapOf("action" to "parse", "format" to "json", "prop" to "wikitext")
        if (pageid != 0) params["pageid"] = pageid.toString() else params["page"] = title

        val raw = moegirlGet(params, http)
        val data = Json.parseToJsonElement(raw).jsonObject
        if (data.containsKey("error")) return@withContext ToolResultContent("❌ API 错误: $raw", isError = true)

        val parse = data["parse"]?.jsonObject
            ?: return@withContext ToolResultContent("❌ 获取页面失败: 无 parse 数据", isError = true)
        val pageTitle = jsonStr(parse["title"], title.ifBlank { pageid.toString() })
        val content = jsonStr(parse["wikitext"]?.jsonObject?.get("*"))

        val cleaned = cleanWikiText(content)
        val toc = extractHeadings(cleaned)
        val body = if (cleaned.length > maxLen) cleaned.take(maxLen) else cleaned
        val suffix = if (cleaned.length > maxLen) "\n\n... (剩余 ${cleaned.length - maxLen} 字符)" else "\n\n(完整内容，共 ${cleaned.length} 字符)"

        ToolResultContent("$toc📖 $pageTitle\n${"=".repeat(pageTitle.length + 3)}\n\n$body$suffix")
    }
}

// 3. moegirl_sections
private class MoegirlSectionsTool(private val http: OkHttpClient) : Tool {
    override val definition = ToolDefinition(
        name = "moegirl_sections",
        description = "读取萌娘百科页面中指定段落或模板的内容。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("pageid", buildJsonObject { put("type", "integer"); put("description", "页面ID") })
                    put("title", buildJsonObject { put("type", "string"); put("description", "页面标题") })
                    put("section_titles", buildJsonObject { put("type", "array"); put("description", "要提取的段落标题列表") })
                    put("template_names", buildJsonObject { put("type", "array"); put("description", "要提取的模板名称列表") })
                    put(
                        "max_length",
                        buildJsonObject { put("type", "integer"); put("description", "最大返回字符数，默认5000"); put("default", 5000) },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = MOEGIRL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val pageid = jsonInt(arguments["pageid"])
        val title = jsonStr(arguments["title"])
        val sectionTitles = arguments["section_titles"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
        val templateNames = arguments["template_names"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
        val maxLen = if (jsonInt(arguments["max_length"]) == 0) 5000 else jsonInt(arguments["max_length"], 5000)

        if (sectionTitles.isEmpty() && templateNames.isEmpty()) {
            return@withContext ToolResultContent("❌ 请提供 section_titles 或 template_names", isError = true)
        }
        if (pageid == 0 && title.isBlank()) return@withContext ToolResultContent("❌ 请提供 pageid 或 title", isError = true)

        val params = mutableMapOf("action" to "parse", "format" to "json", "prop" to "wikitext")
        if (pageid != 0) params["pageid"] = pageid.toString() else params["page"] = title

        val raw = moegirlGet(params, http)
        val data = Json.parseToJsonElement(raw).jsonObject
        if (data.containsKey("error")) return@withContext ToolResultContent("❌ API 错误: $raw", isError = true)

        val content = jsonStr(data["parse"]?.jsonObject?.get("wikitext")?.jsonObject?.get("*"))
        val lines = content.split("\n")
        val results = mutableListOf<String>()

        for (st in sectionTitles) {
            var found = false
            var headingLevel = 0
            val buf = mutableListOf<String>()
            for (line in lines) {
                val hm = Regex("^(=+)\\s*(.*?)\\s*\\1\\s*$").find(line)
                if (hm != null) {
                    val level = hm.groupValues[1].length
                    val hTitle = hm.groupValues[2]
                    if (!found && st.lowercase() in hTitle.lowercase()) {
                        found = true
                        headingLevel = level
                        buf.add("📖 $hTitle")
                        buf.add("=".repeat(hTitle.length + 3))
                        continue
                    }
                    if (found && level <= headingLevel) break
                }
                if (found) buf.add(line)
            }
            if (found) results.add(buf.joinToString("\n"))
        }

        for (tn in templateNames) {
            val pattern = Regex("\\{\\{${Regex.escape(tn)}.*?\\}\\}", RegexOption.DOT_MATCHES_ALL)
            pattern.findAll(content).forEach { match ->
                results.add("🔧 模板: $tn\n${"=".repeat(tn.length + 5)}\n\n${match.value}")
            }
        }

        if (results.isEmpty()) {
            return@withContext ToolResultContent(
                "❌ 未找到匹配的标题或模板\n标题: ${sectionTitles.joinToString()}\n模板: ${templateNames.joinToString()}",
                isError = true,
            )
        }

        val combined = results.joinToString("\n\n${"-".repeat(50)}\n\n")
        val body = if (combined.length > maxLen) combined.take(maxLen) + "\n\n... (剩余 ${combined.length - maxLen} 字符)" else combined
        ToolResultContent(body)
    }
}

// 萌娘百科本地工具清单（3 个子工具）。
// http 从共享 OkHttp 客户端派生一次（base.newBuilder()，共享连接池），三个子工具共用。
fun moegirlTools(base: OkHttpClient): List<Tool> {
    val http = base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    return listOf(MoegirlSearchTool(http), MoegirlPageTool(http), MoegirlSectionsTool(http))
}
