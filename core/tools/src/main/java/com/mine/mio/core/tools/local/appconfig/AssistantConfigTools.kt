package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// appconfig·助手四件（M2 垂直切片）：list / get / create / update。
// 全部直调 AssistantRepository 写口（与 UI 四个编辑页同一个函数），原地改库、零中间文件。
// 生效面如实分档：卡字段等 → 下一个请求；绑定/工具组/路由 → 仅新会话（#47 会话=实例快照）。
fun assistantConfigTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        AssistantListTool(deps),
        AssistantGetTool(deps),
        AssistantCreateTool(deps),
        AssistantUpdateTool(deps),
    )

// 列表：只回索引（不含卡内容/背景长文本），够模型定位即可。
class AssistantListTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_list",
        description = "列出助手索引：id、名称、模型、绑定预设、私有世界书条目数和引用计数。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "limit",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "最多返回几个（缺省 $DEFAULT_LIMIT，上限 $MAX_LIMIT）")
                        },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val limit = arguments.intOrNull("limit")?.coerceIn(1, MAX_LIMIT) ?: DEFAULT_LIMIT
        val all = deps.assistants.assistantsNow()
        if (all.isEmpty()) return ToolResultContent("当前还没有助手。")
        val shown = all.take(limit)
        val lines = shown.map { a ->
            val priv = deps.worldBooks.getPrivateForAssistant(a.id).firstOrNull()
            "· ${a.id}｜${a.name}｜模型=${a.modelId.ifBlank { "未绑定" }}" +
                "｜预设=${a.presetId.ifBlank { "内置默认" }}" +
                "｜私有书=${priv?.entries?.size ?: 0} 条" +
                "｜引用书=${a.worldBookGroupIds.size} 正则=${a.regexGroupIds.size}" +
                if (a.id == DEFAULT_ASSISTANT_ID) "｜默认助手(不可删)" else ""
        }
        val more = if (all.size > shown.size) "\n（共 ${all.size} 个，仅列前 ${shown.size} 个）" else ""
        return ToolResultContent("助手 ${all.size} 个：\n${lines.joinToString("\n")}$more")
    }

    private companion object {
        const val DEFAULT_LIMIT = 30
        const val MAX_LIMIT = 200
    }
}

// 助手详情：角色卡、常用配置与绑定解析。
class AssistantGetTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_get",
        description = "读取助手的角色卡、常用配置与绑定信息；备用开场白每条只返回前 40 字。" +
            "省略 assistant_id 时读取当前会话所属助手。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "assistant_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "助手 id；省略 = 当前会话所属助手")
                        },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val target = resolveTarget(deps, call, arguments.strOrNull("assistant_id"))
            ?: return ToolResultContent("❌ 找不到助手（id 不对，或当前没有选中的助手）。", isError = true)
        return ToolResultContent(renderAssistant(target, bindingNames(deps, target)))
    }
}

// 新建：与 UI「新建助手」同一个 upsert（名称 + 可选模型 + 可选卡字段），新 id 由工具生成。
class AssistantCreateTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_create",
        description = "创建助手，可同时填写角色卡和聊天模型。未覆盖的配置继承全局设置，返回新助手 id。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("name", buildJsonObject { put("type", "string"); put("description", "助手名（同时是角色名，必填）") })
                    put("model_id", buildJsonObject { put("type", "string"); put("description", "聊天模型 id；省略 = 会话模型，再缺 = 首个聊天模型") })
                    put("description", buildJsonObject { put("type", "string"); put("description", "角色卡·描述") })
                    put("personality", buildJsonObject { put("type", "string"); put("description", "角色卡·性格") })
                    put("scenario", buildJsonObject { put("type", "string"); put("description", "角色卡·场景") })
                    put("first_message", buildJsonObject { put("type", "string"); put("description", "角色卡·开场白") })
                    put("mes_examples", buildJsonObject { put("type", "string"); put("description", "角色卡·对话示例") })
                    put(
                        "alternate_greetings",
                        buildJsonObject {
                            put("type", "array")
                            put("description", "角色卡·备用开场白（字符串数组）")
                            put("items", buildJsonObject { put("type", "string") })
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("name") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val name = arguments.strOrNull("name")
            ?: return ToolResultContent("❌ 缺少 name（助手名必填）。", isError = true)
        val modelId = arguments.strOrNull("model_id") ?: defaultModelId(call)
        if (modelId.isNotBlank() && deps.models.getById(modelId) == null) {
            return ToolResultContent("❌ 模型不存在（$modelId）。", isError = true)
        }
        // 卡字段走与 update 同一条补丁通道（字段表零分叉）
        val (created, _) = AssistantPatch.apply(
            Assistant(id = UUID.randomUUID().toString(), name = name, avatar = "", modelId = modelId),
            arguments,
        )
        return runSuspendCatching { deps.assistants.upsert(created) }.fold(
            onSuccess = { ToolResultContent("✅ 已创建助手 ${created.id}（${created.name}）。") },
            onFailure = { ToolResultContent("❌ 创建失败：${it.message}", isError = true) },
        )
    }

    // 模型回落链（与 UI 新建一致的放宽）：会话模型 → 首个 CHAT 模型 → 空（用户之后自选）
    private suspend fun defaultModelId(call: ToolCallContext): String =
        deps.sessions.getById(call.sessionId)?.modelId?.takeIf { it.isNotBlank() }
            ?: deps.models.models.first().firstOrNull { it.type == ModelType.CHAT }?.id.orEmpty()
}

