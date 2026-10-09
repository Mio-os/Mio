package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * 结构化数据的**统一入口**：剥 markdown 围栏 → 严格 JSON → 宽松 JSON5 子集。
 *
 * 补丁块（`<JsonPatch>`）与 initvar 条目走的是同一个入口，理由：模型输出这两者时都会顺手裹
 * ```` ```json ```` 围栏、用单引号、留尾逗号，成功率差异极大而语义完全一致。
 *
 * ## 为什么收口在此
 * MVU 对应的是 `cleanStructuredUpdate`（`structured_update.ts:289-295`）+ `parseString`
 * （`util/common.ts:31-73`，级联 YAML → JSON5 → jsonrepair → YAML）。M1 的级联是
 * 「严格 JSON → [LenientJson]」；**YAML 分支是已知缺口**（方案 §5.9）：YAML 写法的
 * `<JsonPatch>` 与 initvar 条目在 M1 会解析失败，届时必须**报可见错误**，不得静默产出空命令。
 */
internal object StructuredData {

    /** 开围栏：```` ```json ```` / ```` ```json5 ```` / ```` ```yaml ```` / ```` ```yml ```` / 裸 ```` ``` ````。 */
    private val OPEN_FENCE = Regex("""^```(?:json5?|ya?ml)?[ \t]*\r?\n""", RegexOption.IGNORE_CASE)

    /** 闭围栏：行首独立的 ```` ``` ````（允许尾随空白）。 */
    private val CLOSE_FENCE = Regex("""\r?\n?```[ \t]*$""")

    /**
     * 剥掉包裹整段的 markdown 围栏（`structured_update.ts:289-295` 的可读子集）。
     * 只处理**首尾成对**的围栏；正文中间的围栏不动（那是内容）。
     */
    fun stripCodeFence(text: String): String {
        var body = text.trim()
        OPEN_FENCE.find(body)?.let { body = body.substring(it.range.last + 1) }
        CLOSE_FENCE.find(body)?.let { body = body.substring(0, it.range.first) }
        return body.trim()
    }

    /**
     * 严格 JSON → 宽松 JSON5 子集；全失败返回 null（调用方负责决定「报错」还是「当作没有」）。
     *
     * ⚠ 只在**首字符是 `{` 或 `[`** 时才走严格分支：本入口的两个调用方（补丁块、initvar）都只接受
     * 容器根，而 kotlinx 的 `parseToJsonElement` 会把裸 token（`hello`、`sqrt(16)`）当字符串收下 ——
     * 不放这道筛，一段写坏的补丁会「解析成功」成一个字符串，掩盖真正的语法错误。
     */
    fun parseOrNull(cleaned: String): JsonElement? {
        if (cleaned.startsWith("{") || cleaned.startsWith("[")) {
            runCatching { Json.parseToJsonElement(cleaned) }.getOrNull()?.let { return it }
        }
        return LenientJson.parseOrNull(cleaned)
    }

    /** 先剥围栏再解析。 */
    fun parseFencedOrNull(text: String): JsonElement? = parseOrNull(stripCodeFence(text))
}