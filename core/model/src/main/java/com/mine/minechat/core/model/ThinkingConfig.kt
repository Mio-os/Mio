package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * 思考（推理强度）配置：**按 API 协议各存一份**。
 *
 * 为什么按协议分家：三家「思考强度」的 wire 表示互不兼容——OpenAI 系顶层 `reasoning_effort`、
 * Gemini 是 `generationConfig.thinkingConfig.thinkingLevel`、Claude 是 `thinking.budget_tokens`。
 * 一份模板喂三家必然有一家 400（真机 400 实证：Gemini 收到顶层 `reasoning_effort`
 * 被 proto-JSON 解析器硬拒）。故默认模板 / 档位表 / 选中位三者一律按 [ProviderType] 各一份。
 *
 * 存储口径：`assistant` 三列各存一份 JSON，**空串 = 未配置 = 跟随该协议默认**（不把默认烧进库，
 * 将来修正默认模板时存量助手自动跟随；先例 = `Provider.baseUrl` 的「缺省返回空串，运行时兜底」）。
 */

/** OpenAI 兼容默认模板（对齐 design/demo/think_bodyreq.html 原型：顶层 `reasoning_effort` 键）。 */
const val OPENAI_THINKING_TEMPLATE = "{\n  \"reasoning_effort\": \$think\n}"

/**
 * OpenAI **Responses** 默认模板：顶层 `reasoning.effort`（与 Chat Completions 的 `reasoning_effort` 不同键）。
 *
 * ⚠ 默认**不带** `summary`：`reasoning` 是 Responses 专属参数，非推理模型（如 gpt-4o）收到会 400。
 * 「默认」档值为空 ⇒ effort 渲染成 null ⇒ 递归摘键 ⇒ 整个 `reasoning` 键不发送（deepMerge 会连空父对象一起摘）。
 * 想要思考摘要的运动：自己在模板里加 `"summary": "auto"`（思考页支持自由编辑），
 * 事件 `response.reasoning_summary_text.delta` 已接通。
 */
const val OPENAI_RESPONSES_THINKING_TEMPLATE = "{\n  \"reasoning\": {\n    \"effort\": \$think\n  }\n}"

/**
 * Gemini 默认模板：嵌套 `generationConfig.thinkingConfig`（键位置由官方 `GenerationConfig` schema 定死）。
 *
 * `includeThoughts` 是**字面 true**（不随档位变）：思考链**始终**返回，档位只控强度。
 * `thinkingLevel` 由档位值填充；「默认」档值为空 ⇒ 渲染出 `null` ⇒
 * `core:network` 的 `deepMerge` 递归摘键 ⇒ 该键整个不发送（= 用模型自己的默认强度）。
 *
 * ⚠ 档位值域是**官方枚举的小写形态**（`minimal/low/medium/high`，官方文档示例即小写）。
 * 仅支持 Gemini 3.x 及以上；2.5 系用的是 `thinkingBudget`，本期不接。
 * 各模型支持集不同（**真机矩阵实证**：`minimal` 在 **3.7 Flash / 3.8 Flash 硬 400**
 * `Thinking level MINIMAL is not supported for this model`，但在 3.5 Flash-Lite / 3.1 Flash-Lite /
 * 3 Flash Preview 均可用；`low`/`medium`/`high` 全绿）——
 * 按用户口径「错了让用户自己改，我们没错」，这里不做模型级校验、不按模型名裁档位。
 */
const val GOOGLE_THINKING_TEMPLATE =
    "{\n  \"generationConfig\": {\n    \"thinkingConfig\": {\n      \"thinkingLevel\": \$think,\n      \"includeThoughts\": true\n    }\n  }\n}"

