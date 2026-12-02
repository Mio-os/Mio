package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionConfig
import kotlinx.serialization.json.JsonObject

// 会话配置与全局默认配置共用补丁键表，作用域由调用工具决定。
internal object SessionConfigPatch {

    data class Applied(val config: SessionConfig, val changed: List<String>)

    val KEYS: Set<String> = setOf(
        "preset_id", "world_book_enabled", "world_book_group_ids",
        "regex_enabled", "regex_group_ids",
        "local_tools",
        "knowledge_base_id", "image_model_id", "advanced_image_profile_id", "video_profile_id",
        "compress_model_id", "compress_trigger_percent", "compress_keep_percent", "compress_ratio",
        "run_mode", "flow_id",
        "chat_model_id", "enabled_hooks",
    )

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

        str("preset_id") { next.copy(presetId = it) }
        bool("world_book_enabled") { next.copy(worldBookEnabled = it) }
        list("world_book_group_ids") { next.copy(worldBookGroupIds = it.distinct()) }
        bool("regex_enabled") { next.copy(regexEnabled = it) }
        list("regex_group_ids") { next.copy(regexGroupIds = it.distinct()) }
        list("local_tools") { next.copy(localTools = it.distinct()) }
        str("knowledge_base_id") { next.copy(knowledgeBaseId = it) }
        str("image_model_id") { next.copy(imageModelId = it) }
        str("advanced_image_profile_id") { next.copy(advancedImageProfileId = it) }
        str("video_profile_id") { next.copy(videoProfileId = it) }
        str("compress_model_id") { next.copy(compressModelId = it) }
        int("compress_trigger_percent") { next.copy(compressTriggerPercent = it.coerceIn(0, 100)) }
        int("compress_keep_percent") { next.copy(compressKeepPercent = it.coerceIn(1, 100)) }
        int("compress_ratio") { next.copy(compressRatio = it.coerceAtLeast(1)) }
        str("run_mode") { raw -> next.copy(runMode = if (raw.equals("FLOW", ignoreCase = true)) RunMode.FLOW else RunMode.FREE) }
        str("flow_id") { next.copy(flowId = it) }
        str("chat_model_id") { next.copy(chatModelId = it) }
        list("enabled_hooks") { next.copy(enabledHooks = it.distinct()) }

        return Applied(next, changed)
    }

    fun unknownKeys(args: JsonObject): List<String> = args.keys.filterNot { it in KEYS }

    fun docOf(key: String): String = when (key) {
        "preset_id" -> "绑定预设 id（\"\" = 内置默认）"
        "world_book_enabled" -> "助手私有世界书总开关（布尔）"
        "world_book_group_ids" -> "世界书组 ID 列表"
        "regex_enabled" -> "助手私有正则总开关（布尔）"
        "regex_group_ids" -> "正则组 ID 列表"
        "local_tools" -> "本地工具组 id 数组（[] = 全关）"
        "knowledge_base_id" -> "知识库 id（\"\" = 解绑）"
        "image_model_id" -> "生图模型 id（\"\" = 解绑）"
        "advanced_image_profile_id" -> "高级图片配置 id（\"\" = 解绑）"
        "video_profile_id" -> "视频配置 id（\"\" = 解绑）"
        "compress_model_id" -> "压缩模型 id（\"\" = 留空默认复用当前聊天模型）"
        "compress_trigger_percent" -> "自动压缩触发百分比 0..100（0 = 关）"
        "compress_keep_percent" -> "压缩后保留原文百分比 1..100"
        "compress_ratio" -> "压缩比（≥1）"
        "run_mode" -> "执行路由：FREE | FLOW"
        "flow_id" -> "流程图 id（\"\" = 未绑定）"
        "chat_model_id" -> "聊天模型 id：会话工具修改该会话的模型，全局工具修改默认模型"
        "enabled_hooks" -> "按需挂载的 opt_in 钩子有序列表（\"pluginId:handler\" 或 \"pluginId\"）"
        else -> key
    }
}
