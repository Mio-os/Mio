package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 默认「思考」请求体模板（对齐 design/demo/think_bodyreq.html 原型：OpenAI 兼容的 reasoning_effort 键）。 */
const val DEFAULT_THINKING_TEMPLATE = "{\n  \"reasoning_effort\": \$think\n}"

/**
 * 「思考」档位：[label] 档位名（滑条刻度 / 值胶囊展示用）；[value] 注入值——
 * trim 后为空串 = null（合并进请求体时该键不发送，对齐 temperature null = 不传参的语义）。
 */
@Serializable
data class ThinkingLevel(val label: String, val value: String)

/**
 * 助手级「思考」配置（每助手一份）：请求体模板 + 推理强度档位表 + 当前选中档位。
 * 语义对齐 design/demo/think_bodyreq.html 原型：
 *  - [template] 中任意 `$名称` 占位符统一替换为当前档位的值文本（空值 → `null`，非空 → JSON 字符串）；
 *  - 替换结果解析为 JSON 对象片段（[buildExtraBody]），由 network 层深度合并进 wire 请求体，
 *    其中 JsonNull 键跳过 = 「关闭」时该键整个不发送；
 *  - 模板非法 JSON / 顶层非对象 → [buildExtraBody] 返回 null（不注入，请求照发）。
 */
@Serializable
data class ThinkingConfig(
    val template: String = DEFAULT_THINKING_TEMPLATE,
    val levels: List<ThinkingLevel> = DEFAULT_THINKING_LEVELS,
    /** 当前选中档位下标；默认 0（「关闭」），存量助手迁移后零行为变化。 */
    val selectedIndex: Int = 0,
) {

    /** 当前选中档位（越界 → null）。 */
    val selectedLevel: ThinkingLevel? get() = levels.getOrNull(selectedIndex)

    /** 当前选中档位名（模型配置页值胶囊 / 滑条刻度用；越界或未命名 → 空串）。 */
    fun selectedLabel(): String = selectedLevel?.label?.trim().orEmpty()

    /**
     * 占位符替换结果（思考页预览区展示用）：模板中所有 `$名称` → 当前档位的值文本。
     * 无选中档位（档位表被清空等异常态）→ 原样返回模板。
     */
    fun renderBody(): String {
        val level = selectedLevel ?: return template
        return template.replace(THINK_PLACEHOLDER) { level.jsonValueText() }
    }

    /**
     * 构建注入请求体的附加片段：[renderBody] 结果解析为 JSON 对象。
     * 选中档位越界 / 非法 JSON / 顶层非对象 → null（不注入，请求照发；
     * 越界时模板未经占位符替换，宽松解析会把 `$think` 当字面量收下，必须显式拦截）。
     * null 值档位保留 JsonNull 键，由合并侧跳过。
     */
    fun buildExtraBody(): JsonObject? {
        if (selectedLevel == null) return null
        return runCatching { Json.parseToJsonElement(renderBody()) }.getOrNull() as? JsonObject
    }

    companion object {
        /** 默认四档：关闭(null) / 低 / 中 / 高（对齐原型 DEFAULT_ITEMS；标签是随配置落库的数据，非 UI 文案）。 */
        val DEFAULT_THINKING_LEVELS: List<ThinkingLevel> = listOf(
            ThinkingLevel("关闭", ""),
            ThinkingLevel("低", "low"),
            ThinkingLevel("中", "medium"),
            ThinkingLevel("高", "high"),
        )

        /** 占位符正则（对齐原型：`$` + 字母/下划线开头 + 字母/数字/下划线）。 */
        private val THINK_PLACEHOLDER = Regex("""\$[A-Za-z_]\w*""")
    }
}

/**
 * 档位值 → JSON 字面量文本：trim 后为空 = `null`；非空 = 带引号字符串。
 * 用 [JsonPrimitive] 序列化而非手拼引号，值含 `"` / `\` 时天然转义（修复原型手拼不转义的缺陷）。
 */
private fun ThinkingLevel.jsonValueText(): String {
    val v = value.trim()
    return if (v.isEmpty()) "null" else JsonPrimitive(v).toString()
}
