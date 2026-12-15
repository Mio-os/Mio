package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.SessionConfig
import kotlinx.serialization.json.JsonObject

// 会话配置与全局默认配置共用补丁键表；字段表 FieldSpec 是 schema、补丁与防漂移门禁的唯一真相源。
internal object SessionConfigPatch {

    data class Applied(val config: SessionConfig, val changed: List<String>)

    val FIELDS: List<FieldSpec> = listOf(
        FieldSpec("chat_model_id", "string", "聊天模型 id（\"\" = 解绑/留空）", refDomain = "model"),
        FieldSpec("preset_id", "string", "绑定预设 id（\"\" = 内置默认）", refDomain = "preset"),
        FieldSpec("regex_enabled", "boolean", "显示正则总开关"),
        FieldSpec("regex_group_ids", "string[]", "显示正则组 id 列表（[] = 清空）", refDomain = "regex_group"),
        FieldSpec("local_tools", "string[]", "常驻本地工具组 id 数组（[] = 全关）", refDomain = "tool_group"),
        FieldSpec("knowledge_base_id", "string", "绑定知识库 id（\"\" = 解绑）", refDomain = "knowledge_base"),
        FieldSpec("workenv_id", "string", "绑定工作环境 id（\"\" = 解绑）", refDomain = "workenv"),
        FieldSpec("workspace_id", "string", "所属工作区 id（\"\" = 默认工作区）"),
        FieldSpec("default_assistant_id", "string", "全局默认挂载助手 id（\"\" = 不默认挂载）", refDomain = "assistant"),
        FieldSpec("workspace_context", "boolean", "是否启用工作区项目上下文（指令/项目技能）"),
        FieldSpec("workspace_binding_id", "string", "工作区绑定代次标识（通常由系统维护，空串可清空）"),
        FieldSpec("workspace_cwd", "string", "工作区当前工作目录（\"\" = 跟随默认目录）"),
        FieldSpec("image_model_id", "string", "绑定简单生图模型 id（\"\" = 解绑）", refDomain = "model"),
        FieldSpec("advanced_image_profile_id", "string", "绑定高级生图配置 id（\"\" = 解绑）", refDomain = "advanced_image_profile"),
        FieldSpec("video_profile_id", "string", "绑定视频生成配置 id（\"\" = 解绑）", refDomain = "video_profile"),
        FieldSpec("compress_model_id", "string", "压缩模型 id（\"\" = 留空默认复用当前聊天模型）", refDomain = "model"),
        FieldSpec("compress_precompact_percent", "integer", "预压缩触发比例（0 = 关闭，30..90，默认 50）"),
        FieldSpec("compress_trigger_percent", "integer", "自动压缩触发百分比 0..100（0 = 关）"),
        FieldSpec("compress_keep_percent", "integer", "压缩后保留原文百分比 1..100"),
        FieldSpec("compress_ratio", "integer", "压缩比（折叠区 ÷ 本值 = 摘要目标，≥1）"),
        FieldSpec("memory_auto_extract", "boolean", "是否开启每轮结束后自动增量提取记忆"),
        FieldSpec("memory_extract_model_id", "string", "记忆提取模型 id（\"\" = 复用当前聊天模型）", refDomain = "model"),
        FieldSpec("memory_extract_preset_id", "string", "记忆提取预设 id（默认 builtin_memory）", refDomain = "preset"),
        FieldSpec("enabled_hooks", "string[]", "按需挂载的 opt_in 钩子有序列表（\"pluginId:handler\" 或 \"pluginId\"）", refDomain = "hook"),
        FieldSpec("sandbox_mode", "string", "执行沙箱模式（\"off\" 宿主机直通 / \"strict\" 强制 OS 级沙箱）"),
        FieldSpec("sandbox_network", "string", "严格沙箱网络策略（\"inherit\" 允许联网 / \"deny\" 断网）"),
        FieldSpec("auto_checkpoints", "boolean", "是否在写入工作区文件前自动拍摄 Shadow-Git 回合快照"),
    )

    val KEYS: Set<String> = FIELDS.map { it.name }.toSet()