/**
 * Claude 默认模板：**自适应思考（adaptive）**，对齐用户口径「跟 Gemini 一样，支持最新的，老的让他自己填」。
 *
 * - `thinking.type: "adaptive"` 是**字面量**（不随档位变）：思考恒开，档位只控强度。
 *   4.6 起支持；4.5 及更早**只认**旧形态 `type:"enabled"` + `budget_tokens`，收到 adaptive 会报
 *   `adaptive thinking is not supported on this model` ⇒ 老模型由用户自行改写模板（与 Gemini 同口径）。
 *   ⚠ 旧形态在 **4.7+ 直接 400**（`thinking.type.enabled is not supported`），故默认不写旧形态。
 * - `display: "summarized"` 字面量：多数模型 `display` 默认 `omitted`，思考块会**返回但 thinking 字段为空**
 *   ⇒ 不显式要摘要，用户看到的是空思考块。
 * - `output_config.effort` 由档位值填充；「默认」档值为空 ⇒ 渲染 `null` ⇒ 递归摘键 ⇒ 用模型默认强度
 *   （多数模型默认 high，Opus 5.5 / Haiku 5.5 默认 medium）。
 * - `output_config.effort` 是**顶层参数、无需 beta 头**（官方 Effort 页明示）。
 */
const val CLAUDE_THINKING_TEMPLATE =
    "{\n  \"thinking\": {\n    \"type\": \"adaptive\",\n    \"display\": \"summarized\"\n  },\n  \"output_config\": {\n    \"effort\": \$think\n  }\n}"

/** OpenAI 兼容默认档位表：关闭（null）/ 低 / 中 / 高。 */
val OPENAI_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("关闭", ""),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
)

/**
 * OpenAI Responses 默认档位表：默认（null）/ 最小 / 低 / 中 / 高。
 * 与 Chat Completions 的差别：首档叫「默认」而非「关闭」——`reasoning` 只能表达强度，
 * 不发送即用模型自身默认（推理模型默认多为 medium）。
 */
val OPENAI_RESPONSES_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("默认", ""),
    ThinkingLevel("最小", "minimal"),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
)

/**
 * Gemini 默认档位表：默认（null）/ 最小 / 低 / 中 / 高 —— 共五档。
 * 「默认」档**不能叫「关闭」**：Gemini 3.1 Pro / 3 Flash 不支持关思考，该档的真实语义是
 * 「不发 thinkingLevel = 用模型默认强度」（3.1 Pro 默认 high、3.8 Flash 默认 medium）。
 */
val GOOGLE_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("默认", ""),
    ThinkingLevel("最小", "minimal"),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
)

/**
 * Claude 默认档位表：默认（null）/ 低 / 中 / 高 / 极高 / 最大 —— 共六档。
 *
 * 取值 = 官方 `output_config.effort` 枚举（**小写**）：`low` / `medium` / `high` / `xhigh` / `max`。
 * 「默认」档值为空 ⇒ 渲染 `null` ⇒ 递归摘键 ⇒ 用模型自身默认（多数模型 `high`，Opus 5.5 / Haiku 5.5 为 `medium`）。
 * ⚠ 各模型支持集不同（`xhigh` 仅 Fable/Mythos/Opus 4.7+ / Sonnet 5+ / Haiku 5.5；`max` 面更广但仍非全系）——
 * 按用户口径「错了让用户自己改」，不做模型级校验。
 */
val CLAUDE_THINKING_LEVELS: List<ThinkingLevel> = listOf(
    ThinkingLevel("默认", ""),
    ThinkingLevel("低", "low"),
    ThinkingLevel("中", "medium"),
    ThinkingLevel("高", "high"),
    ThinkingLevel("极高", "xhigh"),
    ThinkingLevel("最大", "max"),
)

/**
 * 「思考」档位：[label] 档位名（滑条刻度 / 值胶囊展示用）；[value] 注入值——
 * trim 后为空串 = null（合并进请求体时该键不发送，对齐 temperature null = 不传参的语义）。
 */
@Serializable
data class ThinkingLevel(val label: String, val value: String)

/**
 * 单协议「思考」配置：请求体模板 + 推理强度档位表 + 当前选中档位。
 * 语义对齐 design/demo/think_bodyreq.html 原型：
 *  - [template] 中任意 `$名称` 占位符统一替换为当前档位的值文本（空值 → `null`，非空 → JSON 字符串）；
 *  - 替换结果解析为 JSON 对象片段（[buildExtraBody]），由 network 层深度合并进 wire 请求体，
 *    其中 JsonNull 键跳过 = 「该键不发送」（含嵌套层，见 `MergeJson.deepMerge`）；
 *  - 模板非法 JSON / 顶层非对象 / 模板为空（Claude 默认）→ [buildExtraBody] 返回 null（不注入，请求照发）。
 *
 * ⚠ 无参构造 = **OpenAI 兼容**默认（历史形态）；按协议取默认一律走 [ProviderType.defaultThinking]，
 * 不要用 `ThinkingConfig()` 当「当前协议默认」。
 */
