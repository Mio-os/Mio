package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// appconfig·配置层两件：session_config_update（当前会话快照，最常用来「让绑定改动当轮生效」）
// 与 global_config_update（全局种子 = 之后新建助手的出厂配置）。
// 两者都是 UI 现有写口的机器面：会话面板 = SessionRepository.updateConfig，全局配置页 = ConfigRepository.updateGlobal。
fun sessionConfigTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        SessionConfigUpdateTool(deps),
        GlobalConfigUpdateTool(deps),
    )

// 改本会话的快照：这是 #47 里「会话 = 实例」的唯一合法改写口（UI 聊天面板走的就是它）。
// 与改助手的关键差别：写这里**当前会话立刻生效**（下一步重拼即读到），不需要新建会话。
class SessionConfigUpdateTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "session_config_update",
        description = "改**当前会话**的配置快照（不是助手！）。只改你给的键，其余保留。" +
            "支持：" + SessionConfigPatch.KEYS.joinToString("/") + "。" +
            "用途：助手级绑定改动只影响新会话，若要让它对当前会话生效，必须同时/改这里。" +
            "生效：下一个请求起（提示词每步重拼，读的就是这份快照）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("session_id", buildJsonObject { put("type", "string"); put("description", "目标会话 id；省略 = 调用方所在会话") })
                    SessionConfigPatch.KEYS.forEach { key ->
                        put(key, buildJsonObject { put("description", SessionConfigPatch.docOf(key)) })
                    }
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sessionId = arguments.strOrNull("session_id")?.takeIf { it.isNotBlank() }
            ?: call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文（无选中会话，也没有给 session_id）。", isError = true)
        val session = deps.sessions.getById(sessionId)
            ?: return ToolResultContent("❌ 会话不存在（$sessionId）。", isError = true)
        // 快照为空的会话（新聊天未落库）：以助手当前值为底，与 SessionConfig.of 同口径
        val base = session.config ?: com.mine.minechat.core.model.SessionConfig.of(
            deps.assistants.getById(session.assistantId) ?: return ToolResultContent("❌ 会话所属助手不存在。", isError = true),
        )
        val (patched, changed) = SessionConfigPatch.apply(base, arguments)
        if (changed.isEmpty()) {
            val unknown = SessionConfigPatch.unknownKeys(arguments)
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。"
            return ToolResultContent("❌ $hint 可用字段见工具说明。", isError = true)
        }
        validate(deps, patched, changed, session.assistantId)?.let { return ToolResultContent("❌ $it", isError = true) }
        return runCatching { deps.sessions.updateConfig(sessionId) { current -> SessionConfigPatch.apply(current ?: base, arguments).config } }.fold(
            onSuccess = {
                ToolResultContent(
                    "✅ 已写入会话 $sessionId 的配置快照：${changed.joinToString(", ")}" +
                        "\n· 下一个请求起生效（本会话提示词每步重拼，读的就是这份快照）。",
                )
            },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

// 改全局种子：之后新建的助手从这里物化配置（UI 设置›全局配置页同一写口）。
class GlobalConfigUpdateTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "global_config_update",
        description = "改**全局种子**（新建助手时的出厂配置），等同 设置›全局配置 页。只改你给的键。" +
            "影响未覆盖这些字段的助手和新建会话。" +
            "支持：" + SessionConfigPatch.KEYS.joinToString("/") + "。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    SessionConfigPatch.KEYS.forEach { key ->
                        put(key, buildJsonObject { put("description", SessionConfigPatch.docOf(key)) })
                    }
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val current = deps.config.global()
        val (patched, changed) = SessionConfigPatch.apply(current, arguments)
        if (changed.isEmpty()) {
            val unknown = SessionConfigPatch.unknownKeys(arguments)
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。"
            return ToolResultContent("❌ $hint 可用字段见工具说明。", isError = true)
        }
        validate(deps, patched, changed)?.let { return ToolResultContent("❌ $it", isError = true) }
        return runCatching { deps.config.updateGlobal { latest -> SessionConfigPatch.apply(latest, arguments).config } }.fold(
            onSuccess = {
                ToolResultContent(
                    "✅ 已写入全局种子：${changed.joinToString(", ")}" +
                        "\n· 未覆盖这些字段的助手即时继承，已有会话保持各自的出生基线。",
                )
            },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

// 引用存在性校验（UI 只能从选择器挑已存在的项 ⇒ 同口径）
private suspend fun validate(
    deps: AppConfigDeps, cfg: SessionConfig, changed: List<String>, assistantId: String? = null,
): String? {
    if ("preset_id" in changed && cfg.presetId.isNotBlank() && deps.presets.getById(cfg.presetId) == null) {
        return "预设不存在（${cfg.presetId}）；留空 \"\" = 内置默认。"
    }
    if ("chat_model_id" in changed && cfg.chatModelId.isNotBlank() && deps.models.getById(cfg.chatModelId) == null) {
        return "chat_model_id 指向的模型不存在（${cfg.chatModelId}）。"
    }
    if ("world_book_group_ids" in changed) {
        val found = deps.worldBooks.getByIds(cfg.worldBookGroupIds)
            .filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId }.map { it.id }.toSet()
        val missing = cfg.worldBookGroupIds.filterNot { it in found }
        if (missing.isNotEmpty()) return "世界书不存在：${missing.joinToString(", ")}。"
    }
    if ("regex_group_ids" in changed) {
        val found = cfg.regexGroupIds.mapNotNull { deps.regexGroups.getById(it) }
            .filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId }.map { it.id }.toSet()
        val missing = cfg.regexGroupIds.filterNot { it in found }
        if (missing.isNotEmpty()) return "正则组不可用：${missing.joinToString(", ")}。"
    }
    return null
}