// 改：RMW 补丁（getById → 只 copy 出现的键 → upsert）。整行覆盖语义下这是唯一安全写法。
class AssistantUpdateTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_update",
        description = "修改助手的指定字段，其余保留；支持字段见参数。省略 assistant_id 时修改当前会话所属助手。" +
            "角色卡从下一个请求起生效；模型、绑定、工具组等默认配置只影响之后新建的会话。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "assistant_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "目标助手 id；省略 = 当前会话所属助手")
                        },
                    )
                    AssistantPatch.KEYS.filterNot { it == "assistant_id" }.forEach { key ->
                        put(key, buildJsonObject { put("description", AssistantPatch.docOf(key)) })
                    }
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val target = resolveTarget(deps, call, arguments.strOrNull("assistant_id"))
            ?: return ToolResultContent("❌ 找不到助手（id 不对，或当前没有选中的助手）。", isError = true)
        val (patched, changed) = AssistantPatch.apply(target, arguments)
        if (changed.isEmpty()) {
            val unknown = AssistantPatch.unknownKeys(arguments)
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。"
            return ToolResultContent("❌ $hint 可用字段见工具说明。", isError = true)
        }
        validateReferences(patched, changed)?.let { return ToolResultContent("❌ $it", isError = true) }
        val unknown = AssistantPatch.unknownKeys(arguments)
        return runSuspendCatching { deps.assistants.upsert(patched) }.fold(
            onSuccess = {
                val note = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                ToolResultContent(receipt(patched, changed) + note)
            },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }

    // 引用校验：UI 只能从选择器挑已存在的项 ⇒ 工具端同口径（否则写进死引用，模型以为改成功）
    private suspend fun validateReferences(patched: Assistant, changed: List<String>): String? {
        if ("model_id" in changed && deps.models.getById(patched.modelId) == null) {
            return "模型不存在（${patched.modelId}）。"
        }
        if ("preset_id" in changed && patched.presetId.isNotBlank() && deps.presets.getById(patched.presetId) == null) {
            return "预设不存在（${patched.presetId}）；留空 \"\" = 走内置默认。"
        }
        if ("world_book_group_ids" in changed) {
            val found = deps.worldBooks.getByIds(patched.worldBookGroupIds)
                .filter { it.ownerAssistantId == null || it.ownerAssistantId == patched.id }.map { it.id }.toSet()
            val missing = patched.worldBookGroupIds.filterNot { it in found }
            if (missing.isNotEmpty()) return "世界书不存在：${missing.joinToString(", ")}。"
        }
        if ("regex_group_ids" in changed) {
            val found = patched.regexGroupIds.mapNotNull { deps.regexGroups.getById(it) }
                .filter { it.ownerAssistantId == null || it.ownerAssistantId == patched.id }.map { it.id }.toSet()
            val missing = patched.regexGroupIds.filterNot { it in found }
            if (missing.isNotEmpty()) return "正则脚本不存在：${missing.joinToString(", ")}。"
        }
        return null
    }

    // 回执分档：内容类 = 下一个请求；绑定类 = 仅新会话（#47 快照）
    private fun receipt(a: Assistant, changed: List<String>): String {
        val sessionOnly = changed.filter { it in AssistantPatch.SESSION_SNAPSHOT_KEYS }
        val now = changed.filterNot { it in AssistantPatch.SESSION_SNAPSHOT_KEYS }
        return buildString {
            append("✅ 已写入助手 ${a.id}（${a.name}）：${changed.joinToString(", ")}")
            if (now.isNotEmpty()) append("\n· 已更新助手内容：${now.joinToString("、")}；角色卡改动从下一个请求起生效。")
            if (sessionOnly.isNotEmpty()) {
                append("\n· 仅影响之后新建的会话：${sessionOnly.joinToString("、")}")
            }
        }
    }
}
