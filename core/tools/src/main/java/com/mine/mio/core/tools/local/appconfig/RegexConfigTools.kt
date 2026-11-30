package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// appconfig·正则五件：list / get / upsert / delete / group。
// 写口 = RegexRepository.upsert/delete + RegexGroupRepository（与 UI 正则页同一个函数）。
// 四级全开放（全局 / 组内 / 助手私有 / 预设内置）——UI 也没有层级限制，工具同口径。
fun regexConfigTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        RegexListTool(deps),
        RegexGetTool(deps),
        RegexUpsertTool(deps),
        RegexDeleteTool(deps),
        RegexGroupTool(deps),
    )

class RegexListTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "regex_list",
        description = "列正则脚本。scope：global（全局库，含组内）/ assistant（某助手私有）/ preset（某预设内置）/ group（某正则组）。" +
            "给 owner_id = 助手 id / 预设 id / 组 id。省略 scope = 只列全局。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("scope", buildJsonObject { put("type", "string"); put("description", "global | assistant | preset | group（缺省 global）") })
                    put("owner_id", buildJsonObject { put("type", "string"); put("description", "scope=assistant/preset/group 时的归属 id") })
                    put("assistant_id", buildJsonObject { put("type", "string"); put("description", "省略 owner_id 时按当前会话助手取私有正则") })
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val scope = (arguments.strOrNull("scope") ?: "global").lowercase()
        val owner = arguments.strOrNull("owner_id")
            ?: arguments.strOrNull("assistant_id")
            ?: deps.assistantIdOf(call.sessionId)
        val scripts = when (scope) {
            "global" -> deps.regexes.globalScripts.first()
            "assistant" -> {
                if (owner.isBlank()) return ToolResultContent("❌ 需要助手 id（owner_id）。", isError = true)
                deps.regexes.observeByOwner(owner).first()
            }
            "preset" -> {
                if (owner.isBlank()) return ToolResultContent("❌ 需要预设 id（owner_id）。", isError = true)
                deps.regexes.observeByPreset(owner).first()
            }
            "group" -> {
                if (owner.isBlank()) return ToolResultContent("❌ 需要正则组 id（owner_id）。", isError = true)
                deps.regexes.observeByGroup(owner).first()
            }
            else -> return ToolResultContent("❌ scope 非法：$scope（global|assistant|preset|group）。", isError = true)
        }
        if (scripts.isEmpty()) return ToolResultContent("该范围下没有正则脚本。")
        return ToolResultContent("正则 ${scripts.size} 条（scope=$scope）：\n" + scripts.joinToString("\n") { s ->
            "· ${s.id}｜${s.name}｜${if (s.disabled) "停用" else "启用"}｜placement=${s.placement.joinToString(",") { it.name }.ifBlank { "-" }}" +
                "｜find=${s.findRegex.take(60)}｜replace ${s.replaceString.length} 字"
        })
    }
}

class RegexGetTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "regex_get",
        description = "读一条正则脚本的完整字段（查找式/替换串/生效位置/各项开关/深度范围）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject { put("script_id", buildJsonObject { put("type", "string"); put("description", "脚本 id") }) },
            )
            put("required", buildJsonArray { add("script_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("script_id") ?: return ToolResultContent("❌ 缺少 script_id。", isError = true)
        val s = deps.regexes.getById(id) ?: return ToolResultContent("❌ 脚本不存在（$id）。", isError = true)
        return ToolResultContent(renderRegex(s))
    }
}

class RegexUpsertTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "regex_upsert",
        description = "新建或修改正则脚本（给 script_id 且存在 = 改，省略 = 新建）。只改你给的键。" +
            "归属：owner_assistant_id = 助手私有；preset_id = 预设内置；都不给 = 全局（可带 group_id 归组）。" +
            "placement 取值：USER_INPUT / AI_OUTPUT / SLASH / WORLD_INFO / REASONING。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("script_id", buildJsonObject { put("type", "string"); put("description", "脚本 id；省略 = 新建") })
                    put("name", buildJsonObject { put("type", "string"); put("description", "脚本名") })
                    put("find_regex", buildJsonObject { put("type", "string"); put("description", "查找式（裸 pattern 或 /pattern/flags）") })
                    put("replace_string", buildJsonObject { put("type", "string"); put("description", "替换串（支持 \$1 / \$<name> / {{match}}）") })
                    put("trim_strings", buildJsonObject { put("type", "array"); put("description", "裁剪串数组"); put("items", buildJsonObject { put("type", "string") }) })
                    put("placement", buildJsonObject { put("type", "array"); put("description", "生效位置数组"); put("items", buildJsonObject { put("type", "string") }) })
                    put("disabled", buildJsonObject { put("type", "boolean"); put("description", "是否停用") })
                    put("markdown_only", buildJsonObject { put("type", "boolean"); put("description", "仅显示面生效") })
                    put("prompt_only", buildJsonObject { put("type", "boolean"); put("description", "仅提示词面生效") })
                    put("substitute_regex", buildJsonObject { put("type", "boolean"); put("description", "兼容字段，仅保存；当前不改变替换行为") })
                    put("run_on_edit", buildJsonObject { put("type", "boolean"); put("description", "编辑消息时也跑") })
                    put("min_depth", buildJsonObject { put("type", "integer"); put("description", "深度下限") })
                    put("max_depth", buildJsonObject { put("type", "integer"); put("description", "深度上限") })
                    put("owner_assistant_id", buildJsonObject { put("type", "string"); put("description", "归属助手 id（助手私有）") })
                    put("preset_id", buildJsonObject { put("type", "string"); put("description", "归属预设 id（预设内置）") })
                    put("group_id", buildJsonObject { put("type", "string"); put("description", "全局正则组 id") })
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("script_id")
        val old = id?.let { deps.regexes.getById(it) }
        if (id != null && old == null) return ToolResultContent("❌ 脚本不存在（$id）；要新建请省略 script_id。", isError = true)
        val owner = arguments.strOrNull("owner_assistant_id") ?: old?.ownerAssistantId
        val presetId = arguments.strOrNull("preset_id") ?: old?.presetId
        val groupId = arguments.strOrNull("group_id") ?: old?.groupId
        if (presetId != null && (owner != null || groupId != null)) {
            return ToolResultContent("❌ 预设内置正则不能同时归属于助手或正则组。", isError = true)
        }
        val placements = arguments.listOrNull("placement")?.map { raw ->
            RegexPlacement.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return ToolResultContent("❌ placement 非法：$raw（USER_INPUT/AI_OUTPUT/SLASH/WORLD_INFO/REASONING）。", isError = true)
        }
        val findRegex = arguments.strOrNull("find_regex") ?: old?.findRegex
        if (findRegex.isNullOrBlank()) return ToolResultContent("❌ 缺少 find_regex。", isError = true)
        val script = RegexScript(
            id = old?.id ?: UUID.randomUUID().toString(),
            name = arguments.strOrNull("name") ?: old?.name ?: "未命名脚本",
            ownerAssistantId = owner,
            presetId = presetId,
            groupId = if (owner == null && presetId == null) groupId else null,
            // scope 由归属派生（与 UI 新建口径一致）：助手私有 = SCOPED，预设内置 = PRESET，其余 GLOBAL
            scope = when {
                owner != null -> RegexScope.SCOPED
                presetId != null -> RegexScope.PRESET
                else -> RegexScope.GLOBAL
            },
            findRegex = findRegex,
            replaceString = arguments.strOrNull("replace_string") ?: old?.replaceString.orEmpty(),
            trimStrings = arguments.listOrNull("trim_strings") ?: old?.trimStrings.orEmpty(),
            placement = placements ?: old?.placement.orEmpty(),
            disabled = arguments.boolOrNull("disabled") ?: old?.disabled ?: false,
            markdownOnly = arguments.boolOrNull("markdown_only") ?: old?.markdownOnly ?: false,
            promptOnly = arguments.boolOrNull("prompt_only") ?: old?.promptOnly ?: false,
            substituteRegex = arguments.boolOrNull("substitute_regex") ?: old?.substituteRegex ?: false,
            runOnEdit = arguments.boolOrNull("run_on_edit") ?: old?.runOnEdit ?: true,
            minDepth = arguments.intOrNull("min_depth") ?: old?.minDepth,
            maxDepth = arguments.intOrNull("max_depth") ?: old?.maxDepth,
        )
        return runSuspendCatching { deps.regexes.upsert(script) }.fold(
            onSuccess = {
                ToolResultContent(
                    "✅ 已${if (old == null) "新建" else "更新"}正则 ${script.id}（${script.name}，scope=${script.scope}）。" +
                        "下一个请求起生效（显示面脚本对已渲染消息另按快照规则处理）。",
                )
            },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

class RegexDeleteTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "regex_delete",
        description = "删除一条正则脚本（所有归属均允许，与 UI 一致）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject { put("script_id", buildJsonObject { put("type", "string"); put("description", "脚本 id") }) },
            )
            put("required", buildJsonArray { add("script_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("script_id") ?: return ToolResultContent("❌ 缺少 script_id。", isError = true)
        return runSuspendCatching { deps.regexes.delete(id) }.fold(
            onSuccess = { ToolResultContent("✅ 已删除正则 $id（引用它的助手会自动解绑）。") },
            onFailure = { ToolResultContent("❌ 无法删除：${it.message}", isError = true) },
        )
    }
}

class RegexGroupTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "regex_group",
        description = "管理正则组。list 列出全局组；create 新建全局组；rename 修改指定组名；delete 删除指定组及组内脚本。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("op", buildJsonObject { put("type", "string"); put("description", "list | create | rename | delete") })
                    put("group_id", buildJsonObject { put("type", "string"); put("description", "组 id（rename/delete 必填）") })
                    put("name", buildJsonObject { put("type", "string"); put("description", "组名（create/rename）") })
                },
            )
            put("required", buildJsonArray { add("op") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val op = (arguments.strOrNull("op") ?: "list").lowercase()
        return when (op) {
            "list" -> {
                val groups = deps.regexGroups.groupsWithCount.first().filter { it.ownerAssistantId == null }
                if (groups.isEmpty()) ToolResultContent("当前没有全局正则组。")
                else ToolResultContent("全局正则组 ${groups.size} 个：\n" + groups.joinToString("\n") { "· ${it.id}｜${it.name}｜${it.scriptCount} 条" })
            }
            "create" -> {
                val name = arguments.strOrNull("name") ?: return ToolResultContent("❌ create 需要 name。", isError = true)
                runSuspendCatching { deps.regexGroups.create(name) }.fold(
                    onSuccess = { ToolResultContent("✅ 已创建全局正则组 $it（$name）。") },
                    onFailure = { ToolResultContent("❌ 创建失败：${it.message}", isError = true) },
                )
            }
            "rename" -> {
                val gid = arguments.strOrNull("group_id") ?: return ToolResultContent("❌ rename 需要 group_id。", isError = true)
                val name = arguments.strOrNull("name") ?: return ToolResultContent("❌ rename 需要 name。", isError = true)
                runSuspendCatching { deps.regexGroups.rename(gid, name) }.fold(
                    onSuccess = { ToolResultContent("✅ 已重命名组 $gid → $name。") },
                    onFailure = { ToolResultContent("❌ 重命名失败：${it.message}", isError = true) },
                )
            }
            "delete" -> {
                val gid = arguments.strOrNull("group_id") ?: return ToolResultContent("❌ delete 需要 group_id。", isError = true)
                runSuspendCatching { deps.regexGroups.delete(gid) }.fold(
                    onSuccess = { ToolResultContent("✅ 已删除组 $gid（组内脚本一并删除）。") },
                    onFailure = { ToolResultContent("❌ 删除失败：${it.message}", isError = true) },
                )
            }
            else -> ToolResultContent("❌ 未知 op：$op（list|create|rename|delete）。", isError = true)
        }
    }
}

// ---- 渲染 ----
private fun renderRegex(s: RegexScript): String = buildString {
    appendLine("正则 ${s.id}｜${s.name}")
    appendLine("· 归属：scope=${s.scope} owner=${s.ownerAssistantId ?: "-"} preset=${s.presetId ?: "-"} group=${s.groupId ?: "-"}")
    appendLine("· find_regex: ${s.findRegex}")
    appendLine("· replace_string: ${s.replaceString.ifBlank { "（空）" }}")
    appendLine("· trim_strings: ${s.trimStrings.ifEmpty { listOf("-") }.joinToString(" | ")}")
    appendLine("· placement: ${s.placement.joinToString(",") { it.name }.ifBlank { "（空）" }}")
    appendLine("· disabled=${s.disabled} markdown_only=${s.markdownOnly} prompt_only=${s.promptOnly} substitute_regex=${s.substituteRegex} run_on_edit=${s.runOnEdit}")
    appendLine("· min_depth=${s.minDepth ?: "-"} max_depth=${s.maxDepth ?: "-"}")
}
