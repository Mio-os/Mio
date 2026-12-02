package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RunMode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

// 助手字段补丁（纯函数，零 IO）：入参里出现哪个键就只改哪个，其余原样——
// 这是 UI「getById → copy(一字段) → upsert」的机器等价物。upsert 是整行覆盖，
// 所以调用方必须先 getById 拿现值（RMW），不得凭记忆拼整行（否则配置被冲成默认值）。
internal object AssistantPatch {

    data class Applied(val assistant: Assistant, val changed: List<String>)

    // 支持的助手补丁字段；字段名用 snake_case 对齐 JSON 习惯。
    val KEYS: Set<String> = setOf(
        "name", "description", "personality", "scenario", "first_message", "mes_examples",
        "alternate_greetings", "avatar", "background", "use_gradient_background", "background_opacity",
        "model_id", "local_tools", "knowledge_base_id", "image_model_id", "advanced_image_profile_id", "video_profile_id",
        "preset_id", "world_book_enabled", "regex_enabled", "world_book_group_ids",
        "regex_group_ids", "compress_model_id", "compress_trigger_percent",
        "compress_keep_percent", "compress_ratio", "run_mode", "flow_id", "enabled_hooks",
    )

    // 提示词侧（每次组装现读助手行 ⇒ 下一个请求即生效）
    val PROMPT_KEYS: Set<String> = setOf(
        "name", "description", "personality", "scenario", "first_message", "mes_examples", "alternate_greetings",
    )

    // 纯展示侧（不进提示词，UI 立刻可见）
    val DISPLAY_KEYS: Set<String> = setOf("avatar", "background", "use_gradient_background", "background_opacity")

    // 会话快照侧（#47 会话=实例快照：当前会话冻结，改动只影响之后新建的会话）
    val SESSION_SNAPSHOT_KEYS: Set<String> = KEYS - PROMPT_KEYS - DISPLAY_KEYS

    fun apply(current: Assistant, args: JsonObject): Applied {
        val changed = mutableListOf<String>()
        var next = current

        fun str(key: String, apply: (String) -> Assistant) {
            val v = args[key]?.asStringOrNull() ?: return
            next = apply(v); changed += key
        }
        fun bool(key: String, apply: (Boolean) -> Assistant) {
            val v = args[key]?.jsonPrimitive?.booleanOrNull ?: return
            next = apply(v); changed += key
        }
        fun int(key: String, apply: (Int) -> Assistant) {
            val v = args[key]?.jsonPrimitive?.intOrNull ?: return
            next = apply(v); changed += key
        }
        fun dbl(key: String, apply: (Float) -> Assistant) {
            val v = args[key]?.jsonPrimitive?.doubleOrNull ?: return
            next = apply(v.toFloat()); changed += key
        }
        fun list(key: String, apply: (List<String>) -> Assistant) {
            val v = args[key]?.asStringListOrNull() ?: return
            next = apply(v); changed += key
        }

        // ---- 角色卡七项（与 CharacterCardFields 一一对应；name 即角色名） ----
        str("name") { next.copy(name = it) }
        str("description") { next.copy(description = it) }
        str("personality") { next.copy(personality = it) }
        str("scenario") { next.copy(scenario = it) }
        str("first_message") { next.copy(firstMessage = it) }
        str("mes_examples") { next.copy(mesExamples = it) }
        list("alternate_greetings") { next.copy(alternateGreetings = it) }

        // ---- 身份 / 外观 ----
        str("avatar") { next.copy(avatar = it) }
        str("background") { next.copy(background = it) }
        bool("use_gradient_background") { next.copy(useGradientBackground = it) }
        dbl("background_opacity") { next.copy(backgroundOpacity = it.coerceIn(0f, 1f)) }

        // ---- 模型 / 工具 / 软引用 ----
        str("model_id") { next.copy(modelId = it) }
        list("local_tools") { next.copy(localTools = it.distinct()) }
        str("knowledge_base_id") { next.copy(knowledgeBaseId = it) }
        str("image_model_id") { next.copy(imageModelId = it) }
        str("advanced_image_profile_id") { next.copy(advancedImageProfileId = it) }
        str("video_profile_id") { next.copy(videoProfileId = it) }

        // ---- 注入绑定 ----
        str("preset_id") { next.copy(presetId = it) }
        bool("world_book_enabled") { next.copy(worldBookEnabled = it) }
        bool("regex_enabled") { next.copy(regexEnabled = it) }
        list("world_book_group_ids") { next.copy(worldBookGroupIds = it.distinct()) }
        list("regex_group_ids") { next.copy(regexGroupIds = it.distinct()) }

        // ---- 压缩 ----
        str("compress_model_id") { next.copy(compressModelId = it) }
        int("compress_trigger_percent") { next.copy(compressTriggerPercent = it.coerceIn(0, 100)) }
        int("compress_keep_percent") { next.copy(compressKeepPercent = it.coerceIn(1, 100)) }
        int("compress_ratio") { next.copy(compressRatio = it.coerceAtLeast(1)) }

        // ---- 执行路由 ----
        str("run_mode") { raw ->
            next.copy(runMode = if (raw.equals("FLOW", ignoreCase = true)) RunMode.FLOW else RunMode.FREE)
        }
        str("flow_id") { next.copy(flowId = it) }
        list("enabled_hooks") { next.copy(enabledHooks = it.distinct()) }

        return Applied(next, changed)
    }

