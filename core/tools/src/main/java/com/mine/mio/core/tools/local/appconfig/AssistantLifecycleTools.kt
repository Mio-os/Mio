package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.prompt.card.CharacterCardJsonParser
import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SYSTEM_ASSISTANT_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// appconfig·助手生命周期三件：delete / copy / card_import。
// 三者都调 UI 同一个 domain 用例（AssistantDeletion / AssistantRepository.copy / AssistantCardImport），
// 不产生任何中间文件——角色卡导入直接吃 JSON 文本，不是「先存文件再让用户导入」。
fun assistantLifecycleTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        AssistantDeleteTool(deps),
        AssistantCopyTool(deps),
        AssistantCardImportTool(deps),
    )

// 删助手：级联删其全部会话 + 记忆域 + 定时任务 + 待办（与 UI 三点菜单同一个用例）。
// 破坏面必须先说清：回执带「将影响 N 个会话」——UI 的确认弹窗在工具面的等价物。
class AssistantDeleteTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_delete",
        description = "删除助手（级联删除其全部会话、记忆、定时任务、待办；不可撤销）。" +
            "内置默认助手与系统代理不可删除。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("assistant_id", buildJsonObject { put("type", "string"); put("description", "要删除的助手 id；省略 = 当前会话所属助手") })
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
        if (target.id == SYSTEM_ASSISTANT_ID) return ToolResultContent("❌ 系统代理不可删除。", isError = true)
        // 影响面先算（会话 id 列表在删之前取，删后 FK 级联就查不到了）
        val sessionIds = runSuspendCatching { deps.sessions.sessionIdsOfAssistant(target.id) }.getOrDefault(emptyList())
        return runSuspendCatching { deps.deleteAssistant(target.id) }.fold(
            onSuccess = {
                ToolResultContent(
                    "✅ 已删除助手 ${target.id}（${target.name}）" +
                        impactText(sessionIds.size) +
                        "\n（若删的是当前选中助手，选中指针已回落到其他助手。）",
                )
            },
            onFailure = { ToolResultContent("❌ 无法删除：${it.message}", isError = true) },
        )
    }
}

// 影响面文案（纯函数，单测直钉）
internal fun impactText(sessions: Int): String =
    "\n· 级联影响：$sessions 个会话（含消息树）+ 该助手记忆域 + 其会话下的定时任务与待办已一并清理"

// 复制助手：新 id + 名称加「（副本）」；与 UI「复制」同一个函数。
// 已知特性（与 UI 一致）：全局引用沿用，助手私有世界书/正则不随副本深拷贝。
class AssistantCopyTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_copy",
        description = "复制助手（新 id，名称加「（副本）」）。注意：助手私有世界书/正则不随副本深拷贝（与 UI 行为一致），" +
            "全局引用（预设/世界书/正则）沿用同一批。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("assistant_id", buildJsonObject { put("type", "string"); put("description", "要复制的助手 id") })
                },
            )
            put("required", buildJsonArray { add("assistant_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("assistant_id")
            ?: return ToolResultContent("❌ 缺少 assistant_id。", isError = true)
        if (deps.assistants.getById(id) == null) return ToolResultContent("❌ 助手不存在（$id）。", isError = true)
        return runSuspendCatching { deps.assistants.copy(id) }.fold(
            onSuccess = { copy ->
                if (copy == null) ToolResultContent("❌ 复制失败（源助手读取不到）。", isError = true)
                else ToolResultContent("✅ 已复制为 ${copy.id}（${copy.name}）。私有世界书/正则需要另行创建或复制。")
            },
            onFailure = { ToolResultContent("❌ 复制失败：${it.message}", isError = true) },
        )
    }
}

// 导入角色卡：直接吃 ST V2/V3 卡 JSON 文本（含内嵌世界书与正则），走 UI 同一个 AssistantCardImport。
// PNG 卡不从工具导入——图片字节不适合进模型参数，仍走 UI 导入。
class AssistantCardImportTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "assistant_card_import",
        description = "用 SillyTavern V2/V3 角色卡 JSON 文本新建助手（自动带卡内嵌世界书与正则脚本），" +
            "等价 UI「导入角色卡 JSON」。注意：PNG 卡请让用户走 UI 导入（图片字节不适合作为工具参数）。" +
            "省略 model_id 时回落到「当前会话模型 → 首个聊天模型」。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("card_json", buildJsonObject { put("type", "string"); put("description", "角色卡 JSON 全文（V1 裸卡也接受）") })
                    put("model_id", buildJsonObject { put("type", "string"); put("description", "绑定模型 id；省略 = 会话模型 → 首个聊天模型") })
                },
            )
            put("required", buildJsonArray { add("card_json") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.strOrNull("card_json")
            ?: return ToolResultContent("❌ 缺少 card_json（角色卡 JSON 全文）。", isError = true)
        val parsed = runSuspendCatching { CharacterCardJsonParser.parse("card.json", text.toByteArray()) }.getOrElse {
            return ToolResultContent("❌ 角色卡解析失败：${it.message}", isError = true)
        }
        val modelId = arguments.strOrNull("model_id") ?: defaultModelId(call)
        if (modelId.isNotBlank() && deps.models.getById(modelId) == null) {
            return ToolResultContent("❌ 模型不存在（$modelId）。", isError = true)
        }
        return runSuspendCatching { deps.cardImport.import(parsed, modelId) }.fold(
            onSuccess = { newId ->
                ToolResultContent(
                    "✅ 已从角色卡导入助手 $newId" +
                        "\n· 角色：${parsed.fields.name}" +
                        "\n· 内嵌世界书：${parsed.book?.entries?.size ?: 0} 条" +
                        "\n· 内嵌正则：${parsed.regexScripts.size} 条" +
                        "\n· 生效：立即（绑定类只影响之后新建的会话）",
                )
            },
            onFailure = { ToolResultContent("❌ 导入失败：${it.message}", isError = true) },
        )
    }

    private suspend fun defaultModelId(call: ToolCallContext): String =
        deps.sessions.getById(call.sessionId)?.modelId?.takeIf { it.isNotBlank() }
            ?: deps.models.models.first().firstOrNull { it.type == ModelType.CHAT }?.id.orEmpty()
}
