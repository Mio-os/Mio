package com.mine.minechat.feature.netcapture.component

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// JSON 树分页策略（纯函数）：一页 = 50 个子项或 10 万渲染字符取先到者，单节点永不拆页
internal const val JsonPageMaxItems = 50

// 一页最多铺多少渲染字符（值按 JsonInlineValueMaxChars 截断后计）
internal const val JsonPageCharBudget = 100_000

// 行内值最多显示多少字符（更长点击弹全文层）
internal const val JsonInlineValueMaxChars = 200

// 单节点行内渲染字符量估算：键 + 括号/标点 + 截断后的值（分页预算用）
internal fun JsonElement.renderChars(key: String?): Int {
    val keyChars = if (key == null) 0 else key.length + 4 // "key": 的引号与冒号
    val valueChars = when (this) {
        is JsonObject, is JsonArray -> 8 // 括号 + 收起摘要
        is JsonNull -> 4
        is JsonPrimitive -> {
            // 只按行内可见量计（超长值被截到 JsonInlineValueMaxChars + 省略号）
            val shown = minOf(content.length, JsonInlineValueMaxChars)
            shown + 2 + if (content.length > JsonInlineValueMaxChars) 1 else 0
        }
    }
    return keyChars + valueChars
}

// 行内显示文本：超 JsonInlineValueMaxChars 截断加省略号（转义在调用方对切片做）
internal fun inlineValueText(content: String): String =
    if (content.length <= JsonInlineValueMaxChars) content else content.take(JsonInlineValueMaxChars) + "…"

// 从 from 起一页的末位（不含）；首项无条件入页，节点不拆、不产生空页
internal fun pageEnd(children: List<Pair<String, JsonElement>>, from: Int): Int {
    if (from >= children.size) return children.size
    var end = from
    var chars = 0
    while (end < children.size) {
        val nodeChars = children[end].second.renderChars(children[end].first)
        if (end > from && (end - from >= JsonPageMaxItems || chars + nodeChars > JsonPageCharBudget)) break
        chars += nodeChars
        end++
    }
    return end
}

// pages 页对应的已装末位（超页数自动夹到末尾）
internal fun visibleEnd(children: List<Pair<String, JsonElement>>, pages: Int): Int {
    var end = 0
    repeat(pages.coerceAtLeast(1)) {
        if (end < children.size) end = pageEnd(children, end)
    }
    return end
}
