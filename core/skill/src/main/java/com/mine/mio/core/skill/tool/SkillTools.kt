package com.mine.mio.core.skill.tool

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.tool.SKILL_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolOfferPolicy
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.modelVisibleTool
import com.mine.mio.core.domain.tool.poolTools
import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.skill.SkillFrontmatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 技能工具两件套（工具补全 M6 D8）：skill_list = 编目（name + description 分流表）；
// skill(name) = 命中后加载 SKILL.md 全文回传（显式注入，零隐式管线）。
// 附属文件不走本工具：skills/<name>/ 经 workenv 文件工具直读直写（skills 第三根），脚本经 workenv_shell 执行。
class SkillListTool(private val repo: SkillRepository, private val projectSkills: WorkspaceSkillSource? = null) : Tool {

    override val definition = ToolDefinition(
        name = "skill_list",
        description = "分页列出可用技能的名称和描述，每页 12 项。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("offset", buildJsonObject { put("type", "integer"); put("minimum", 0); put("description", "跳过的技能数量，默认 0") })
            })
            put("required", buildJsonArray { })
        },
        source = ToolSource.LOCAL,
        group = SKILL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val project = call.workspace?.let { projectSkills?.list(it) }.orEmpty()
        val lines = runCatching { SkillCatalogBuilder.lines(repo, project) }.getOrElse { e ->
            if (e is CancellationException) throw e
            return ToolResultContent("❌ 技能目录扫描失败：${e.message ?: e.javaClass.simpleName}", isError = true)
        }
        if (lines.isEmpty()) {
            return ToolResultContent("当前没有可用的技能（没有含 SKILL.md 的技能目录）。")
        }
        val offset = (arguments["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, lines.size)
        val page = lines.drop(offset).take(12)
        val next = offset + page.size
        val suffix = if (next < lines.size) "\n可用 offset=$next 继续查看。" else ""
        return ToolResultContent("可用技能共 ${lines.size} 个，本页 ${page.size} 个：\n${page.joinToString("\n")}$suffix")
    }
}

