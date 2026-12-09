package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.Assistant
import kotlinx.serialization.json.JsonObject

// 助手字段补丁（纯函数，零 IO）：字段表 FieldSpec 是 schema、补丁与防漂移门禁的唯一真相源。
// 助手已瘦身为纯角色卡挂载载体，运行期配置请通过 global_config / session_config 修改。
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
        FieldSpec("avatar", "string", "头像路径/链接（展示用）", effect = "立即"),
    )

    val KEYS: Set<String> = FIELDS.map { it.name }.toSet()

    val PROMPT_KEYS: Set<String> = setOf(
        "name", "description", "personality", "scenario", "first_message", "mes_examples", "alternate_greetings",
    )

    val DISPLAY_KEYS: Set<String> = setOf("avatar")

    fun apply(current: Assistant, args: JsonObject): Applied {
        val changed = mutableListOf<String>()
        var next = current

        fun str(key: String, apply: (String) -> Assistant) {
            val v = args[key]?.asStringOrNull() ?: return
            next = apply(v); changed += key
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

        return Applied(next, changed)
    }

    fun unknownKeys(args: JsonObject): List<String> =
        args.keys.filterNot { it in KEYS }
}
