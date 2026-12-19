package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 思考（推理强度）配置：模型级一份；协议差异由 ProviderType.defaultThinking 代码默认承担
// 存储口径：model.thinking_config 存 JSON，空串/null = 未配置 = 跟随该协议默认；非 CHAT 模型不消费

// OpenAI 兼容默认模板：顶层 reasoning_effort 键
const val OPENAI_THINKING_TEMPLATE = "{\n  \"reasoning_effort\": \$think\n}"

// OpenAI Responses 默认模板：顶层 reasoning.effort（与 Chat Completions 不同键）；默认不带 summary（非推理模型收到会 400）
const val OPENAI_RESPONSES_THINKING_TEMPLATE = "{\n  \"reasoning\": {\n    \"effort\": \$think\n  }\n}"

// Gemini 默认模板：嵌套 generationConfig.thinkingConfig；includeThoughts 恒 true，档位只控强度；仅支持 Gemini 3.x+
const val GOOGLE_THINKING_TEMPLATE =
    "{\n  \"generationConfig\": {\n    \"thinkingConfig\": {\n      \"thinkingLevel\": \$think,\n      \"includeThoughts\": true\n    }\n  }\n}"

// Gemini Interactions 默认模板：generation_config.thinking_level + thinking_summaries（蛇形字段，GA /v1/interactions）
const val GEMINI_INTERACTIONS_THINKING_TEMPLATE =
    "{\n  \"generation_config\": {\n    \"thinking_level\": \$think,\n    \"thinking_summaries\": \"auto\"\n  }\n}"

// Claude 默认模板：自适应思考（thinking.type 恒 adaptive、display 恒 summarized），effort 由档位值填充
const val CLAUDE_THINKING_TEMPLATE =
    "{\n  \"thinking\": {\n    \"type\": \"adaptive\",\n    \"display\": \"summarized\"\n  },\n  \"output_config\": {\n    \"effort\": \$think\n  }\n}"

// OpenAI 兼容默认档位表：关闭（null）/ 低 / 中 / 高
val OPENAI_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("关闭", ""),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
)

// OpenAI Responses 默认档位表：默认（null）/ 最小 / 低 / 中 / 高（首档叫「默认」，不发送即用模型自身默认）
val OPENAI_RESPONSES_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("默认", ""),
    ThinkingLevel("最小", "minimal"),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
)

// Gemini 默认档位表：默认（null）/ 最小 / 低 / 中 / 高 / 极高；「默认」= 不发 thinkingLevel（部分模型不支持关思考）
val GOOGLE_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("默认", ""),
    ThinkingLevel("最小", "minimal"),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
    ThinkingLevel("极高", "xhigh"),
)

// Claude 默认档位表：默认（null）/ 低 / 中 / 高 / 极高 / 最大；取值 = 官方 output_config.effort 小写枚举
val CLAUDE_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("默认", ""),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
    ThinkingLevel("极高", "xhigh"),
    ThinkingLevel("最大", "max"),
)

// 「思考」档位：label 档位名（滑条刻度/值胶囊展示）；value 注入值，空串 = null = 该键不发送
@Serializable
data class ThinkingLevel(val label: String, val value: String)

