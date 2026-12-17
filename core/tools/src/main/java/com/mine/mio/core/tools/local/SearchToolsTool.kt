package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.tool.SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.SEARCH_TOOL_NAME
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.poolTools
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// search_tools：搜工具池（本地工具 + enabled MCP），返回 name/组/描述瘦身版，并把命中记入会话激活集
// （激活制：命中件下一轮起并进 tools 声明才能被调用）。无会话上下文只回结果不记激活。
// 排序四档：name 精确 > name 包含 > 组名 > 描述分词。构造收 catalog 懒引用以破 Koin 装配自引用环。
// per-tool 禁用集（D7）已于 2026-11-10 退役：所有工具存在即入池可搜。
class SearchToolsTool(
    private val catalog: Lazy<ToolCatalog>,
    private val mcpServerRepo: McpServerRepository,
    private val descriptionRepo: ToolDescriptionRepository,
    private val revealRegistry: ToolRevealRegistry,
    private val admissions: com.mine.mio.core.domain.tool.ToolOfferPolicy? = null,
) : Tool {

    override val definition: ToolDefinition = ToolDefinition(
        name = SEARCH_TOOL_NAME,
        description = "按关键词搜索可用工具池并将命中工具激活进后续调用列表。" +
            "当用户需求涉及当前工具列表里尚未声明的能力（如搜索、网页抓取、记忆、知识库、技能、无损上下文、浏览器、设备操控、生图/视频、配置管理或 MCP）时，先调用本工具搜索并激活再执行。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put(
                    "query",
                    buildJsonObject {
                        put("type", "string")
                        put("description", "搜索关键词：工具名、能力、用途皆可（中英文均可）；也支持 select:toolA,toolB 精确批量激活")
                    },
                )
                put(
                    "limit",
                    buildJsonObject {
                        put("type", "integer")
                        put("description", "返回条数上限，默认 5，最大 10")
                    },
                )
            })
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
        },
        source = ToolSource.LOCAL,
        group = SEARCH_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
        executionMode = ToolExecutionMode.EXCLUSIVE,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent {
        com.mine.mio.core.tools.ToolArgGuards.rejectUnknownKeys(arguments, setOf("query", "limit"), SEARCH_TOOL_NAME)?.let { return it }
        val query = (arguments["query"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (query.isEmpty()) {
            return ToolResultContent("❌ 缺少搜索关键词（参数 query）", isError = true)
        }
        val limit = com.mine.mio.core.tools.ToolArgGuards.optPositiveInt(arguments, "limit", DEFAULT_LIMIT, MAX_LIMIT)

        val serverIds = mcpServerRepo.servers.first().filter { it.enabled }.map { it.id }
        val identity = com.mine.mio.core.domain.tool.TurnIdentity(call.sessionId, runSource = call.runSource, context = call.context)
        val pool = catalog.value.poolTools(serverIds).filter { com.mine.mio.core.domain.tool.modelVisibleTool(it.definition, identity) }
        val overrides = descriptionRepo.overrides.first()

        val offered = admissions?.filterOffers(identity, pool.map { it.definition })?.mapTo(hashSetOf()) { it.name }
        val eligiblePool = pool.filter { offered == null || it.definition.name in offered }
        val hits = if (query.startsWith(SELECT_PREFIX, ignoreCase = true)) {
            val wanted = query.substring(SELECT_PREFIX.length)
                .split(',', ' ', '，')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .toSet()
            eligiblePool
                .filter { it.definition.name.lowercase() in wanted }
                .map { Scored(it, 100) }
                .take(limit)
        } else {
            eligiblePool
                .asSequence()
                .map { tool -> Scored(tool, score(tool, query, overrides[tool.definition.name])) }
                .filter { it.score > 0 }
                .sortedByDescending { it.score }
                .take(limit)
                .toList()
        }

        if (hits.isEmpty()) {
            return ToolResultContent(
                "没有匹配「$query」的工具。可换关键词。",
            )
        }
        // 激活制：命中件记入会话激活集，下一轮起被正式声明进 tools 数组；无会话身份（直调/测试）只回结果不记激活。
        val sid = (call.toolScopeId ?: call.sessionId).takeIf { it.isNotBlank() }
        if (sid != null) {
            revealRegistry.reveal(sid, hits.map { it.tool.definition.name })
            MineLog.w("ToolReveal", "搜索命中 → 写入激活集 sid=$sid names=${hits.map { it.tool.definition.name }}")
        } else {
            MineLog.w("ToolReveal", "⚠ 搜索命中但无会话身份——激活未写入（直调/测试路径，非生成链断点）")
        }
        val text = hits.joinToString("\n\n") { (tool, _) ->
            val def = tool.definition
            val desc = (overrides[def.name] ?: def.description).lineSequence().firstOrNull()?.take(200).orEmpty()
            buildString {
                append("· ${def.name}（组：${def.group}）\n")
                append("  $desc\n")
                append("  已加入本会话可用工具列表，下一步即可发起调用（参数以其工具定义为准）。")
            }
        }
        return ToolResultContent("搜索「$query」命中 ${hits.size} 件：\n\n$text")
    }

    // 五档打分：name 精确 100 / name 包含 80 / 组名包含 60 / 空白分词命中每词 10 封顶 40 / 中文双字 n-gram 命中每组 12 封顶 36。
    private fun score(tool: Tool, query: String, descOverride: String?): Int {
        val name = tool.definition.name
        val group = tool.definition.group
        val desc = descOverride ?: tool.definition.description
        val q = query.lowercase()
        var score = 0
        when {
            name.equals(query, ignoreCase = true) -> score = 100
            name.contains(q, ignoreCase = true) -> score = 80
            group.contains(q, ignoreCase = true) -> score += 60
        }
        if (score < 80) {
            val tokens = query.split(Regex("[\\s,，、/]+")).filter { it.isNotBlank() }
            val hitCount = tokens.count { token ->
                desc.contains(token, ignoreCase = true) ||
                    name.contains(token, ignoreCase = true) ||
                    group.contains(token, ignoreCase = true)
            }
            score += (hitCount * 10).coerceAtMost(40)
            if (hitCount == 0) {
                val bigrams = cjkBigrams(query)
                if (bigrams.isNotEmpty()) {
                    val bigramHits = bigrams.count { bg -> desc.contains(bg) }
                    score += (bigramHits * 12).coerceAtMost(36)
                }
            }
        }
        return score
    }

    private fun cjkBigrams(text: String): List<String> {
        val out = LinkedHashSet<String>()
        var i = 0
        while (i + 1 < text.length) {
            val a = text[i]
            val b = text[i + 1]
            if (isCjk(a) && isCjk(b)) {
                out += "$a$b"
            }
            i++
        }
        return out.toList()
    }

    private fun isCjk(c: Char): Boolean = c in '\u4E00'..'\u9FFF'

    private data class Scored(val tool: Tool, val score: Int)

    private companion object {
        const val SELECT_PREFIX = "select:"
        const val DEFAULT_LIMIT = 5
        const val MAX_LIMIT = 10
    }
}
