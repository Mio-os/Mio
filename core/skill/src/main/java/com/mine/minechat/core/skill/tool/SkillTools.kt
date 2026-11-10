package com.mine.minechat.core.skill.tool

import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.domain.tool.SKILL_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.skill.SkillFrontmatter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException

// 技能工具两件套（工具补全 M6 D8）：skill_list = 编目（name + description 分流表）；
// skill(name) = 命中后加载 SKILL.md 全文回传（显式注入，零隐式管线）。
// 附属文件不走本工具：skills/<name>/ 经 workenv 文件工具直读直写（skills 第三根），脚本经 workenv_shell 执行。
class SkillListTool(private val repo: SkillRepository) : Tool {

    override val definition = ToolDefinition(
        name = "skill_list",
        description = "列出可用的全部技能（名字 + 一句话描述）。先看这里判断有没有现成技能可用，" +
            "再用 skill 工具按名字加载正文。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
            put("required", buildJsonArray { })
        },
        source = ToolSource.LOCAL,
        group = SKILL_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val result = runCatching { repo.list() }.getOrElse { e ->
            if (e is CancellationException) throw e
            return ToolResultContent("❌ 技能目录扫描失败：${e.message ?: e.javaClass.simpleName}", isError = true)
        }
        // 只列可加载的（SKILL.md 在场）；缺 SKILL.md 的技能目录不进编目
        val loadable = result.summaries.filter { it.hasSkillMd }
        if (loadable.isEmpty()) {
            return ToolResultContent("当前没有可用的技能（没有含 SKILL.md 的技能目录）。")
        }
        val lines = loadable.joinToString("\n") {
            "· ${SkillFrontmatter.catalogLine(it.name, it.description)}"
        }
        return ToolResultContent("可用技能 ${loadable.size} 个：\n$lines")
    }
}

class SkillTool(private val repo: SkillRepository) : Tool {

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
        val text = runCatching { repo.readText(name, SkillFrontmatter.FILE_NAME) }.getOrElse { e ->
            if (e is CancellationException) throw e
            return ToolResultContent("❌ 技能加载失败：${e.message ?: e.javaClass.simpleName}", isError = true)
        }
        if (text == null) {
            return ToolResultContent("❌ 没有叫「$name」的技能（或缺 SKILL.md）。先用 skill_list 查看可用技能。", isError = true)
        }
        return ToolResultContent(
            "已加载技能「$name」的指令全文：\n\n$text\n\n" +
                "（附属资料在 skills/$name/ 下可用 workenv 文件工具读取；脚本可用 workenv_shell 运行）",
        )
    }
}

// 聚合口（app ToolCatalog 唯一装配点）
fun skillTools(repo: SkillRepository): List<Tool> = listOf(SkillListTool(repo), SkillTool(repo))