    // 入参里出现但本工具不认识的键（回给模型自纠，不静默吞）
    fun unknownKeys(args: JsonObject): List<String> =
        args.keys.filterNot { it == "assistant_id" || it in KEYS }

    // 字段说明（直接进工具 schema，模型据此知道该给什么）
    fun docOf(key: String): String = when (key) {
        "name" -> "助手名 / 角色名（字符串）"
        "description" -> "角色卡·描述（字符串，可长）"
        "personality" -> "角色卡·性格（字符串）"
        "scenario" -> "角色卡·场景（字符串）"
        "first_message" -> "角色卡·开场白（字符串）"
        "mes_examples" -> "角色卡·对话示例（字符串）"
        "alternate_greetings" -> "角色卡·备用开场白（字符串数组；[] = 清空）"
        "avatar" -> "头像字/文本（展示用）"
        "background" -> "聊天背景（本地路径或空）"
        "use_gradient_background" -> "是否渐变背景（布尔）"
        "background_opacity" -> "背景不透明度 0..1（数值）"
        "model_id" -> "聊天模型 id（须已存在）"
        "local_tools" -> "启用的本地工具组 id 数组（[] = 全关）"
        "knowledge_base_id" -> "绑定知识库 id（\"\" = 解绑）"
        "image_model_id" -> "绑定生图模型 id（\"\" = 解绑）"
        "advanced_image_profile_id" -> "绑定高级图片配置 id（\"\" = 解绑）"
        "video_profile_id" -> "绑定视频配置 id（\"\" = 解绑）"
        "preset_id" -> "绑定预设 id（\"\" = 内置默认）"
        "world_book_enabled" -> "助手私有世界书总开关（布尔）"
        "regex_enabled" -> "助手私有正则总开关（布尔）"
        "world_book_group_ids" -> "世界书组 ID 列表"
        "regex_group_ids" -> "正则组 ID 列表"
        "compress_model_id" -> "压缩模型 id（\"\" = 留空默认复用当前聊天模型）"
        "compress_trigger_percent" -> "自动压缩触发百分比 0..100（0 = 关）"
        "compress_keep_percent" -> "压缩后保留原文百分比 1..100"
        "compress_ratio" -> "压缩比（折叠区 ÷ 本值 = 摘要目标）"
        "run_mode" -> "执行路由：FREE | FLOW"
        "flow_id" -> "绑定流程图 id（\"\" = 未绑定）"
        "enabled_hooks" -> "按需挂载的 opt_in 钩子有序列表（\"pluginId:handler\" 或 \"pluginId\"）"
        else -> key
    }
}