class SkillTool(
    private val repo: SkillRepository,
    private val projectSkills: WorkspaceSkillSource? = null,
    private val catalog: Lazy<ToolCatalog>? = null,
    private val mcpServerRepo: McpServerRepository? = null,
    private val revealRegistry: ToolRevealRegistry? = null,
    private val admissions: ToolOfferPolicy? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = "skill",
        description = "按名称或完整标识加载技能指令正文（SKILL.md）。" +
            "附属资料按返回的位置或技能指引读取。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "name",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "技能名称，或带来源的完整标识：project:<相对路径>、global:<名称>、plugin:<插件id>/<名称>")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("name") })
        },
        source = ToolSource.LOCAL,
        group = SKILL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
        executionMode = com.mine.mio.core.model.ToolExecutionMode.EXCLUSIVE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val name = arguments["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) return ToolResultContent("❌ 缺少参数 name。", isError = true)
        val run = call.workspace
        if (run != null && !name.startsWith("global:") && !name.startsWith("plugin:")) {
            val candidates = projectSkills?.list(run).orEmpty().filter { it.id == name || it.name == name }
            val first = candidates.firstOrNull()
            if (first != null) {
                val depth = first.scope.count { it == '/' } + if (first.scope.isEmpty()) 0 else 1
                val conflicting = candidates.takeWhile {
                    it.scope.count { ch -> ch == '/' } + (if (it.scope.isEmpty()) 0 else 1) == depth
                }.any { it.scope != first.scope }
                if (conflicting) return ToolResultContent("同名技能适用于不同目录，请指定：${candidates.joinToString { it.id }}", isError = true)
                val file = run.files.read(first.manifest, 64 * 1024)
                if (file == null || !run.files.isCurrent()) return ToolResultContent("项目技能已失效。", isError = true)
                val location = run.virtualPath(first.id.removePrefix("project:"))
                val note = revealAllowedTools(file.content, call)
                return ToolResultContent(
                    "$PROJECT_SKILL_RESULT_PREFIX${first.id}\n\n${file.content}\n\n" +
                        "附属文件：$location/ · Shell 路径：/$location/$note",
                )
            }
        }
        if (name.startsWith("project:")) return ToolResultContent("项目技能不可用：$name", isError = true)
        if (!name.startsWith("plugin:")) {
            val globalName = name.removePrefix("global:")
            val text = runCatching { repo.readText(globalName, SkillFrontmatter.FILE_NAME) }.getOrElse { e ->
                if (e is CancellationException) throw e
                return ToolResultContent("❌ 技能加载失败：${e.message ?: e.javaClass.simpleName}", isError = true)
            }
            if (text != null) {
                val note = revealAllowedTools(text, call)
                return ToolResultContent(
                    "已加载技能「$name」的指令全文：\n\n$text\n\n" +
                        "附属文件：skills/$globalName/$note",
                )
            }
            if (name.startsWith("global:")) {
                return ToolResultContent("❌ 未找到可加载的全局技能「$name」。", isError = true)
            }
        }
        val bundledMatches = runCatching { repo.listBundled() }.getOrElse { e ->
            if (e is CancellationException) throw e
            emptyList()
        }.filter { it.id == name || it.name == name }
        if (bundledMatches.size > 1) {
            return ToolResultContent("同名随包技能来自多个插件，请指定：${bundledMatches.joinToString { it.id }}", isError = true)
        }
        val hit = bundledMatches.firstOrNull()
        if (hit != null) {
            val text = runCatching { repo.readBundled(hit.id) }.getOrElse { e ->
                if (e is CancellationException) throw e
                return ToolResultContent("❌ 随包技能加载失败：${e.message ?: e.javaClass.simpleName}", isError = true)
            }
            if (text != null) {
                val note = revealAllowedTools(text, call)
                return ToolResultContent("已加载技能「${hit.name}」（来源：${hit.sourceLabel}）：\n\n$text$note")
            }
        }
        return ToolResultContent("❌ 未找到可加载的技能「$name」。", isError = true)
    }

    // 按 SKILL.md 的 allowed-tools 揭示本会话匹配且合法的 Mio 工具（绝不绕过可见性、禁用状态或既有审批闸）
    private suspend fun revealAllowedTools(skillText: String, call: ToolCallContext): String {
        val declared = SkillFrontmatter.parse(skillText)?.allowedTools.orEmpty()
        if (declared.isEmpty()) return ""
        val wantedLower = declared.map { SkillFrontmatter.toolNameOf(it).lowercase() }.filter { it.isNotEmpty() }.toSet()
        val revealed = resolveAndReveal(wantedLower, call)
        return if (revealed.isNotEmpty()) {
            "\n\n声明允许工具：${declared.joinToString(", ")}（已为本会话揭示：${revealed.joinToString(", ")}；仍遵守既有审批与权限规则）"
        } else {
            "\n\n声明允许工具：${declared.joinToString(", ")}（供参考，以本会话实际可用工具与审批规则为准）"
        }
    }

    private suspend fun resolveAndReveal(wantedLower: Set<String>, call: ToolCallContext): List<String> {
        val cat = catalog?.value ?: return emptyList()
        val registry = revealRegistry ?: return emptyList()
        val sid = (call.toolScopeId ?: call.sessionId).takeIf { it.isNotBlank() } ?: return emptyList()
        val identity = TurnIdentity(call.sessionId, runSource = call.runSource, context = call.context)
        val basePool = cat.all().filter { modelVisibleTool(it.definition, identity) }
        val baseMatches = basePool.filter { it.definition.name.lowercase() in wantedLower }
        val missing = wantedLower - baseMatches.mapTo(hashSetOf()) { it.definition.name.lowercase() }
        val pool = if (missing.isNotEmpty() && mcpServerRepo != null) {
            val serverIds = mcpServerRepo.servers.first().filter { it.enabled }.map { it.id }
            if (serverIds.isNotEmpty()) {
                cat.poolTools(serverIds).filter { modelVisibleTool(it.definition, identity) }
            } else {
                basePool
            }
        } else {
            basePool
        }
        val candidates = pool.filter { it.definition.name.lowercase() in wantedLower }
        if (candidates.isEmpty()) return emptyList()
        val offered = admissions?.filterOffers(identity, candidates.map { it.definition })?.mapTo(hashSetOf()) { it.name }
        val eligible = candidates.map { it.definition.name }.filter { offered == null || it in offered }.distinct()
        if (eligible.isNotEmpty()) registry.reveal(sid, eligible)
        return eligible
    }
}

// 聚合口（app ToolCatalog 唯一装配点）
fun skillTools(
    repo: SkillRepository,
    project: WorkspaceSkillSource? = null,
    catalog: Lazy<ToolCatalog>? = null,
    mcpServerRepo: McpServerRepository? = null,
    revealRegistry: ToolRevealRegistry? = null,
    admissions: ToolOfferPolicy? = null,
): List<Tool> = listOf(
    SkillListTool(repo, project),
    SkillTool(repo, project, catalog, mcpServerRepo, revealRegistry, admissions),
)