    fun apply(current: SessionConfig, args: JsonObject): Applied {
        val changed = mutableListOf<String>()
        var next = current

        fun str(key: String, apply: (String) -> SessionConfig) {
            val v = args[key]?.asStringOrNull() ?: return
            next = apply(v); changed += key
        }
        fun bool(key: String, apply: (Boolean) -> SessionConfig) {
            val v = args.boolOrNull(key) ?: return
            next = apply(v); changed += key
        }
        fun int(key: String, apply: (Int) -> SessionConfig) {
            val v = args.intOrNull(key) ?: return
            next = apply(v); changed += key
        }
        fun list(key: String, apply: (List<String>) -> SessionConfig) {
            val v = args.listOrNull(key) ?: return
            next = apply(v); changed += key
        }

        str("chat_model_id") { next.copy(chatModelId = it) }
        str("preset_id") { next.copy(presetId = it) }
        bool("regex_enabled") { next.copy(regexEnabled = it) }
        list("regex_group_ids") { next.copy(regexGroupIds = it.distinct()) }
        list("local_tools") { next.copy(localTools = it.distinct()) }
        str("knowledge_base_id") { next.copy(knowledgeBaseId = it) }
        str("workenv_id") { next.copy(workenvId = it) }
        str("workspace_id") { next.copy(workspaceId = it) }
        str("default_assistant_id") { next.copy(defaultAssistantId = it) }
        bool("workspace_context") { next.copy(workspaceContext = it) }
        str("workspace_binding_id") { next.copy(workspaceBindingId = it) }
        str("workspace_cwd") { next.copy(workspaceCwd = it) }
        str("image_model_id") { next.copy(imageModelId = it) }
        str("advanced_image_profile_id") { next.copy(advancedImageProfileId = it) }
        str("video_profile_id") { next.copy(videoProfileId = it) }
        str("compress_model_id") { next.copy(compressModelId = it) }
        int("compress_precompact_percent") { next.copy(compressPrecompactPercent = it.coerceIn(0, 100)) }
        int("compress_trigger_percent") { next.copy(compressTriggerPercent = it.coerceIn(0, 100)) }
        int("compress_keep_percent") { next.copy(compressKeepPercent = it.coerceIn(1, 100)) }
        int("compress_ratio") { next.copy(compressRatio = it.coerceAtLeast(1)) }
        bool("memory_auto_extract") { next.copy(memoryAutoExtract = it) }
        str("memory_extract_model_id") { next.copy(memoryExtractModelId = it) }
        str("memory_extract_preset_id") { next.copy(memoryExtractPresetId = it) }
        list("enabled_hooks") { next.copy(enabledHooks = it.distinct()) }
        str("sandbox_mode") { next.copy(sandboxMode = it.trim().lowercase().ifEmpty { "off" }) }
        str("sandbox_network") { next.copy(sandboxNetwork = it.trim().lowercase().ifEmpty { "inherit" }) }
        bool("auto_checkpoints") { next.copy(autoCheckpoints = it) }

        return Applied(next, changed)
    }

    fun unknownKeys(args: JsonObject): List<String> = args.keys.filterNot { it in KEYS }

    fun render(title: String, cfg: SessionConfig): String = buildString {
        appendLine(title)
        appendLine("· chat_model_id: ${cfg.chatModelId.ifBlank { "（未绑定）" }}")
        appendLine("· preset_id: ${cfg.presetId.ifBlank { "（内置默认）" }}")
        appendLine("· regex_enabled: ${cfg.regexEnabled} · regex_group_ids: ${cfg.regexGroupIds.ifEmpty { listOf("（无）") }.joinToString(", ")}")
        appendLine("· local_tools: ${cfg.localTools.ifEmpty { listOf("（全关）") }.joinToString(", ")}")
        appendLine(
            "· knowledge_base_id: ${cfg.knowledgeBaseId.ifBlank { "（未绑定）" }}" +
                " · workenv_id: ${cfg.workenvId.ifBlank { "（未绑定）" }}" +
                " · workspace_id: ${cfg.workspaceId.ifBlank { "（默认工作区）" }}" +
                " · default_assistant_id: ${cfg.defaultAssistantId.ifBlank { "（未绑定）" }}",
        )
        appendLine(
            "· workspace_context: ${cfg.workspaceContext}" +
                " · workspace_cwd: ${cfg.workspaceCwd.ifBlank { "（默认目录）" }}" +
                " · workspace_binding_id: ${cfg.workspaceBindingId.ifBlank { "（空）" }}",
        )
        appendLine(
            "· image_model_id: ${cfg.imageModelId.ifBlank { "（未绑定）" }}" +
                " · advanced_image_profile_id: ${cfg.advancedImageProfileId.ifBlank { "（未绑定）" }}" +
                " · video_profile_id: ${cfg.videoProfileId.ifBlank { "（未绑定）" }}",
        )
        appendLine(
            "· compress: model=${cfg.compressModelId.ifBlank { "（复用聊天模型）" }}" +
                " precompact=${cfg.compressPrecompactPercent}%" +
                " trigger=${cfg.compressTriggerPercent}% keep=${cfg.compressKeepPercent}% ratio=${cfg.compressRatio}",
        )
        appendLine(
            "· memory: auto_extract=${cfg.memoryAutoExtract}" +
                " model=${cfg.memoryExtractModelId.ifBlank { "（复用聊天模型）" }}" +
                " preset=${cfg.memoryExtractPresetId.ifBlank { "（未绑定）" }}",
        )
        appendLine("· enabled_hooks: ${cfg.enabledHooks.ifEmpty { listOf("（无）") }.joinToString(", ")}")
        appendLine("· sandbox: mode=${cfg.sandboxMode} network=${cfg.sandboxNetwork} · auto_checkpoints=${cfg.autoCheckpoints}")
    }
}
