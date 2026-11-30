package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// appconfig 配置工具：指定会话配置与全局默认配置分别写入各自作用域。
// 两者都是 UI 现有写口的机器面：会话面板 = SessionRepository.updateConfig，全局配置页 = ConfigRepository.updateGlobal。
fun sessionConfigTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        SessionConfigUpdateTool(deps),
        GlobalConfigUpdateTool(deps),
    )

// 会话配置修改由后续请求重新读取，不影响助手默认配置。
class SessionConfigUpdateTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "session_config_update",
        description = "修改指定会话的配置，未提供的字段保留。省略 session_id 时使用当前会话。" +
            "改动从该会话下一个请求起生效，不修改助手的默认配置。",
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
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sessionId = arguments.strOrNull("session_id")?.takeIf { it.isNotBlank() }
            ?: call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文（无选中会话，也没有给 session_id）。", isError = true)
        val session = deps.sessions.getById(sessionId)
            ?: return ToolResultContent("❌ 会话不存在（$sessionId）。", isError = true)
        // 快照为空的会话（新聊天未落库）：以助手当前值为底，与 SessionConfig.of 同口径
        val base = session.config ?: com.mine.mio.core.model.SessionConfig.of(
            deps.assistants.getById(session.assistantId) ?: return ToolResultContent("❌ 会话所属助手不存在。", isError = true),
        )
        val (patched, changed) = SessionConfigPatch.apply(base, arguments)
        if (changed.isEmpty()) {
            val unknown = SessionConfigPatch.unknownKeys(arguments)
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。"
            return ToolResultContent("❌ $hint 可用字段见工具说明。", isError = true)
        }
        validate(deps, patched, changed, session.assistantId)?.let { return ToolResultContent("❌ $it", isError = true) }
        return runSuspendCatching { deps.sessions.updateConfig(sessionId) { current -> SessionConfigPatch.apply(current ?: base, arguments).config } }.fold(
            onSuccess = {
                ToolResultContent(
                    "✅ 已更新会话 $sessionId 的配置：${changed.joinToString(", ")}" +
                        "\n· 该会话下一个请求起生效。",
                )
            },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

// 全局默认配置供未覆盖该字段的助手实时继承；已有会话保持自己的配置。
class GlobalConfigUpdateTool(private val deps: AppConfigDeps) : Tool {

    override val definition = ToolDefinition(
        name = "global_config_update",
        description = "修改全局默认配置，未提供的字段保留。" +
            "未覆盖这些字段的助手即时继承；已有会话保持自身配置。",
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
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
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
        return runSuspendCatching { deps.config.updateGlobal { latest -> SessionConfigPatch.apply(latest, arguments).config } }.fold(
            onSuccess = {
                ToolResultContent(
                    "✅ 已更新全局默认配置：${changed.joinToString(", ")}" +
                        "\n· 未覆盖这些字段的助手即时继承，已有会话保持自身配置。",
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
