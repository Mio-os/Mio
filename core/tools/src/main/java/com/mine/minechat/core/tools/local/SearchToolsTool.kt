package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_NAME
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.domain.tool.poolTools
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.log.MineLog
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
    private val admissions: com.mine.minechat.core.domain.tool.ToolOfferPolicy? = null,
) : Tool {

    override val definition: ToolDefinition = ToolDefinition(
        name = SEARCH_TOOL_NAME,
        description = "搜索当前可用的隐藏工具。当现有工具无法完成任务时，先用本工具按关键词搜索" +
            "（如「记忆」「定时」「萌娘」「webhook」），命中的工具会自动加入本会话可用工具列表，" +
            "下一步即可发起调用。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put(
                    "query",
                    buildJsonObject {
                        put("type", "string")
                        put("description", "搜索关键词：工具名、能力、用途皆可（中英文均可）")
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
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent {
        val query = (arguments["query"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (query.isEmpty()) {
            return ToolResultContent("❌ 缺少搜索关键词（参数 query）", isError = true)
        }
        val limit = ((arguments["limit"] as? JsonPrimitive)?.content?.toIntOrNull() ?: DEFAULT_LIMIT)
            .coerceIn(1, MAX_LIMIT)

        val serverIds = mcpServerRepo.servers.first().filter { it.enabled }.map { it.id }
        val identity = com.mine.minechat.core.domain.tool.TurnIdentity(call.sessionId, runSource = call.runSource, context = call.context)
        val pool = catalog.value.poolTools(serverIds).filter { com.mine.minechat.core.domain.tool.modelVisibleTool(it.definition, identity) }
        val overrides = descriptionRepo.overrides.first()

        val offered = admissions?.filterOffers(identity, pool.map { it.definition })?.mapTo(hashSetOf()) { it.name }
        val hits = pool
            .asSequence()
            .filter { offered == null || it.definition.name in offered }
            .map { tool -> Scored(tool, score(tool, query)) }
            .filter { it.score > 0 }
            .sortedByDescending { it.score }
            .take(limit)
            .toList()

        if (hits.isEmpty()) {
            return ToolResultContent(
                "没有匹配「$query」的工具。可换个关键词（试试工具能力或用途的描述），" +
                    "或确认 MCP 服务器已在 设置 → 工具集合 → MCP 中启用。",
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

    // 四档打分：name 精确 100 / name 包含 80 / 组名包含 60 / 描述分词命中每词 10 封顶 40。
    private fun score(tool: Tool, query: String): Int {
        val name = tool.definition.name
        val group = tool.definition.group
        val desc = tool.definition.description
        val q = query.lowercase()
        var score = 0
        when {
            name.equals(query, ignoreCase = true) -> score = 100
            name.contains(q, ignoreCase = true) -> score = 80
            group.contains(q, ignoreCase = true) -> score += 60
        }
        if (score < 80) {
            // 描述分词：按空白切词，每命中 +10 封顶 40
            val tokens = query.split(Regex("\\s+")).filter { it.isNotBlank() }
            val hitCount = tokens.count { token -> desc.contains(token, ignoreCase = true) }
            score += (hitCount * 10).coerceAtMost(40)
        }
        return score
    }

    private data class Scored(val tool: Tool, val score: Int)

    private companion object {
        const val DEFAULT_LIMIT = 5
        const val MAX_LIMIT = 10
    }
}
