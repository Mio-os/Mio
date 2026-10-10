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
 * （`util/common.ts:31-73`）。YAML 一级已由 [YamlSubset] 落地（块写法子集 + [LenientJson]
 * 收流式），`jsonrepair`（坏 JSON 自动修补）**没有**——JSON5 已覆盖其最常见的产出
 * （裸键/单引号/尾逗号），剩余场景按失败处理，可见而非静默（记方案 §5.9）。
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
     * MVU `parseString` 级联（`util/common.ts:31-73`，initvar / 补丁块的**整体**解析入口）：
     * - **非容器根**（不以 `{`/`[` 开头）⇒ **YAML 优先**（YAML 本身能吃 JSON）→ JSON5；
     * - 容器根 ⇒ JSON5 → 严格 JSON → YAML（流式）。
     *
     * 与 MVU 的差异：无 `jsonrepair`（坏 JSON 自动修补库）——JSON5 已覆盖其最常见的产出
     * （裸键/单引号/尾逗号），剩余场景按失败处理，可见而非静默（记方案 §5.9）。
     *
     * ⚠ 容器根**不走 kotlinx 先试**：`Json.parseToJsonElement` 对裸键 `{a: 1}` 会抛、
     * 对 `{a: 1}` 以外的裸 token 又当字符串收（`isString=false`）——两头都不对，放第一级
     * 会把级联短路，故严格 JSON 只当 JSON5 的兜底。
     */
    fun parseStringOrNull(content: String): JsonElement? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val jsonFirst = trimmed.startsWith("{") || trimmed.startsWith("[")
        if (!jsonFirst) {
            YamlSubset.parseOrNull(trimmed)?.let { return it }
            return LenientJson.parseOrNull(trimmed)
        }
        LenientJson.parseOrNull(trimmed)?.let { return it }
        runCatching { Json.parseToJsonElement(trimmed) }.getOrNull()?.let { return it }
        return YamlSubset.parseOrNull(trimmed)
    }

    /** 先剥围栏再解析。 */
    fun parseFencedOrNull(text: String): JsonElement? = parseStringOrNull(stripCodeFence(text))
}