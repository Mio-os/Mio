package com.mine.minechat.feature.netcapture.component

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 请求体 JSON 树的**分页策略**（纯函数，JVM 单测直钉）——口径照抄消息分页
 * （`ChainPager`：条数 50 / 字符预算 10 万取先到者、单条永不跨页、锚落在节点路径不落下标）：
 *
 *  - 页 = 一个容器的 **50 个子项** 或 **10 万渲染字符** 取先到者；
 *  - **单个节点永不拆页**（超预算节点自成一批，至少含 1 项）；
 *  - 默认只装 1 页，末尾「还有 N 项」行点击装下一批；
 *  - 预取 = 末尾行出现在视口**下方一屏以内**时自动装下一批（只追加、不重建）。
 *
 * 分页解决的是**组合与排版量**，不是解析量：实测 1.11M 字符请求体整树解析只要几十毫秒 / 5MB，
 * 真正的开销在把上百条长字符串全量 inline 排版。
 */
internal const val JsonPageMaxItems = 50

/** 一页最多铺多少渲染字符（值按 [JsonInlineValueMaxChars] 截断后计）。 */
internal const val JsonPageCharBudget = 100_000

/** 行内值最多显示多少字符（更长点击弹全文层，全文层再分段）。 */
internal const val JsonInlineValueMaxChars = 200

/** 单节点行内渲染字符量估算：键 + 括号/标点 + 截断后的值。纯函数（分页预算用）。 */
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

/** 行内显示文本：超 [JsonInlineValueMaxChars] 截断加省略号（转义在调用方对切片做）。 */
internal fun inlineValueText(content: String): String =
    if (content.length <= JsonInlineValueMaxChars) content else content.take(JsonInlineValueMaxChars) + "…"

/**
 * 从 [from] 起一页的末位（不含）。
 * 条数先到或字符预算先到即收；**从 [from] 起的第一项无条件入页**（节点不拆、不产生空页）。
 */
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

/** [pages] 页对应的已装末位（超页数自动夹到末尾，永不超过 children.size）。 */
internal fun visibleEnd(children: List<Pair<String, JsonElement>>, pages: Int): Int {
    var end = 0
    repeat(pages.coerceAtLeast(1)) {
        if (end < children.size) end = pageEnd(children, end)
    }
    return end
}
