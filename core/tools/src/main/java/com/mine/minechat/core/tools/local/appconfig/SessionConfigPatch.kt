package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import kotlinx.serialization.json.JsonObject

// 会话配置补丁（纯函数，零 IO）：会话快照 / 全局种子共用同一张键表——
// 前者写「本会话现在怎么跑」，后者写「之后新建助手时物化什么」。
// 语义与 UI 分流写一致：会话面板改的是快照，助手页改的是助手行。
internal object SessionConfigPatch {

    data class Applied(val config: SessionConfig, val changed: List<String>)

    val KEYS: Set<String> = setOf(
        "preset_id", "world_book_enabled", "referenced_worldbook_ids",
        "regex_enabled", "referenced_regex_script_ids",
        "local_tools", "enabled_mcp_tools",
        "knowledge_base_id", "workenv_id", "image_model_id",
        "compress_model_id", "compress_trigger_percent", "compress_keep_percent", "compress_ratio",
        "run_mode", "flow_id",
        // 仅全局种子有语义（新建助手时带进 assistant.modelId）
        "chat_model_id",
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
        list("referenced_worldbook_ids") { next.copy(referencedWorldBookIds = it.distinct()) }
        bool("regex_enabled") { next.copy(regexEnabled = it) }
        list("referenced_regex_script_ids") { next.copy(referencedRegexScriptIds = it.distinct()) }
        list("local_tools") { next.copy(localTools = it.distinct()) }
        list("enabled_mcp_tools") { next.copy(enabledMcpTools = it.distinct()) }
        str("knowledge_base_id") { next.copy(knowledgeBaseId = it) }
        str("workenv_id") { next.copy(workenvId = it) }
        str("image_model_id") { next.copy(imageModelId = it) }
        str("compress_model_id") { next.copy(compressModelId = it) }
        int("compress_trigger_percent") { next.copy(compressTriggerPercent = it.coerceIn(0, 100)) }
        int("compress_keep_percent") { next.copy(compressKeepPercent = it.coerceIn(1, 100)) }
        int("compress_ratio") { next.copy(compressRatio = it.coerceAtLeast(1)) }
        str("run_mode") { raw -> next.copy(runMode = if (raw.equals("FLOW", ignoreCase = true)) RunMode.FLOW else RunMode.FREE) }
        str("flow_id") { next.copy(flowId = it) }
        str("chat_model_id") { next.copy(chatModelId = it) }

        return Applied(next, changed)
    }

    fun unknownKeys(args: JsonObject): List<String> = args.keys.filterNot { it in KEYS }

    fun docOf(key: String): String = when (key) {
        "preset_id" -> "绑定预设 id（\"\" = 内置默认）"
        "world_book_enabled" -> "助手私有世界书总开关（布尔）"
        "referenced_worldbook_ids" -> "引用的全局世界书 id 数组"
        "regex_enabled" -> "助手私有正则总开关（布尔）"
        "referenced_regex_script_ids" -> "引用的全局正则脚本 id 数组"
        "local_tools" -> "本地工具组 id 数组（[] = 全关）"
        "enabled_mcp_tools" -> "MCP 工具 id 数组"
        "knowledge_base_id" -> "知识库 id（\"\" = 解绑）"
        "workenv_id" -> "工作环境 id（\"\" = 解绑）"
        "image_model_id" -> "生图模型 id（\"\" = 解绑）"
        "compress_model_id" -> "压缩模型 id（\"\" = 未配置）"
        "compress_trigger_percent" -> "自动压缩触发百分比 0..100（0 = 关）"
        "compress_keep_percent" -> "压缩后保留原文百分比 1..100"
        "compress_ratio" -> "压缩比（≥1）"
        "run_mode" -> "执行路由：FREE | FLOW"
        "flow_id" -> "流程图 id（\"\" = 未绑定）"
        "chat_model_id" -> "（仅全局种子）新建助手默认聊天模型 id"
        else -> key
    }
}