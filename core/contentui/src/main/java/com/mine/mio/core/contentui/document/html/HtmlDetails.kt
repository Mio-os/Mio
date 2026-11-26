package com.mine.mio.core.contentui.document.html

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

// <details> 拆解结果（供 HtmlContextAdapter 与单测使用）：首个 summary = 标题行，其余子节点 = 折叠体；open 属性 = 默认展开。
data class DetailsParts(
    val summary: Element?,
    val body: List<Node>,
    val openByDefault: Boolean,
)

// 提取 details 的标题/折叠体/默认展开态；第二个及以后的 summary 归入折叠体。
fun Element.detailsParts(): DetailsParts {
    val summary = children().firstOrNull { it.tagName().lowercase() == "summary" }
    return DetailsParts(
        summary = summary,
        body = childNodes().filter { it !== summary },
        openByDefault = hasAttr("open"),
    )
}
