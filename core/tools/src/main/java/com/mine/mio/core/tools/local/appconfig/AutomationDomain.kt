package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationPosition
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.isSupportedSetup
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

private val AUTO_META_KEYS = setOf("domain", "id", "parent_id", "fields", "from_copy")

/** 自动化任务配置域：支持完整触发器族、范围锚点、执行方式、配置覆盖与复制。 */
internal class AutomationDomainHandler(
    private val deps: AppConfigDeps,
    private val automations: AutomationRepository,
) : ConfigDomainHandler {
    override val domain = "automation"
    override val label = "自动化任务"
    override val summary = "管理自动化任务（时间/轮次触发器、GLOBAL/ASSISTANT/SESSION 范围、执行方式与模型/预设/工具覆盖）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("title", "string", "任务标题", requiredOnCreate = true),
        FieldSpec("enabled", "boolean", "是否启用（默认 true）"),
        FieldSpec("anchor_type", "string", "作用域锚点（默认 GLOBAL）", enumValues = listOf("GLOBAL", "ASSISTANT", "SESSION")),
        FieldSpec("anchor_id", "string", "作用域目标 id（GLOBAL 留空，ASSISTANT 传助手 id，SESSION 传会话 id）"),
        FieldSpec("execution", "string", "执行方式（默认 CHILD）", enumValues = ExecutionKind.entries.map { it.name }),
        FieldSpec("action", "string", "任务动作（默认 PROMPT）", enumValues = AutomationAction.entries.map { it.name }),
        FieldSpec("position", "string", "轮次注入位置（默认 AFTER_REPLY）", enumValues = AutomationPosition.entries.map { it.name }),
        FieldSpec("return_result", "boolean", "是否将结果回传来源会话"),
        FieldSpec("recurring", "boolean", "是否循环执行（默认 true）"),
        FieldSpec("max_runs", "integer|null", "最大运行次数上限（null 不限）"),
        FieldSpec("triggers", "object[]", "触发器数组：[{type:\"at\",instant} | {type:\"after\",delay_seconds} | {type:\"every\",interval_seconds} | {type:\"daily\",time:\"HH:mm\",zone} | {type:\"weekly\",time,zone,weekdays:[1..7]} | {type:\"cron\",expression,zone} | {type:\"rounds\",every_n_turns}]"),
        FieldSpec("preset_id", "string|null", "任务指令预设 id（null 恢复继承）", refDomain = "preset"),
        FieldSpec("model_id", "string|null", "任务聊天模型 id（null 恢复继承）", refDomain = "model"),
        FieldSpec("tool_groups", "string[]|null", "任务本地工具组覆盖（null 恢复继承）", refDomain = "tool_group"),
        FieldSpec("knowledge_base_id", "string|null", "任务绑定知识库 id（null 恢复继承）", refDomain = "knowledge_base"),
        FieldSpec("workenv_id", "string|null", "任务绑定工作环境 id（null 恢复继承）", refDomain = "workenv"),
    )
    override val notes = listOf(
        "系统内置任务不可删除（由后端守卫拒绝）；create 支持 from_copy 复制已有任务。",
        "SESSION_WAKE 须绑 SESSION 锚点且使用时间触发器；INJECT 仅支持 rounds 轮次触发器。",
    )
    override val createExample = """{"domain":"automation","fields":{"title":"每5轮复盘","anchor_type":"GLOBAL","execution":"CHILD","preset_id":"<presetId>","triggers":[{"type":"rounds","every_n_turns":5}]}}"""

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val t = automations.getById(id) ?: return errResult("自动化任务不存在（$id）。")
            return okResult(renderDetail(t))
        }
        val all = automations.tasks.first()
        if (all.isEmpty()) return okResult("当前没有自动化任务。")
        return okResult(
            "自动化任务 ${all.size} 个：\n" + all.joinToString("\n") { t ->
                "· ${t.id}｜${t.title}｜${t.kind}｜${if (t.enabled) "启用" else "停用"}" +
                    "｜scope=${t.anchorType}:${t.anchorId.ifBlank { "*" }}｜exec=${t.execution}｜triggers=${t.triggers.size}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        args.strOrNull("from_copy")?.let { srcId ->
            val src = automations.getById(srcId) ?: return errResult("源自动化任务不存在（$srcId）。")
            val title = args.fieldsPayload(AUTO_META_KEYS).strOrNull("title") ?: "${src.title}（副本）"
            return runSuspendCatching { automations.copyTask(srcId, title) }.fold(
                onSuccess = { okResult("✅ 已复制自动化任务 $srcId →「$title」（新任务默认停用）。") },
                onFailure = { errResult("复制失败：${it.message}") },
            )
        }
        val payload = args.fieldsPayload(AUTO_META_KEYS)
        val title = payload.strOrNull("title") ?: return errResult("缺少 title（任务标题必填）。")
        val anchorType = (payload.strOrNull("anchor_type") ?: "GLOBAL").uppercase()
        if (anchorType !in VALID_ANCHORS) return errResult("anchor_type 非法：$anchorType（GLOBAL|ASSISTANT|SESSION）。")
        val anchorId = payload.rawStrOrNull("anchor_id")?.trim().orEmpty()
        if (anchorType != "GLOBAL" && anchorId.isBlank()) return errResult("anchor_type=$anchorType 时必须提供 anchor_id。")
        val execution = parseExecution(payload.strOrNull("execution")) ?: return errResult("execution 非法（SESSION_WAKE|CHILD|INJECT）。")
        val action = parseAction(payload.strOrNull("action")) ?: return errResult("action 非法（PROMPT|STORY_SCENE）。")
        val position = parsePosition(payload.strOrNull("position")) ?: return errResult("position 非法（BEFORE_REPLY|AFTER_REPLY）。")
        val triggers = payload.arrayOrNull("triggers")?.let { arr ->
            parseTriggers(arr) ?: return errResult("triggers 格式错误，请先调用 config_schema(domain=\"automation\") 查看触发器结构。")
        } ?: emptyList()

        val now = System.currentTimeMillis()
        val task = AutomationTask(
            id = UUID.randomUUID().toString(),
            title = title,
            enabled = payload.boolOrNull("enabled") ?: true,
            triggers = triggers,
            anchorType = anchorType,
            anchorId = if (anchorType == "GLOBAL") "" else anchorId,
            execution = execution,
            modelId = payload.strOrNull("model_id").orEmpty(),
            presetId = payload.strOrNull("preset_id").orEmpty(),
            toolGroups = payload.listOrNull("tool_groups").orEmpty(),
            recurring = payload.boolOrNull("recurring") ?: true,
            maxRuns = payload.intOrNull("max_runs"),
            createdAt = now,
            updatedAt = now,
            action = action,
            position = position,
            returnResult = payload.boolOrNull("return_result") ?: (execution == ExecutionKind.INJECT),
        )
        if (!task.isSupportedSetup()) {
            return errResult("任务执行方式与触发器/范围组合不受支持（SESSION_WAKE 需 SESSION+时间触发，INJECT 仅支持 rounds）。")
        }
        val overrides = buildOverrides(payload)
        val sessionAssistantId = if (anchorType == "SESSION") deps.sessions.getById(anchorId)?.assistantId else null
        return runSuspendCatching { automations.createWithBindings(task, overrides, sessionAssistantId) }.fold(
            onSuccess = { result ->
                when (result) {
                    AutomationCreateResult.CREATED -> okResult("✅ 已创建自动化任务 ${task.id}（${task.title}）。")
                    AutomationCreateResult.PRESET_REQUIRED -> errResult("创建被拒绝：当前任务必须绑定有效预设（preset_id）。")
                    AutomationCreateResult.MISSING_SESSION -> errResult("创建被拒绝：目标会话不存在（$anchorId）。")
                }
            },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少自动化任务 id。")
        val old = automations.getById(id) ?: return errResult("自动化任务不存在（$id）。")
        val payload = args.fieldsPayload(AUTO_META_KEYS)
        val unknown = payload.keys.filterNot { it in allowedKeys }
        val changed = mutableListOf<String>()

        var next = old
        payload.strOrNull("title")?.let { next = next.copy(title = it); changed += "title" }
        payload.boolOrNull("enabled")?.let { next = next.copy(enabled = it); changed += "enabled" }
        payload.strOrNull("execution")?.let { raw ->
            val e = parseExecution(raw) ?: return errResult("execution 非法：$raw。")
            next = next.copy(execution = e); changed += "execution"
        }
        payload.strOrNull("action")?.let { raw ->
            val a = parseAction(raw) ?: return errResult("action 非法：$raw。")
            next = next.copy(action = a); changed += "action"
        }
        payload.strOrNull("position")?.let { raw ->
            val p = parsePosition(raw) ?: return errResult("position 非法：$raw。")
            next = next.copy(position = p); changed += "position"
        }
        payload.boolOrNull("return_result")?.let { next = next.copy(returnResult = it); changed += "return_result" }
        payload.boolOrNull("recurring")?.let { next = next.copy(recurring = it); changed += "recurring" }
        when {
            payload.isExplicitNull("max_runs") -> { next = next.copy(maxRuns = null); changed += "max_runs" }
            payload.intOrNull("max_runs") != null -> { next = next.copy(maxRuns = payload.intOrNull("max_runs")); changed += "max_runs" }
        }
        payload.arrayOrNull("triggers")?.let { arr ->
            val parsed = parseTriggers(arr) ?: return errResult("triggers 格式错误。")
            next = next.copy(triggers = parsed); changed += "triggers"
        }

        val scopeTarget = if ("anchor_type" in payload || "anchor_id" in payload) {
            val aType = (payload.strOrNull("anchor_type") ?: old.anchorType).uppercase()
            val aId = payload.rawStrOrNull("anchor_id")?.trim() ?: old.anchorId
            when (aType) {
                "GLOBAL" -> AutomationTarget.All
                "ASSISTANT" -> {
                    if (aId.isBlank()) return errResult("anchor_type=ASSISTANT 需要 anchor_id。")
                    AutomationTarget.Assistant(aId)
                }
                "SESSION" -> {
                    val s = deps.sessions.getById(aId) ?: return errResult("会话不存在（$aId）。")
                    AutomationTarget.Session(s.id, s.assistantId)
                }
                else -> return errResult("anchor_type 非法：$aType。")
            }.also { changed += "scope" }
        } else null

        val bindingPatches = collectBindingPatches(payload)
        changed += bindingPatches.map { it.first }
        if (changed.isEmpty()) return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")

        val checkTask = if (scopeTarget != null) {
            next.copy(anchorType = scopeTarget.anchorType, anchorId = scopeTarget.anchorId)
        } else next
        if (!checkTask.isSupportedSetup()) {
            return errResult("修改后的执行方式与触发器/范围组合不受支持。")
        }

        return runSuspendCatching {
            if (next != old) automations.updateTask(id) { next }
            if (scopeTarget != null) {
                when (automations.setScope(id, scopeTarget)) {
                    AutomationScopeResult.APPLIED -> Unit
                    AutomationScopeResult.MISSING_TASK -> error("任务不存在")
                    AutomationScopeResult.MISSING_SESSION -> error("目标会话不存在")
                }
            }
            bindingPatches.forEach { (_, fieldName, values) ->
                automations.patchBindingField(id, fieldName, values)
            }
        }.fold(
            onSuccess = {
                val warn = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult("✅ 已更新自动化任务 $id（${next.title}）：${changed.distinct().joinToString(", ")}。$warn")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少自动化任务 id。")
        if (automations.getById(id) == null) return errResult("自动化任务不存在（$id）。")
        return runSuspendCatching { automations.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除自动化任务 $id。") },
            onFailure = { errResult("无法删除：${it.message}") },
        )
    }

    private fun buildOverrides(payload: JsonObject): AgentConfigOverrides {
        var ov = AgentConfigOverrides()
        payload.strOrNull("preset_id")?.let {
            ov = AgentConfigResolver.patchField(ov, SessionConfig::presetId.name, SessionConfig(presetId = it))
        }
        payload.strOrNull("model_id")?.let {
            ov = AgentConfigResolver.patchField(ov, SessionConfig::chatModelId.name, SessionConfig(chatModelId = it))
        }
        payload.listOrNull("tool_groups")?.let {
            ov = AgentConfigResolver.patchField(ov, SessionConfig::localTools.name, SessionConfig(localTools = it))
        }
        payload.strOrNull("knowledge_base_id")?.let {
            ov = AgentConfigResolver.patchField(ov, SessionConfig::knowledgeBaseId.name, SessionConfig(knowledgeBaseId = it))
        }
        payload.strOrNull("workenv_id")?.let {
            ov = AgentConfigResolver.patchField(ov, SessionConfig::workenvId.name, SessionConfig(workenvId = it))
        }
        return ov
    }

    private fun collectBindingPatches(payload: JsonObject): List<Triple<String, String, SessionConfig?>> {
        val list = mutableListOf<Triple<String, String, SessionConfig?>>()
        fun strBinding(key: String, field: String, wrap: (String) -> SessionConfig) {
            if (key !in payload) return
            list += if (payload.isExplicitNull(key)) Triple(key, field, null)
            else Triple(key, field, wrap(payload.rawStrOrNull(key)?.trim().orEmpty()))
        }
        strBinding("preset_id", SessionConfig::presetId.name) { SessionConfig(presetId = it) }
        strBinding("model_id", SessionConfig::chatModelId.name) { SessionConfig(chatModelId = it) }
        strBinding("knowledge_base_id", SessionConfig::knowledgeBaseId.name) { SessionConfig(knowledgeBaseId = it) }
        strBinding("workenv_id", SessionConfig::workenvId.name) { SessionConfig(workenvId = it) }
        if ("tool_groups" in payload) {
            list += if (payload.isExplicitNull("tool_groups")) {
                Triple("tool_groups", SessionConfig::localTools.name, null)
            } else {
                Triple("tool_groups", SessionConfig::localTools.name, SessionConfig(localTools = payload.listOrNull("tool_groups").orEmpty()))
            }
        }
        return list
    }

    private fun parseTriggers(arr: JsonArray): List<AutomationTrigger>? {
        val out = mutableListOf<AutomationTrigger>()
        for (elem in arr) {
            val o = elem as? JsonObject ?: return null
            val type = o.strOrNull("type")?.lowercase() ?: return null
            val t: AutomationTrigger = when (type) {
                "at" -> AutomationTrigger.At(o.longOrNull("instant") ?: return null)
                "after" -> AutomationTrigger.After(o.longOrNull("delay_seconds") ?: return null)
                "every" -> AutomationTrigger.Every((o.longOrNull("interval_seconds") ?: return null).coerceAtLeast(60L))
                "daily" -> AutomationTrigger.Daily(o.strOrNull("time") ?: return null, o.strOrNull("zone") ?: "Asia/Shanghai")
                "weekly" -> {
                    val days = o.arrayOrNull("weekdays")?.mapNotNull { it.jsonPrimitive.intOrNull }?.toSet() ?: return null
                    if (days.isEmpty() || days.any { it !in 1..7 }) return null
                    AutomationTrigger.Weekly(o.strOrNull("time") ?: return null, o.strOrNull("zone") ?: "Asia/Shanghai", days)
                }
                "cron" -> AutomationTrigger.Cron(o.strOrNull("expression") ?: return null, o.strOrNull("zone") ?: "Asia/Shanghai")
                "rounds" -> AutomationTrigger.Rounds((o.intOrNull("every_n_turns") ?: return null).coerceAtLeast(1))
                else -> return null
            }
            out += t
        }
        return out
    }

    private fun parseExecution(raw: String?): ExecutionKind? =
        if (raw == null) ExecutionKind.CHILD
        else ExecutionKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

    private fun parseAction(raw: String?): AutomationAction? =
        if (raw == null) AutomationAction.PROMPT
        else AutomationAction.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

    private fun parsePosition(raw: String?): AutomationPosition? =
        if (raw == null) AutomationPosition.AFTER_REPLY
        else AutomationPosition.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

    private fun renderDetail(t: AutomationTask): String = buildString {
        appendLine("自动化任务 ${t.id}｜${t.title}")
        appendLine("· kind: ${t.kind} · enabled: ${t.enabled} · scope: ${t.anchorType}:${t.anchorId.ifBlank { "*" }}")
        appendLine("· execution: ${t.execution} · action: ${t.action} · position: ${t.position} · return_result: ${t.returnResult}")
        appendLine("· recurring: ${t.recurring} · max_runs: ${t.maxRuns ?: "不限"} · run_count: ${t.runCount}")
        appendLine("· model_id: ${t.modelId.ifBlank { "（继承）" }} · preset_id: ${t.presetId.ifBlank { "（继承）" }} · tool_groups: ${t.toolGroups.ifEmpty { listOf("（继承）") }.joinToString(",")}")
        appendLine("· triggers (${t.triggers.size}): ${t.triggers.joinToString(" | ") { it.toString() }}")
    }

    private companion object {
        val VALID_ANCHORS = setOf("GLOBAL", "ASSISTANT", "SESSION")
    }
}