@Serializable
data class ThinkingConfig(
    val template: String = OPENAI_THINKING_TEMPLATE,
    val levels: List<ThinkingLevel> = OPENAI_THINKING_LEVELS,
    /** 当前选中档位下标；默认 0（OpenAI 口径的「关闭」）。 */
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
     * 选中档位越界 / 非法 JSON / 顶层非对象 / 空模板（Claude 默认）→ null（不注入，请求照发；
     * 越界时模板未经占位符替换，宽松解析会把 `$think` 当字面量收下，必须显式拦截）。
     * null 值档位保留 JsonNull 键，由合并侧（含嵌套层）摘除。
     */
    fun buildExtraBody(): JsonObject? {
        if (selectedLevel == null) return null
        return runCatching { Json.parseToJsonElement(renderBody()) }.getOrNull() as? JsonObject
    }

    companion object {
        /** 占位符正则（对齐原型：`$` + 字母/下划线开头 + 字母/数字/下划线）。 */
        private val THINK_PLACEHOLDER = Regex("""\$[A-Za-z_]\w*""")
    }
}

/**
 * 该 API 协议的默认思考配置（未配置时的兜底；**UI 展示与请求注入同源**，两处必须都走这里）。
 * 落点理由：`core:model` 是两个消费方（feature:assistant 页面 / feature:chat 请求侧）唯一都能看见的层
 * （feature 看不见 `core:network`）。
 */
fun ProviderType.defaultThinking(): ThinkingConfig = when (this) {
    ProviderType.OpenAI -> ThinkingConfig(OPENAI_THINKING_TEMPLATE, OPENAI_THINKING_LEVELS, 0)
    ProviderType.OpenAIResponses ->
        ThinkingConfig(OPENAI_RESPONSES_THINKING_TEMPLATE, OPENAI_RESPONSES_THINKING_LEVELS, 0)
    ProviderType.Google -> ThinkingConfig(GOOGLE_THINKING_TEMPLATE, GOOGLE_THINKING_LEVELS, 0)
    ProviderType.Claude -> ThinkingConfig(CLAUDE_THINKING_TEMPLATE, CLAUDE_THINKING_LEVELS, 0)
}

/**
 * 取某协议的思考配置（**唯一读取入口**）：有配置用配置，缺键回退该协议默认。
 * 请求侧（注入 extraBody）与页面侧（显示模板/档位）都必须走这里——两处各自造默认必然不一致。
 */
fun Map<ProviderType, ThinkingConfig>.forType(type: ProviderType): ThinkingConfig =
    this[type] ?: type.defaultThinking()

/**
 * 同上，但允许「协议未知」（未选模型 / 模型已删 / 提供商已删）：此时按 [ProviderType.OpenAI] 口径兜底。
 * 兜底只影响**页面展示与快捷写入**——请求侧协议未知时早在上游报「未选择模型」，走不到注入。
 *
 * ⚠ 独立函数名而非 [forType] 的可空重载：`ProviderType?` 擦除后与 `ProviderType` 同 JVM 签名，会编译失败。
 */
fun Map<ProviderType, ThinkingConfig>.forTypeOrDefault(type: ProviderType?): ThinkingConfig =
    forType(type ?: ProviderType.OpenAI)

/**
 * 档位值 → JSON 字面量文本：trim 后为空 = `null`；非空 = 带引号字符串。
 * 用 [JsonPrimitive] 序列化而非手拼引号，值含 `"` / `\` 时天然转义（修复原型手拼不转义的缺陷）。
 */
private fun ThinkingLevel.jsonValueText(): String {
    val v = value.trim()
    return if (v.isEmpty()) "null" else JsonPrimitive(v).toString()
}