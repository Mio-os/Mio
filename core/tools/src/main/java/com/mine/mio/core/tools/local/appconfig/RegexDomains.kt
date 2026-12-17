package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.prompt.regex.RegexEngine
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.ToolResultContent
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

private val REGEX_META_KEYS = setOf("domain", "id", "parent_id", "fields", "script_id", "group_id")

/** 显示正则脚本域：纯展示换肤，绝不修改发给模型的提示词。 */
internal class RegexDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "regex"
    override val label = "显示正则脚本"
    override val summary = "管理气泡显示正则脚本（仅影响展示渲染，不改发给模型的提示词）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "脚本名"),
        FieldSpec("find_regex", "string", "查找式（裸 pattern 或 /pattern/flags）", requiredOnCreate = true),
        FieldSpec("replace_string", "string", "替换串（支持 \$1 / \$<name> / {{match}}）"),
        FieldSpec("trim_strings", "string[]", "裁剪串数组（[] = 清空）"),
        FieldSpec("placement", "string[]", "生效显示位置数组", enumValues = RegexPlacement.entries.map { it.name }),
        FieldSpec("disabled", "boolean", "是否停用"),
        FieldSpec("min_depth", "integer|null", "显示深度下限（null 清除）"),
        FieldSpec("max_depth", "integer|null", "显示深度上限（null 清除）"),
        FieldSpec("owner_assistant_id", "string", "归属助手 id（助手私有脚本；非空时 scope 派生为 SCOPED）", refDomain = "assistant"),
        FieldSpec("group_id", "string", "全局正则组 id（全局脚本归组）", refDomain = "regex_group"),
    )
    override val notes = listOf(
        "config_get 省略 id 时按 scope（global|assistant|group，缺省 global）列出；scope=assistant/group 时 parent_id 传助手 id 或组 id。",
        "归属规则：传 owner_assistant_id 为助手私有（SCOPED），不传为全局（GLOBAL，可带 group_id）。",
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: args.strOrNull("script_id")
        if (id != null) {
            val s = deps.regexes.getById(id) ?: return errResult("显示正则脚本不存在（$id）。")
            return okResult(renderRegex(s))
        }
        val scope = (args.strOrNull("scope") ?: "global").lowercase()
        val owner = args.strOrNull("parent_id") ?: deps.assistantIdOf(call.sessionId)
        val scripts = when (scope) {
            "global" -> deps.regexes.globalScripts.first()
            "assistant" -> {
                if (owner.isBlank()) return errResult("scope=assistant 需要 parent_id（助手 id）。")
                deps.regexes.observeByOwner(owner).first()
            }
            "group" -> {
                val gid = args.strOrNull("parent_id")
                    ?: return errResult("scope=group 需要 parent_id（正则组 id）。")
                deps.regexes.observeByGroup(gid).first()
            }
            else -> return errResult("scope 非法：$scope（global|assistant|group）。")
        }
        if (scripts.isEmpty()) return okResult("该范围下没有显示正则脚本。")
        return okResult(
            "显示正则 ${scripts.size} 条（scope=$scope）：\n" + scripts.joinToString("\n") { s ->
                "· ${s.id}｜${s.name}｜${if (s.disabled) "停用" else "启用"}" +
                    "｜placement=${s.placement.joinToString(",") { it.name }.ifBlank { "-" }}" +
                    "｜find=${s.findRegex.take(60)}｜replace ${s.replaceString.length} 字"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(REGEX_META_KEYS - "group_id")
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        return upsertScript(old = null, payload = payload)
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: args.strOrNull("script_id") ?: return errResult("缺少脚本 id。")
        val old = deps.regexes.getById(id) ?: return errResult("显示正则脚本不存在（$id）。")
        val payload = args.fieldsPayload(REGEX_META_KEYS - "group_id")
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        if (payload.isEmpty()) {
            return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        }
        return upsertScript(old = old, payload = payload)
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: args.strOrNull("script_id") ?: return errResult("缺少脚本 id。")
        return runSuspendCatching { deps.regexes.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除显示正则 $id。") },
            onFailure = { errResult("无法删除：${it.message}") },
        )
    }

    private suspend fun upsertScript(
        old: RegexScript?,
        payload: JsonObject,
    ): ToolResultContent {
        val owner = if (payload.isExplicitNull("owner_assistant_id")) null
        else payload.strOrNull("owner_assistant_id") ?: old?.ownerAssistantId
        val groupId = if (payload.isExplicitNull("group_id")) null
        else payload.strOrNull("group_id") ?: old?.groupId
        val placements = payload.listOrNull("placement")?.map { raw ->
            RegexPlacement.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return errResult("placement 非法：$raw（USER_INPUT/AI_OUTPUT/REASONING）。")
        }
        val findRegex = payload.rawStrOrNull("find_regex") ?: old?.findRegex
        if (findRegex.isNullOrBlank()) return errResult("缺少 find_regex。")
        RegexEngine.validatePattern(findRegex)?.let { return errResult(it) }
        val script = RegexScript(
            id = old?.id ?: UUID.randomUUID().toString(),
            name = payload.strOrNull("name") ?: old?.name ?: "未命名脚本",
            ownerAssistantId = owner,
            groupId = if (owner == null) groupId else null,
            scope = if (owner != null) RegexScope.SCOPED else RegexScope.GLOBAL,
            findRegex = findRegex,
            replaceString = payload.rawStrOrNull("replace_string") ?: old?.replaceString.orEmpty(),
            trimStrings = payload.listOrNull("trim_strings") ?: old?.trimStrings.orEmpty(),
            placement = placements ?: old?.placement.orEmpty(),
            disabled = payload.boolOrNull("disabled") ?: old?.disabled ?: false,
            minDepth = if (payload.isExplicitNull("min_depth")) null else payload.intOrNull("min_depth") ?: old?.minDepth,
            maxDepth = if (payload.isExplicitNull("max_depth")) null else payload.intOrNull("max_depth") ?: old?.maxDepth,
        )
        return runSuspendCatching { deps.regexes.upsert(script) }.fold(
            onSuccess = {
                okResult("✅ 已${if (old == null) "新建" else "更新"}显示正则 ${script.id}（${script.name}，scope=${script.scope}）。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    private fun renderRegex(s: RegexScript): String = buildString {
        appendLine("显示正则 ${s.id}｜${s.name}")
        appendLine("· 归属：scope=${s.scope} owner=${s.ownerAssistantId ?: "-"} group=${s.groupId ?: "-"}")
        appendLine("· find_regex: ${s.findRegex}")
        appendLine("· replace_string: ${s.replaceString.ifBlank { "（空）" }}")
        appendLine("· trim_strings: ${s.trimStrings.ifEmpty { listOf("-") }.joinToString(" | ")}")
        appendLine("· placement: ${s.placement.joinToString(",") { it.name }.ifBlank { "（空）" }}")
        appendLine("· disabled=${s.disabled} min_depth=${s.minDepth ?: "-"} max_depth=${s.maxDepth ?: "-"}")
    }
}

/** 全局显示正则组域。 */
internal class RegexGroupDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "regex_group"
    override val label = "显示正则组"
    override val summary = "管理全局显示正则组（列表、创建、重命名、删除组及组内脚本）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "正则组名称", requiredOnCreate = true),
    )

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val g = deps.regexGroups.getById(id) ?: return errResult("显示正则组不存在（$id）。")
            return okResult("显示正则组 ${g.id}｜${g.name}｜owner=${g.ownerAssistantId ?: "全局"}")
        }
        val groups = deps.regexGroups.groupsWithCount.first().filter { it.ownerAssistantId == null }
        if (groups.isEmpty()) return okResult("当前没有全局显示正则组。")
        return okResult(
            "全局显示正则组 ${groups.size} 个：\n" +
                groups.joinToString("\n") { "· ${it.id}｜${it.name}｜${it.scriptCount} 条" },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(REGEX_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name")
            ?: return errResult("缺少 name（正则组名必填）。")
        return runSuspendCatching { deps.regexGroups.create(name) }.fold(
            onSuccess = { okResult("✅ 已创建全局显示正则组 $it（$name）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少正则组 id。")
        val payload = args.fieldsPayload(REGEX_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val name = payload.strOrNull("name")
            ?: return errResult("缺少 name（新组名必填）。")
        return runSuspendCatching { deps.regexGroups.rename(id, name) }.fold(
            onSuccess = { okResult("✅ 已重命名显示正则组 $id → $name。") },
            onFailure = { errResult("重命名失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少正则组 id。")
        return runSuspendCatching { deps.regexGroups.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除显示正则组 $id（组内脚本一并删除）。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }
}
