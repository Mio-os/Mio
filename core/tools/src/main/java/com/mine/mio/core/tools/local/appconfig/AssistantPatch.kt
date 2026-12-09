package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.Assistant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

// 助手字段补丁（纯函数，零 IO）：字段表 FieldSpec 是 schema、补丁与防漂移门禁的唯一真相源。
internal object AssistantPatch {

    data class Applied(val assistant: Assistant, val changed: List<String>)

    val FIELDS: List<FieldSpec> = listOf(
        FieldSpec("name", "string", "助手名 / 角色名", requiredOnCreate = true, effect = "下一请求"),
        FieldSpec("description", "string", "角色卡·描述（可长文本）", effect = "下一请求"),
        FieldSpec("personality", "string", "角色卡·性格", effect = "下一请求"),
        FieldSpec("scenario", "string", "角色卡·场景", effect = "下一请求"),
        FieldSpec("first_message", "string", "角色卡·开场白", effect = "下一请求"),
        FieldSpec("mes_examples", "string", "角色卡·对话示例", effect = "下一请求"),
        FieldSpec("alternate_greetings", "string[]", "角色卡·备用开场白（[] = 清空）", effect = "下一请求"),
        FieldSpec("avatar", "string", "头像字/文本（展示用）", effect = "立即"),
        FieldSpec("background", "string", "聊天背景路径（\"\" = 清空）", effect = "立即"),
        FieldSpec("use_gradient_background", "boolean", "是否启用渐变背景", effect = "立即"),
        FieldSpec("background_opacity", "number", "背景不透明度 0..1", effect = "立即"),
        FieldSpec("model_id", "string", "聊天模型 id（\"\" = 解绑）", refDomain = "model", effect = "仅新会话"),
        FieldSpec("local_tools", "string[]", "默认常驻本地工具组 id 数组（[] = 全关）", refDomain = "tool_group", effect = "仅新会话"),
        FieldSpec("knowledge_base_id", "string", "默认绑定知识库 id（\"\" = 解绑）", refDomain = "knowledge_base", effect = "仅新会话"),
        FieldSpec("workenv_id", "string", "默认绑定工作环境 id（\"\" = 解绑）", refDomain = "workenv", effect = "仅新会话"),
        FieldSpec("image_model_id", "string", "默认绑定生图模型 id（\"\" = 解绑）", refDomain = "model", effect = "仅新会话"),
        FieldSpec("advanced_image_profile_id", "string", "默认绑定高级生图配置 id（\"\" = 解绑）", refDomain = "advanced_image_profile", effect = "仅新会话"),
        FieldSpec("video_profile_id", "string", "默认绑定视频生成配置 id（\"\" = 解绑）", refDomain = "video_profile", effect = "仅新会话"),
        FieldSpec("preset_id", "string", "默认绑定预设 id（\"\" = 内置默认）", refDomain = "preset", effect = "仅新会话"),
        FieldSpec("regex_enabled", "boolean", "显示正则总开关", effect = "仅新会话"),
        FieldSpec("regex_group_ids", "string[]", "引用的显示正则组 id 数组（[] = 清空）", refDomain = "regex_group", effect = "仅新会话"),
        FieldSpec("compress_model_id", "string", "压缩模型 id（\"\" = 留空默认复用聊天模型）", refDomain = "model", effect = "仅新会话"),
        FieldSpec("compress_precompact_percent", "integer", "预压缩触发比例（0 = 关闭，30..90，默认 50）", effect = "仅新会话"),
        FieldSpec("compress_trigger_percent", "integer", "自动压缩触发百分比 0..100（0 = 关）", effect = "仅新会话"),
        FieldSpec("compress_keep_percent", "integer", "压缩后保留原文百分比 1..100", effect = "仅新会话"),
        FieldSpec("compress_ratio", "integer", "压缩比（折叠区 ÷ 本值 = 摘要目标，≥1）", effect = "仅新会话"),
        FieldSpec("enabled_hooks", "string[]", "按需挂载的 opt_in 钩子有序列表（\"pluginId:handler\" 或 \"pluginId\"）", refDomain = "hook", effect = "仅新会话"),
    )

    val KEYS: Set<String> = FIELDS.map { it.name }.toSet()

    val PROMPT_KEYS: Set<String> = setOf(
        "name", "description", "personality", "scenario", "first_message", "mes_examples", "alternate_greetings",
    )

    val DISPLAY_KEYS: Set<String> = setOf("avatar", "background", "use_gradient_background", "background_opacity")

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

        str("name") { next.copy(name = it) }
        str("description") { next.copy(description = it) }
        str("personality") { next.copy(personality = it) }
        str("scenario") { next.copy(scenario = it) }
        str("first_message") { next.copy(firstMessage = it) }
        str("mes_examples") { next.copy(mesExamples = it) }
        list("alternate_greetings") { next.copy(alternateGreetings = it) }

        str("avatar") { next.copy(avatar = it) }
        str("background") { next.copy(background = it) }
        bool("use_gradient_background") { next.copy(useGradientBackground = it) }
        dbl("background_opacity") { next.copy(backgroundOpacity = it.coerceIn(0f, 1f)) }

        str("model_id") { next.copy(modelId = it) }
        list("local_tools") { next.copy(localTools = it.distinct()) }
        str("knowledge_base_id") { next.copy(knowledgeBaseId = it) }
        str("workenv_id") { next.copy(workenvId = it) }
        str("image_model_id") { next.copy(imageModelId = it) }
        str("advanced_image_profile_id") { next.copy(advancedImageProfileId = it) }
        str("video_profile_id") { next.copy(videoProfileId = it) }

        str("preset_id") { next.copy(presetId = it) }
        bool("regex_enabled") { next.copy(regexEnabled = it) }
        list("regex_group_ids") { next.copy(regexGroupIds = it.distinct()) }

        str("compress_model_id") { next.copy(compressModelId = it) }
        int("compress_precompact_percent") { next.copy(compressPrecompactPercent = it.coerceIn(0, 100)) }
        int("compress_trigger_percent") { next.copy(compressTriggerPercent = it.coerceIn(0, 100)) }
        int("compress_keep_percent") { next.copy(compressKeepPercent = it.coerceIn(1, 100)) }
        int("compress_ratio") { next.copy(compressRatio = it.coerceAtLeast(1)) }

        list("enabled_hooks") { next.copy(enabledHooks = it.distinct()) }

        return Applied(next, changed)
    }

    fun unknownKeys(args: JsonObject): List<String> =
        args.keys.filterNot { it in KEYS }
}