// 单协议「思考」配置：请求体模板 + 档位表 + 选中档位；$名称 占位符替换后深度合并进请求体
// 无参构造 = OpenAI 兼容默认；按协议取默认一律走 ProviderType.defaultThinking
@Serializable
data class ThinkingConfig(
    val template: String = OPENAI_THINKING_TEMPLATE,
    val levels: List<ThinkingLevel> = OPENAI_THINKING_LEVELS,
    // 当前选中档位下标；默认 0
    val selectedIndex: Int = 0,
) {

    // 当前选中档位（越界 → null）
    val selectedLevel: ThinkingLevel? get() = levels.getOrNull(selectedIndex)

    // 当前选中档位名（值胶囊/滑条刻度用；越界或未命名 → 空串）
    fun selectedLabel(): String = selectedLevel?.label?.trim().orEmpty()

    // 占位符替换结果（思考页预览区展示用）；无选中档位 → 原样返回模板
    fun renderBody(): String {
        val level = selectedLevel ?: return template
        return template.replace(THINK_PLACEHOLDER) { level.jsonValueText() }
    }

    // 构建注入请求体的附加片段：
    // - 越界/非法 JSON/顶层非对象 → null（不注入）；
    // - 选中档位值为空且模板匹配任一内置默认模板（忽略空白差异）→ null（中性化存量默认行，避免对不兼容模型误注自适应/思考字段）；
    // - 用户自定义模板即使选中空值档位仍照常渲染返回，JsonNull 键由合并侧摘除。
    fun buildExtraBody(): JsonObject? {
        val level = selectedLevel ?: return null
        if (level.value.isBlank() && isBuiltinDefaultTemplate(template)) return null
        return runCatching { Json.parseToJsonElement(renderBody()) }.getOrNull() as? JsonObject
    }

    companion object {
        // 占位符正则：$ + 字母/下划线开头 + 字母/数字/下划线
        private val THINK_PLACEHOLDER = Regex("""\$[A-Za-z_]\w*""")

        private val BUILTIN_DEFAULT_TEMPLATES_NORMALIZED: Set<String> = setOf(
            OPENAI_THINKING_TEMPLATE,
            OPENAI_RESPONSES_THINKING_TEMPLATE,
            GOOGLE_THINKING_TEMPLATE,
            """{"generationConfig":{"thinkingConfig":{"thinkingLevel":${'$'}think}}}""",
            GEMINI_INTERACTIONS_THINKING_TEMPLATE,
            CLAUDE_THINKING_TEMPLATE,
            """{"thinking":{"type":"adaptive"},"output_config":{"effort":${'$'}think}}""",
        ).mapTo(linkedSetOf(), ::normalizeTemplateWhitespace)

        // 判断模板是否匹配任一内置或历史默认模板（忽略 JSON 字符串外换行/缩进/空白差异）
        fun isBuiltinDefaultTemplate(template: String): Boolean =
            normalizeTemplateWhitespace(template) in BUILTIN_DEFAULT_TEMPLATES_NORMALIZED

        fun defaultFor(providerType: ProviderType): ThinkingConfig = providerType.defaultThinking()

        private fun normalizeTemplateWhitespace(raw: String): String {
            val out = StringBuilder(raw.length)
            var inString = false
            var escaped = false
            for (ch in raw) {
                if (inString) {
                    out.append(ch)
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                } else if (!ch.isWhitespace()) {
                    if (ch == '"') inString = true
                    out.append(ch)
                }
            }
            return out.toString()
        }
    }
}

// 该 API 协议的默认思考配置（未配置时的兜底；UI 展示与请求注入同源，两处必须都走这里）
fun ProviderType.defaultThinking(): ThinkingConfig = when (this) {
    ProviderType.OpenAI -> ThinkingConfig(OPENAI_THINKING_TEMPLATE, OPENAI_THINKING_LEVELS, 0)
    ProviderType.OpenAIResponses ->
        ThinkingConfig(OPENAI_RESPONSES_THINKING_TEMPLATE, OPENAI_RESPONSES_THINKING_LEVELS, 0)
    ProviderType.Google -> ThinkingConfig(GOOGLE_THINKING_TEMPLATE, GOOGLE_THINKING_LEVELS, 0)
    ProviderType.GeminiInteractions ->
        ThinkingConfig(GEMINI_INTERACTIONS_THINKING_TEMPLATE, GOOGLE_THINKING_LEVELS, 0)
    ProviderType.Claude -> ThinkingConfig(CLAUDE_THINKING_TEMPLATE, CLAUDE_THINKING_LEVELS, 0)
}

// 档位值 → JSON 字面量文本：空 = null，非空 = 带引号字符串（JsonPrimitive 序列化天然转义）
private fun ThinkingLevel.jsonValueText(): String {
    val v = value.trim()
    return if (v.isEmpty()) "null" else JsonPrimitive(v).toString()
}
