package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_NAME
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.poolTools
import com.mine.minechat.core.domain.tool.residentTools
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `search_tools`（#67 工具按需暴露·揭示通道）：搜**池子**（全局准入——本地组开关 ∩ enabled server），
 * 排除常驻（已在上下文里，搜到是浪费），返回 name/组/描述/参数 schema ⇒ 模型**直接调用**，不做激活制。
 *
 * - 与请求组装同源同判（resolveTurn 与本工具都走 `poolTools` + `residentTools`）——拨开关下一步生效。
 * - 描述读用户覆盖（[ToolDescriptionRepository]），与常驻工具进请求体时看到的描述一致。
 * - 排序四档（方案 D5，不上 BM25——几十件量级）：name 精确 > name 包含 > 组名 > 描述分词。
 *
 * 构造收 [catalog] 懒引用：`ToolCatalogImpl` 的构造参数包含本工具（装配自引用），Koin `lazy { get() }` 破环。
 */
class SearchToolsTool(
    private val catalog: Lazy<ToolCatalog>,
    private val settings: ToolSettingsRepository,
    private val mcpServerRepo: McpServerRepository,
    private val descriptionRepo: ToolDescriptionRepository,
) : Tool {

    override val definition: ToolDefinition = ToolDefinition(
        name = SEARCH_TOOL_NAME,
        description = "搜索当前可用的隐藏工具。当现有工具无法完成任务时，先用本工具按关键词搜索" +
            "（如「记忆」「定时」「萌娘」「webhook」「服务器」），从结果中挑选合适的工具，" +
            "按其名称与参数 schema 直接发起工具调用。结果已排除当前上下文里已有的工具。",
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
            put("required", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive("query")) })
        },
        source = ToolSource.LOCAL,
        group = SEARCH_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent {
        val query = (arguments["query"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (query.isEmpty()) {
            return ToolResultContent("❌ 缺少搜索关键词（参数 query）", isError = true)
        }
        val limit = ((arguments["limit"] as? JsonPrimitive)?.content?.toIntOrNull() ?: DEFAULT_LIMIT)
            .coerceIn(1, MAX_LIMIT)

        val pooledGroups = settings.pooledLocalGroups.first()
        val serverIds = mcpServerRepo.servers.first().filter { it.enabled }.map { it.id }
        val pool = catalog.value.poolTools(pooledGroups, serverIds)
        val residentNames = residentTools(pool, settings.residentToolNames.first())
            .map { it.definition.name }
            .toSet()
        val overrides = descriptionRepo.overrides.first()

        val hits = pool
            .asSequence()
            .filter { it.definition.name !in residentNames } // 常驻已在上下文里，不再揭示
            .map { tool -> Scored(tool, score(tool, query)) }
            .filter { it.score > 0 }
            .sortedByDescending { it.score }
            .take(limit)
            .toList()

        if (hits.isEmpty()) {
            return ToolResultContent(
                "没有匹配「$query」的工具。可换个关键词（试试工具能力或用途的描述），或确认该工具组已在 设置 → 工具集合 中入池。",
            )
        }
        val text = hits.joinToString("\n\n") { (tool, _) ->
            val def = tool.definition
            val desc = (overrides[def.name] ?: def.description).lineSequence().firstOrNull()?.take(200).orEmpty()
            buildString {
                append("· ${def.name}（组：${def.group}）\n")
                append("  $desc\n")
                append("  参数 schema：${def.inputSchema}\n")
                append("  可直接调用：以上述名称与 schema 发起工具调用。")
            }
        }
        return ToolResultContent("搜索「$query」命中 ${hits.size} 件：\n\n$text")
    }

    /** 四档打分：name 精确 100 / name 包含 80 / 组名包含 60 / 描述分词命中每词 10 封顶 40。 */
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
            // 描述分词：按空白切词，每命中 +10，封顶 40（中文描述无空格 ⇒ 整串 contains 一词计）
            val tokens = query.split(Regex("\\s+")).filter { it.isNotBlank() }
            val hits = tokens.count { token -> desc.contains(token, ignoreCase = true) }
            score += (hits * 10).coerceAtMost(40)
        }
        return score
    }

    private data class Scored(val tool: Tool, val score: Int)

    private companion object {
        const val DEFAULT_LIMIT = 5
        const val MAX_LIMIT = 10
    }
}
