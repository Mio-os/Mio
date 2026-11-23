package com.mine.mio.core.skill.tool

import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.tool.SKILL_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.skill.SkillFrontmatter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException

// 技能工具两件套（工具补全 M6 D8）：skill_list = 编目（name + description 分流表）；
// skill(name) = 命中后加载 SKILL.md 全文回传（显式注入，零隐式管线）。
// 附属文件不走本工具：skills/<name>/ 经 workenv 文件工具直读直写（skills 第三根），脚本经 workenv_shell 执行。
class SkillListTool(private val repo: SkillRepository, private val projectSkills: WorkspaceSkillSource? = null) : Tool {

    override val definition = ToolDefinition(
        name = "skill_list",
        description = "列出可用的全部技能（名字 + 一句话描述）。先看这里判断有没有现成技能可用，" +
            "再用 skill 工具按名字加载正文。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("offset", buildJsonObject { put("type", "integer"); put("minimum", 0) })
            })
            put("required", buildJsonArray { })
        },
        source = ToolSource.LOCAL,
        group = SKILL_TOOL_ID,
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
        return ToolResultContent("可用技能 ${lines.size} 个：\n${page.joinToString("\n")}$suffix")
    }
}

class SkillTool(private val repo: SkillRepository, private val projectSkills: WorkspaceSkillSource? = null) : Tool {

    override val definition = ToolDefinition(
        name = "skill",
        description = "加载一个技能的完整指令正文（SKILL.md 全文），加载后按其中的指引用自己的能力干活。" +
            "名字来自 skill_list；技能的附属资料（references/ 等）可用 workenv 文件工具在 skills/<名字>/ 下读取，" +
            "可执行脚本用 workenv_shell 运行。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "name",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "技能名（skill_list 里的名字）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("name") })
        },
        source = ToolSource.LOCAL,
        group = SKILL_TOOL_ID,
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
                return ToolResultContent(
                    "$PROJECT_SKILL_RESULT_PREFIX${first.id}\n\n${file.content}\n\n" +
                        "附属文件：$location/ · Shell 路径：/$location/",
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
                return ToolResultContent(
                    "已加载技能「$name」的指令全文：\n\n$text\n\n" +
                        "（附属资料在 skills/$globalName/ 下可用 workenv 文件工具读取；脚本可用 workenv_shell 运行）",
                )
            }
            if (name.startsWith("global:")) {
                return ToolResultContent("❌ 没有叫「$name」的全局技能（或缺 SKILL.md）。先用 skill_list 查看可用技能。", isError = true)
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
                return ToolResultContent("已加载技能「${hit.name}」（来源：${hit.sourceLabel}）：\n\n$text")
            }
        }
        return ToolResultContent("❌ 没有叫「$name」的技能（或缺 SKILL.md）。先用 skill_list 查看可用技能。", isError = true)
    }
}

// 聚合口（app ToolCatalog 唯一装配点）
fun skillTools(repo: SkillRepository, project: WorkspaceSkillSource? = null): List<Tool> =
    listOf(SkillListTool(repo, project), SkillTool(repo, project))
